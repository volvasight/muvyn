package com.volvasight.muvyn.ui.share

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import java.io.File
import java.nio.ByteBuffer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive

/**
 * Rendering the lyric video on the phone itself: frames drawn on a Canvas (see [drawLyricFrame]) are fed to the
 * AVC encoder as YUV with explicit timestamps, so a 15 s video renders as fast as the encoder goes instead of in
 * real time. Sound, when the song's file is already on the phone, is cut from that file and re-encoded to AAC —
 * streaming audio is never fetched for a share. Three small passes (video, sound, join) keep each codec simple
 * and let a sound failure fall back to a silent video instead of no video.
 */

/** Where the sound may be cut from: only a file already on the phone. */
sealed interface AudioSegment {
    data class FromFile(val path: String) : AudioSegment
    data class FromUri(val uri: Uri) : AudioSegment
}

private const val FPS = 30

/**
 * Renders [durationMs] of video at [ratio]'s video size into [out]. [frameAt] draws the frame for an elapsed
 * time; returning the same bitmap again while nothing changed skips the colour conversion. When [audio] is
 * given, the stretch starting at [audioStartMs] of the song is cut into it; returns whether the sound made it.
 * [onProgress] is called with 0..1. Cancelling the coroutine stops the render and leaves no file behind.
 */
suspend fun renderLyricVideo(
    context: Context, out: File, ratio: LyricShareRatio, durationMs: Long,
    audio: AudioSegment?, audioStartMs: Long,
    frameAt: (Long) -> Bitmap, onProgress: (Float) -> Unit,
): Boolean {
    val dir = out.parentFile ?: error("No folder for the video")
    dir.mkdirs()
    val stamp = System.currentTimeMillis()
    val videoTmp = File(dir, "lyric-video-$stamp.mp4")
    val audioTmp = File(dir, "lyric-audio-$stamp.m4a")
    try {
        renderVideoTrack(videoTmp, ratio, durationMs, frameAt) { onProgress(it * .65f) }
        var withSound = false
        if (audio != null) {
            withSound = try {
                renderAudioTrack(context, audioTmp, audio, audioStartMs, durationMs) { onProgress(.65f + it * .25f) }
                true
            } catch (e: CancellationException) { throw e
            } catch (_: Exception) { false }
        }
        if (withSound) {
            joinTracks(videoTmp, audioTmp, out) { onProgress(.9f + it * .1f) }
        } else {
            if (!videoTmp.renameTo(out)) { videoTmp.copyTo(out, overwrite = true) }
            onProgress(1f)
        }
        return withSound
    } catch (e: Exception) {
        out.delete()
        throw e
    } finally {
        videoTmp.delete(); audioTmp.delete()
    }
}

/** The picture track alone: [frameAt] frames at [FPS], AVC, into an MP4. */
private suspend fun renderVideoTrack(
    out: File, ratio: LyricShareRatio, durationMs: Long,
    frameAt: (Long) -> Bitmap, onProgress: (Float) -> Unit,
) {
    val w = ratio.videoW; val h = ratio.videoH
    val frames = frameCount(durationMs, FPS)
    val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h).apply {
        setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
        setInteger(MediaFormat.KEY_BIT_RATE, (w * h * 4).coerceIn(1_500_000, 5_000_000))
        setInteger(MediaFormat.KEY_FRAME_RATE, FPS)
        setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
    }
    val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
    val muxer = MediaMuxer(out.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
    var track = -1
    var started = false
    val info = MediaCodec.BufferInfo()
    // the last frame converted, so unchanged frames (between words) cost a copy, not a conversion
    var lastBitmap: Bitmap? = null
    var lastYuv: Yuv? = null
    fun drain(end: Boolean): Boolean {
        var idleRounds = 0
        while (true) {
            val index = codec.dequeueOutputBuffer(info, if (end) 10_000 else 0)
            when {
                index == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                    if (!end) return false
                    if (++idleRounds > 200) error("The video encoder stopped answering")
                }
                index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    track = muxer.addTrack(codec.outputFormat)
                    muxer.start(); started = true
                }
                index >= 0 -> {
                    idleRounds = 0
                    val buffer = codec.getOutputBuffer(index)
                    if (buffer != null && info.size > 0 && started &&
                        info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0
                    ) {
                        buffer.position(info.offset); buffer.limit(info.offset + info.size)
                        muxer.writeSampleData(track, buffer, info)
                    }
                    val eos = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                    codec.releaseOutputBuffer(index, false)
                    if (eos) return true
                }
            }
        }
    }
    try {
        codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        codec.start()
        for (frame in 0 until frames) {
            currentCoroutineContext().ensureActive()
            onProgress(frame.toFloat() / frames)
            var input = codec.dequeueInputBuffer(10_000)
            var waits = 0
            while (input < 0) {
                drain(end = false)
                if (++waits > 200) error("The video encoder stopped answering")
                input = codec.dequeueInputBuffer(10_000)
            }
            val bitmap = frameAt(frame * 1000L / FPS)
            if (bitmap !== lastBitmap) { lastYuv = Yuv.of(bitmap); lastBitmap = bitmap }
            val image = codec.getInputImage(input) ?: error("The video encoder gave no frame to draw on")
            lastYuv!!.writeInto(image, w, h)
            codec.queueInputBuffer(input, 0, 0, frame * 1_000_000L / FPS, 0)
            drain(end = false)
        }
        var input = codec.dequeueInputBuffer(10_000)
        var waits = 0
        while (input < 0) {
            drain(end = false)
            if (++waits > 200) error("The video encoder stopped answering")
            input = codec.dequeueInputBuffer(10_000)
        }
        codec.queueInputBuffer(input, 0, 0, durationMs * 1000, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
        drain(end = true)
    } finally {
        runCatching { codec.stop() }; codec.release()
        if (started) runCatching { muxer.stop() }
        muxer.release()
    }
}

/** A frame as tight Y, U and V planes (BT.601 limited range, what AVC expects). */
private class Yuv(val y: ByteArray, val u: ByteArray, val v: ByteArray) {
    fun writeInto(image: android.media.Image, w: Int, h: Int) {
        val planes = image.planes
        writePlane(planes[0], y, w, h)
        writePlane(planes[1], u, w / 2, h / 2)
        writePlane(planes[2], v, w / 2, h / 2)
    }

    private fun writePlane(plane: android.media.Image.Plane, src: ByteArray, w: Int, h: Int) {
        val buffer = plane.buffer
        if (plane.pixelStride == 1 && plane.rowStride == w) {
            buffer.clear(); buffer.put(src, 0, w * h); return
        }
        for (row in 0 until h) {
            var at = row * plane.rowStride
            val from = row * w
            for (col in 0 until w) { buffer.put(at, src[from + col]); at += plane.pixelStride }
        }
    }

    companion object {
        fun of(bitmap: Bitmap): Yuv {
            val w = bitmap.width; val h = bitmap.height
            val pixels = IntArray(w * h)
            bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
            val y = ByteArray(w * h); val u = ByteArray(w / 2 * (h / 2)); val v = ByteArray(w / 2 * (h / 2))
            for (row in 0 until h) {
                val base = row * w
                for (col in 0 until w) {
                    val p = pixels[base + col]
                    val r = p shr 16 and 0xFF; val g = p shr 8 and 0xFF; val b = p and 0xFF
                    y[base + col] = (((66 * r + 129 * g + 25 * b + 128) shr 8) + 16).coerceIn(16, 235).toByte()
                    if (row % 2 == 0 && col % 2 == 0) {
                        val at = row / 2 * (w / 2) + col / 2
                        u[at] = (((-38 * r - 74 * g + 112 * b + 128) shr 8) + 128).coerceIn(16, 240).toByte()
                        v[at] = (((112 * r - 94 * g - 18 * b + 128) shr 8) + 128).coerceIn(16, 240).toByte()
                    }
                }
            }
            return Yuv(y, u, v)
        }
    }
}

/**
 * The sound alone: [durationMs] of [audio] from [startMs], decoded and re-encoded as AAC in an MP4, so any file
 * the phone can play (the downloaded m4a/webm/flac, a local mp3) fits the video. Throws when it can't be read.
 */
private suspend fun renderAudioTrack(
    context: Context, out: File, audio: AudioSegment, startMs: Long, durationMs: Long,
    onProgress: (Float) -> Unit,
) {
    val extractor = MediaExtractor()
    var decoder: MediaCodec? = null
    var encoder: MediaCodec? = null
    val muxer = MediaMuxer(out.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
    var track = -1
    var started = false
    try {
        when (audio) {
            is AudioSegment.FromFile -> extractor.setDataSource(audio.path)
            is AudioSegment.FromUri -> extractor.setDataSource(context, audio.uri, null)
        }
        val trackIndex = (0 until extractor.trackCount).firstOrNull {
            extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
        } ?: error("No sound track in the song file")
        extractor.selectTrack(trackIndex)
        val sourceFormat = extractor.getTrackFormat(trackIndex)
        val mime = sourceFormat.getString(MediaFormat.KEY_MIME) ?: error("No sound track in the song file")
        val startUs = startMs * 1000
        val endUs = startUs + durationMs * 1000
        extractor.seekTo(startUs, MediaExtractor.SEEK_TO_CLOSEST_SYNC)

        val dec = MediaCodec.createDecoderByType(mime).also { decoder = it }
        dec.configure(sourceFormat, null, null, 0)
        dec.start()

        var sampleRate = 44_100
        var channels = 2
        var framesLeft = Long.MAX_VALUE // PCM frames still wanted, set once the rate is known
        var nextPtsUs = -1L
        var extractorDone = false
        var decoderDone = false
        var encoderDone = false
        // decoded PCM waiting for the encoder, and how much of it is already handed over
        var pending: ByteArray? = null
        var pendingAt = 0
        var pendingEos = false
        val info = MediaCodec.BufferInfo()

        while (!encoderDone) {
            currentCoroutineContext().ensureActive()
            var moved = false

            if (!extractorDone) {
                val input = dec.dequeueInputBuffer(0)
                if (input >= 0) {
                    moved = true
                    val buffer = dec.getInputBuffer(input) ?: error("The sound decoder gave no buffer")
                    val size = extractor.readSampleData(buffer, 0)
                    val pts = extractor.sampleTime
                    if (size < 0 || pts > endUs) {
                        dec.queueInputBuffer(input, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        extractorDone = true
                    } else {
                        dec.queueInputBuffer(input, 0, size, pts, 0)
                        extractor.advance()
                        onProgress(((pts - startUs).toFloat() / (durationMs * 1000)).coerceIn(0f, 1f))
                    }
                }
            }

            if (pending == null && !pendingEos && !decoderDone) {
                val index = dec.dequeueOutputBuffer(info, 0)
                when {
                    index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        moved = true
                        val f = dec.outputFormat
                        if (f.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                            f.getInteger(MediaFormat.KEY_PCM_ENCODING) != android.media.AudioFormat.ENCODING_PCM_16BIT
                        ) error("The song file's sound is in a shape that can't be cut")
                        sampleRate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceIn(1, 2)
                        framesLeft = durationMs * sampleRate / 1000
                        val encFormat = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, sampleRate, channels).apply {
                            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                            setInteger(MediaFormat.KEY_BIT_RATE, 128_000)
                            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16_384)
                        }
                        encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC).also {
                            it.configure(encFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                            it.start()
                        }
                    }
                    index >= 0 -> {
                        moved = true
                        val eos = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                        val buffer = dec.getOutputBuffer(index)
                        var bytes = ByteArray(0)
                        if (buffer != null && info.size > 0) {
                            buffer.position(info.offset); buffer.limit(info.offset + info.size)
                            bytes = ByteArray(info.size).also { buffer.get(it) }
                            // drop the part before the picked lines start (the seek lands on a sync point)
                            val frameBytes = channels * 2
                            if (info.presentationTimeUs < startUs) {
                                val skipFrames = (startUs - info.presentationTimeUs) * sampleRate / 1_000_000
                                val skip = (skipFrames * frameBytes).toInt().coerceAtMost(bytes.size)
                                bytes = bytes.copyOfRange(skip - skip % frameBytes, bytes.size)
                            }
                            // and anything past the video's length
                            val want = (framesLeft * frameBytes).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                            if (bytes.size > want) bytes = bytes.copyOf(want - want % frameBytes)
                            framesLeft -= bytes.size / frameBytes
                            if (nextPtsUs < 0) nextPtsUs = (info.presentationTimeUs - startUs).coerceAtLeast(0)
                        }
                        dec.releaseOutputBuffer(index, false)
                        if (eos || framesLeft <= 0) { decoderDone = true; pendingEos = true }
                        if (bytes.isNotEmpty()) { pending = bytes; pendingAt = 0 }
                    }
                }
            }

            val enc = encoder
            if (enc != null && (pending != null || pendingEos)) {
                val input = enc.dequeueInputBuffer(0)
                if (input >= 0) {
                    moved = true
                    val buffer = enc.getInputBuffer(input) ?: error("The sound encoder gave no buffer")
                    val bytes = pending
                    if (bytes == null) {
                        enc.queueInputBuffer(input, 0, 0, nextPtsUs.coerceAtLeast(0), MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        pendingEos = false
                    } else {
                        val frameBytes = channels * 2
                        val chunk = minOf(buffer.remaining(), bytes.size - pendingAt).let { it - it % frameBytes }
                        buffer.clear(); buffer.put(bytes, pendingAt, chunk)
                        enc.queueInputBuffer(input, 0, chunk, nextPtsUs.coerceAtLeast(0), 0)
                        nextPtsUs = nextPtsUs.coerceAtLeast(0) + (chunk / frameBytes) * 1_000_000L / sampleRate
                        pendingAt += chunk
                        if (pendingAt >= bytes.size) {
                            pending = null; pendingAt = 0
                        }
                    }
                }
            }

            if (enc != null) {
                val index = enc.dequeueOutputBuffer(info, 0)
                when {
                    index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        moved = true
                        track = muxer.addTrack(enc.outputFormat)
                        muxer.start(); started = true
                    }
                    index >= 0 -> {
                        moved = true
                        val buffer = enc.getOutputBuffer(index)
                        if (buffer != null && info.size > 0 && started &&
                            info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0
                        ) {
                            buffer.position(info.offset); buffer.limit(info.offset + info.size)
                            muxer.writeSampleData(track, buffer, info)
                        }
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) encoderDone = true
                        enc.releaseOutputBuffer(index, false)
                    }
                }
            }

            if (!moved) delay(2)
        }
        if (!started) error("The song file's sound couldn't be cut")
    } finally {
        decoder?.let { runCatching { it.stop() }; it.release() }
        encoder?.let { runCatching { it.stop() }; it.release() }
        if (started) runCatching { muxer.stop() }
        muxer.release()
        extractor.release()
    }
}

/** Copies the video track of [video] and the sound track of [audio] into one MP4, samples untouched. */
private suspend fun joinTracks(video: File, audio: File, out: File, onProgress: (Float) -> Unit) {
    val muxer = MediaMuxer(out.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
    val extractors = mutableListOf<MediaExtractor>()
    var started = false
    try {
        val jobs = listOf(video to "video/", audio to "audio/").map { (file, kind) ->
            val extractor = MediaExtractor().also { extractors += it }
            extractor.setDataSource(file.absolutePath)
            val index = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith(kind) == true
            } ?: error("A piece of the video is missing")
            extractor.selectTrack(index)
            extractor to muxer.addTrack(extractor.getTrackFormat(index))
        }
        muxer.start(); started = true
        val buffer = ByteBuffer.allocate(1024 * 1024)
        val info = MediaCodec.BufferInfo()
        jobs.forEachIndexed { n, (extractor, track) ->
            while (true) {
                currentCoroutineContext().ensureActive()
                buffer.clear()
                val size = extractor.readSampleData(buffer, 0)
                if (size < 0) break
                // Extractor sample flags and codec buffer flags are different sets; only the sync
                // (key frame) and partial marks carry over to the muxer.
                val flags = (if (extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0)
                    MediaCodec.BUFFER_FLAG_KEY_FRAME else 0) or
                    (if (extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_PARTIAL_FRAME != 0)
                        MediaCodec.BUFFER_FLAG_PARTIAL_FRAME else 0)
                info.set(0, size, extractor.sampleTime, flags)
                muxer.writeSampleData(track, buffer, info)
                extractor.advance()
            }
            onProgress((n + 1).toFloat() / jobs.size)
        }
    } finally {
        if (started) runCatching { muxer.stop() }
        muxer.release()
        extractors.forEach { it.release() }
    }
}
