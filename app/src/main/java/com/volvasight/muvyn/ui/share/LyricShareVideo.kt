package com.volvasight.muvyn.ui.share

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.opengl.EGL14
import android.opengl.EGLExt
import android.opengl.GLES20
import android.opengl.GLUtils
import android.os.Build
import android.view.Surface
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive

/**
 * Rendering the lyric video on the phone itself: frames drawn on a Canvas (see [drawLyricFrame]) are fed to an
 * AVC encoder with explicit timestamps, so the video renders as fast as the encoder goes instead of in real
 * time. Sound, when the song's file is already on the phone, is cut from that file and re-encoded to AAC —
 * streaming audio is never fetched for a share behind the listener's back (the page offers a plainly-labelled
 * download first instead). Three small passes (video, sound, join) keep each codec simple and let a sound
 * failure fall back to a silent video instead of no video.
 *
 * One zero point rules all three passes: video time 0 is the song moment the first picked line starts, the
 * frame at time t shows the words sung at that moment, and the sound sample at time t is the song at that
 * same moment. [AudioTimeline] is what keeps the sound honest to that — see its note for the two ways the
 * old cut drifted (a seek landing past the start, and the AAC encoder's priming).
 *
 * The picture pass is the fragile one: phones disagree about AVC encoders. Some reject the flexible YUV image
 * format outright, some accept it and then give no input image, some produce B-frames whose timestamps a muxer
 * refuses, and a few write a file nothing can play. So the picture is tried as a short rotation of attempts —
 * the phone's hardware encoder with each input shape it claims to take (flexible, planar and semi-planar YUV
 * images, then a GL surface), another encoder, the software encoder — each attempt's file checked to actually
 * hold a playable video track before it counts. Baseline profile (no B-frames) is asked for first, since that
 * is what keeps sample timestamps in order for the muxer; dropping it is the last resort, not the default.
 */

/** Where the sound may be cut from: only a file already on the phone. */
sealed interface AudioSegment {
    data class FromFile(val path: String) : AudioSegment
    data class FromUri(val uri: Uri) : AudioSegment
}

private const val FPS = 30

/**
 * Priming samples an AAC-LC encoder puts before the first real sample: the decoded sound starts this many
 * frames late unless something says otherwise, and neither the encoder's output format nor [MediaMuxer]
 * carries the number, so players play the priming as ~46 ms of silence at 44.1 kHz (~43 ms at 48 kHz) and
 * every word lands that much behind its lyric. Measured on Android's own AAC encoder (the one
 * createEncoderByType hands out); an encoder that does report its delay (KEY_ENCODER_DELAY) is believed
 * over this. The join shifts the sound track earlier by this much, which the muxer writes as an edit list
 * starting the track past the priming — the standard MP4 way of saying "skip these".
 */
internal const val AAC_PRIMING_FRAMES = 2048

/** How long [frames] of priming last at [sampleRate], in microseconds. */
internal fun aacPrimingUs(frames: Int, sampleRate: Int): Long =
    if (frames <= 0 || sampleRate <= 0) 0 else frames * 1_000_000L / sampleRate

/**
 * How much earlier the join moves the sound track so its first real sample lands on the video's zero, given
 * the first stamp the AAC encoder put on its output. The usual encoder stamps from 0 with the priming inside
 * the samples, so the whole priming is shifted past; one that stamps a gap before its sound needs the gap
 * and the priming both; one that already stamps negative has accounted for its priming in the stamps (the
 * muxer's edit list then skips it), and shifting again would put the vocal early instead.
 */
internal fun audioShiftUs(firstOutputPtsUs: Long?, primingFrames: Int, sampleRate: Int): Long = when {
    firstOutputPtsUs == null || firstOutputPtsUs < 0 -> 0
    else -> firstOutputPtsUs + aacPrimingUs(primingFrames, sampleRate)
}

/** Frames from the video's zero to a song moment [deltaUs] after it, rounded to the nearest frame. */
internal fun framesAtUs(deltaUs: Long, sampleRate: Int): Long {
    val scaled = deltaUs * sampleRate
    return if (scaled >= 0) (scaled + 500_000L) / 1_000_000L else -((-scaled + 500_000L) / 1_000_000L)
}

/**
 * Where each decoded chunk of the song belongs in the video, frame by frame. Video time 0 is the song moment
 * [startUs]; a chunk stamped with its song time is skipped into, padded before with silence, or trimmed so
 * that the frame placed at video time t is always the song at [startUs] + t — never merely "the next chunk
 * after the last one". That distinction is the sync bug this replaces: the old cut sought to the *closest*
 * sync point, which in a WebM/Opus download can sit seconds past the first line (sync points are cluster
 * starts there), and then stamped the first chunk it got at that gap — or, once the muxer's edit list had
 * its say in the join, at zero — so the vocal ran seconds away from the words lighting up. Seeking to the
 * sync point *before* the start and letting this plan skip sample-exactly to [startUs] cannot overshoot,
 * and a genuine gap in the file (or a decoder trimming its own priming) becomes silence in the right place
 * instead of everything after it sliding late.
 */
internal class AudioTimeline(val startUs: Long, durationMs: Long, val sampleRate: Int) {
    /** Frames the finished sound holds: exactly the video's length. */
    val totalFrames: Long = durationMs * sampleRate / 1000
    /** Frames placed so far, silence included: the next frame's place in the video. */
    var placedFrames: Long = 0
        private set
    /** Real song frames placed so far; zero at the end means the cut held no sound at all. */
    var contentFrames: Long = 0
        private set

    /** What to do with one decoded chunk: drop [skipFrames] of its head, lay [padFrames] of silence first,
     *  then keep [takeFrames] of it. */
    data class Plan(val skipFrames: Long, val padFrames: Long, val takeFrames: Long)

    fun plan(chunkPtsUs: Long, chunkFrames: Long): Plan {
        val room = (totalFrames - placedFrames).coerceAtLeast(0)
        // where this chunk's first frame belongs, against where the last placed frame ended
        val offset = framesAtUs(chunkPtsUs - startUs, sampleRate) - placedFrames
        val skip = (-offset).coerceIn(0, chunkFrames)
        val pad = offset.coerceIn(0, room)
        val take = minOf(chunkFrames - skip, room - pad).coerceAtLeast(0)
        placedFrames += pad + take
        contentFrames += take
        return Plan(skip, pad, take)
    }

    /** Silence still owed at the end (the song ran out before the video did); placing it ends the track
     *  exactly at the video's length instead of short. */
    fun tailPadFrames(): Long {
        val pad = (totalFrames - placedFrames).coerceAtLeast(0)
        placedFrames += pad
        return pad
    }
}

/** How frames reach an encoder: as a YUV image in one of its colour formats, or drawn on its input surface. */
internal enum class VideoInputKind { IMAGE_FLEXIBLE, IMAGE_PLANAR, IMAGE_SEMIPLANAR, SURFACE }

/** One AVC encoder the phone offers, as far as choosing between them needs to know. [name] null = the system's pick. */
internal data class EncoderCandidate(
    val name: String?,
    val hardware: Boolean,
    val colorFormats: Set<Int>,
    val sizeSupported: Boolean,
    val bitrateRange: IntRange?,
)

/** One try at the picture track: which encoder, fed how, at what bitrate, asking for Baseline profile or not. */
internal data class VideoAttempt(
    val encoderName: String?,
    val kind: VideoInputKind,
    val bitrate: Int,
    val baselineProfile: Boolean,
) {
    override fun toString(): String =
        "${encoderName ?: "system encoder"} ${kind.name.lowercase().replace('_', ' ')}" +
            if (baselineProfile) "" else " (any profile)"
}

/**
 * The attempts to make, best first, from the encoders on offer. The first hardware encoder gets every input
 * shape it claims (the flexible image is always tried — some encoders take it without listing it), then another
 * hardware encoder and the software encoder with the two most compatible shapes, then the first encoder again
 * without the Baseline ask. Encoders that say the size is beyond them are left out unless every encoder says
 * so. The list is capped: a phone where nothing works should say so, not render the video eight times first.
 */
internal fun videoAttempts(candidates: List<EncoderCandidate>, width: Int, height: Int): List<VideoAttempt> {
    val wantedBitrate = (width * height * 4).coerceIn(1_500_000, 5_000_000)
    fun attempt(candidate: EncoderCandidate, kind: VideoInputKind, baseline: Boolean = true) = VideoAttempt(
        candidate.name, kind,
        candidate.bitrateRange?.let { wantedBitrate.coerceIn(it.first, it.last) } ?: wantedBitrate,
        baseline,
    )
    fun shapes(candidate: EncoderCandidate, all: Boolean): List<VideoInputKind> {
        val formats = candidate.colorFormats
        fun takes(format: Int) = formats.isEmpty() || format in formats
        val kinds = mutableListOf(VideoInputKind.IMAGE_FLEXIBLE)
        if (all && takes(MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Planar)) {
            kinds += VideoInputKind.IMAGE_PLANAR
        }
        if (all && takes(MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420SemiPlanar)) {
            kinds += VideoInputKind.IMAGE_SEMIPLANAR
        }
        if (takes(MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)) kinds += VideoInputKind.SURFACE
        return kinds
    }
    val usable = candidates.filter { it.sizeSupported }.ifEmpty { candidates }
    val sorted = usable.sortedWith(
        compareByDescending<EncoderCandidate> { it.hardware }.thenBy { it.name ?: "" }
    )
    val primary = sorted.firstOrNull()
        ?: return listOf(
            VideoAttempt(null, VideoInputKind.IMAGE_FLEXIBLE, wantedBitrate, true),
            VideoAttempt(null, VideoInputKind.SURFACE, wantedBitrate, true),
        )
    val attempts = mutableListOf<VideoAttempt>()
    shapes(primary, all = true).forEach { attempts += attempt(primary, it) }
    // if the Baseline ask itself is what this encoder refuses, that is learned before other encoders are tried
    attempts += attempt(primary, VideoInputKind.IMAGE_FLEXIBLE, baseline = false)
    // one more hardware encoder and the software one, with the shapes most likely to differ from the first try
    sorted.drop(1).firstOrNull { it.hardware }?.let { other ->
        shapes(other, all = false).forEach { attempts += attempt(other, it) }
    }
    sorted.firstOrNull { !it.hardware && it !== primary }?.let { software ->
        shapes(software, all = false).forEach { attempts += attempt(software, it) }
    }
    attempts += attempt(primary, VideoInputKind.SURFACE, baseline = false)
    return attempts.distinct().take(8)
}

/**
 * [block] tried once per attempt until one succeeds. Cancelling stops at once; every other failure is kept, and
 * when all attempts fail the error says how many tries the phone refused and carries the last one's cause, so
 * the message shown is the phone's real complaint rather than a shrug.
 */
internal suspend fun <T> retryVideoAttempts(
    attempts: List<VideoAttempt>,
    block: suspend (VideoAttempt) -> T,
): T {
    val failures = mutableListOf<Pair<VideoAttempt, Exception>>()
    for (attempt in attempts) {
        try {
            return block(attempt)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            failures += attempt to e
        }
    }
    val last = failures.lastOrNull()
    throw IllegalStateException(
        "the video encoder failed on this phone (${failures.size} " +
            "${if (failures.size == 1) "try" else "tries"}" +
            (last?.let { ", last: ${it.first} — ${it.second.message ?: it.second.javaClass.simpleName}" } ?: "") +
            ")",
        last?.second,
    ).apply { failures.dropLast(1).forEach { addSuppressed(it.second) } }
}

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
        var shiftUs = 0L
        if (audio != null) {
            withSound = try {
                shiftUs = renderAudioTrack(context, audioTmp, audio, audioStartMs, durationMs) {
                    onProgress(.65f + it * .25f)
                }
                true
            } catch (e: CancellationException) { throw e
            } catch (_: Exception) { false }
        }
        if (withSound) {
            // the sound track is shifted earlier by the AAC priming, so its first real sample — not the
            // encoder's silence before it — lands on the video's zero, with the first frame. A muxer that
            // refuses the shifted stamps costs the shift, not the sound: the join is tried again plain
            // (a few dozen ms late beats silent), and only a join that fails both ways costs the sound,
            // never the whole video: the silent picture is still a share
            withSound = try {
                try {
                    joinTracks(videoTmp, audioTmp, out, audioShiftUs = -shiftUs) { onProgress(.9f + it * .1f) }
                } catch (e: CancellationException) { throw e
                } catch (_: Exception) {
                    if (shiftUs == 0L) throw IllegalStateException("the tracks would not join")
                    out.delete()
                    joinTracks(videoTmp, audioTmp, out, audioShiftUs = 0) { onProgress(.9f + it * .1f) }
                }
                true
            } catch (e: CancellationException) { throw e
            } catch (_: Exception) { false }
        }
        if (!withSound) {
            out.delete() // a failed join may have left a partial file where the silent video belongs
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

/** The AVC encoders this phone offers, hardware first, with what each claims to take. */
private fun avcEncoders(width: Int, height: Int): List<EncoderCandidate> = runCatching {
    MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
        .filter { it.isEncoder && MediaFormat.MIMETYPE_VIDEO_AVC in it.supportedTypes }
        .map { info ->
            val capabilities = runCatching {
                info.getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_AVC)
            }.getOrNull()
            val video = capabilities?.videoCapabilities
            EncoderCandidate(
                name = info.name,
                hardware = if (Build.VERSION.SDK_INT >= 29) info.isHardwareAccelerated
                    else !info.name.startsWith("OMX.google") && !info.name.startsWith("c2.android"),
                colorFormats = capabilities?.colorFormats?.toSet().orEmpty(),
                sizeSupported = runCatching { video?.isSizeSupported(width, height) }.getOrNull() ?: true,
                bitrateRange = video?.bitrateRange?.let { it.lower..it.upper },
            )
        }
}.getOrDefault(emptyList())

/** Whether [file] holds a video track a player could open: the check an attempt must pass to count. */
private fun isPlayableVideo(file: File): Boolean {
    if (!file.isFile || file.length() < 1024) return false
    val extractor = MediaExtractor()
    return try {
        extractor.setDataSource(file.absolutePath)
        val track = (0 until extractor.trackCount).firstOrNull {
            extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true
        } ?: return false
        extractor.selectTrack(track)
        extractor.sampleTime >= 0
    } catch (_: Exception) {
        false
    } finally {
        extractor.release()
    }
}

/** The picture track alone: [frameAt] frames at [FPS], AVC, into an MP4, tried encoder by encoder. */
private suspend fun renderVideoTrack(
    out: File, ratio: LyricShareRatio, durationMs: Long,
    frameAt: (Long) -> Bitmap, onProgress: (Float) -> Unit,
) {
    retryVideoAttempts(videoAttempts(avcEncoders(ratio.videoW, ratio.videoH), ratio.videoW, ratio.videoH)) { attempt ->
        out.delete()
        renderVideoTrackAttempt(out, attempt, ratio, durationMs, frameAt, onProgress)
        if (!isPlayableVideo(out)) {
            error("the encoder wrote no playable video")
        }
    }
}

/** One attempt at the picture track, exactly as [attempt] says. Throws whatever the encoder throws. */
private suspend fun renderVideoTrackAttempt(
    out: File, attempt: VideoAttempt, ratio: LyricShareRatio, durationMs: Long,
    frameAt: (Long) -> Bitmap, onProgress: (Float) -> Unit,
) {
    val w = ratio.videoW; val h = ratio.videoH
    val frames = frameCount(durationMs, FPS)
    val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h).apply {
        setInteger(
            MediaFormat.KEY_COLOR_FORMAT, when (attempt.kind) {
                VideoInputKind.IMAGE_FLEXIBLE -> MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible
                VideoInputKind.IMAGE_PLANAR -> MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Planar
                VideoInputKind.IMAGE_SEMIPLANAR -> MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420SemiPlanar
                VideoInputKind.SURFACE -> MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface
            }
        )
        setInteger(MediaFormat.KEY_BIT_RATE, attempt.bitrate)
        setInteger(MediaFormat.KEY_FRAME_RATE, FPS)
        setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        if (attempt.baselineProfile) {
            // Baseline has no B-frames, so samples leave the encoder in presentation order and the muxer
            // never refuses one for arriving before its predecessor
            setInteger(MediaFormat.KEY_PROFILE, MediaCodecInfo.CodecProfileLevel.AVCProfileBaseline)
            setInteger(MediaFormat.KEY_LEVEL, MediaCodecInfo.CodecProfileLevel.AVCLevel42)
            if (Build.VERSION.SDK_INT >= 29) setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0)
        }
    }
    val codec = attempt.encoderName?.let { MediaCodec.createByCodecName(it) }
        ?: MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
    val muxer = MediaMuxer(out.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
    var surface: Surface? = null
    var renderer: SurfaceFrameRenderer? = null
    var track = -1
    var started = false
    var lastPtsUs = -1L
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
                    if (++idleRounds > 300) error("The video encoder stopped answering")
                }
                index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    if (!started) {
                        track = muxer.addTrack(codec.outputFormat)
                        muxer.start(); started = true
                    }
                }
                index >= 0 -> {
                    idleRounds = 0
                    val buffer = codec.getOutputBuffer(index)
                    if (buffer != null && info.size > 0 && started &&
                        info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0
                    ) {
                        // a sample stamped before the one before it is one the muxer would refuse; the
                        // picture matters more than the encoder's exact stamp, so it is nudged into order
                        if (info.presentationTimeUs <= lastPtsUs) {
                            info.presentationTimeUs = lastPtsUs + 1
                        }
                        lastPtsUs = info.presentationTimeUs
                        buffer.position(info.offset); buffer.limit(info.offset + info.size)
                        muxer.writeSampleData(track, buffer, info)
                    }
                    val eos = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                    codec.releaseOutputBuffer(index, false)
                    if (eos) return true
                }
                // INFO_OUTPUT_BUFFERS_CHANGED and friends: nothing to do, ask again
            }
        }
    }
    try {
        codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        if (attempt.kind == VideoInputKind.SURFACE) {
            surface = codec.createInputSurface()
            renderer = SurfaceFrameRenderer(surface, w, h)
        }
        codec.start()
        for (frame in 0 until frames) {
            currentCoroutineContext().ensureActive()
            onProgress(frame.toFloat() / frames)
            val bitmap = frameAt(frame * 1000L / FPS)
            val ptsUs = frame * 1_000_000L / FPS
            if (renderer != null) {
                drain(end = false)
                renderer.draw(bitmap, ptsUs * 1000)
            } else {
                var input = codec.dequeueInputBuffer(10_000)
                var waits = 0
                while (input < 0) {
                    drain(end = false)
                    if (++waits > 300) error("The video encoder stopped answering")
                    input = codec.dequeueInputBuffer(10_000)
                }
                if (bitmap !== lastBitmap) { lastYuv = Yuv.of(bitmap); lastBitmap = bitmap }
                val image = codec.getInputImage(input)
                    ?: error("The video encoder gave no frame to draw on")
                lastYuv!!.writeInto(image, w, h)
                codec.queueInputBuffer(input, 0, 0, ptsUs, 0)
            }
            drain(end = false)
        }
        if (renderer != null) {
            codec.signalEndOfInputStream()
        } else {
            var input = codec.dequeueInputBuffer(10_000)
            var waits = 0
            while (input < 0) {
                drain(end = false)
                if (++waits > 300) error("The video encoder stopped answering")
                input = codec.dequeueInputBuffer(10_000)
            }
            codec.queueInputBuffer(input, 0, 0, durationMs * 1000, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
        }
        drain(end = true)
        if (!started) error("The video encoder produced nothing")
    } finally {
        renderer?.release()
        surface?.release()
        runCatching { codec.stop() }; codec.release()
        if (started) runCatching { muxer.stop() }
        muxer.release()
    }
}

/**
 * Draws bitmaps onto an encoder's input surface through GL, stamping each with its presentation time — the one
 * input shape every AVC encoder is built for, since it is how the camera feeds them. The texture is re-uploaded
 * only when the bitmap changes; unchanged frames are presented again with a new stamp.
 */
private class SurfaceFrameRenderer(surface: Surface, private val width: Int, private val height: Int) {
    private val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
    private var context = EGL14.EGL_NO_CONTEXT
    private var eglSurface = EGL14.EGL_NO_SURFACE
    private var program = 0
    private var texture = 0
    private var lastBitmap: Bitmap? = null

    init {
        check(display != EGL14.EGL_NO_DISPLAY) { "No GL display for the video encoder surface" }
        val version = IntArray(2)
        check(EGL14.eglInitialize(display, version, 0, version, 1)) { "GL would not start" }
        val configAttribs = intArrayOf(
            EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
            // the attribute that makes a config usable for an encoder surface at all
            EGLExt.EGL_RECORDABLE_ANDROID, 1,
            EGL14.EGL_NONE,
        )
        val configs = arrayOfNulls<android.opengl.EGLConfig>(1)
        val count = IntArray(1)
        check(
            EGL14.eglChooseConfig(display, configAttribs, 0, configs, 0, 1, count, 0) && count[0] > 0
        ) { "No GL config for the video encoder surface" }
        context = EGL14.eglCreateContext(
            display, configs[0], EGL14.EGL_NO_CONTEXT,
            intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0,
        )
        check(context != EGL14.EGL_NO_CONTEXT) { "No GL context for the video encoder surface" }
        eglSurface = EGL14.eglCreateWindowSurface(
            display, configs[0], surface, intArrayOf(EGL14.EGL_NONE), 0,
        )
        check(eglSurface != EGL14.EGL_NO_SURFACE) { "No GL surface for the video encoder" }
        check(EGL14.eglMakeCurrent(display, eglSurface, eglSurface, context)) { "GL would not take the surface" }
        program = buildProgram()
        val textures = IntArray(1)
        GLES20.glGenTextures(1, textures, 0)
        texture = textures[0]
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texture)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
    }

    private fun buildProgram(): Int {
        fun shader(type: Int, source: String): Int {
            val id = GLES20.glCreateShader(type)
            GLES20.glShaderSource(id, source)
            GLES20.glCompileShader(id)
            val status = IntArray(1)
            GLES20.glGetShaderiv(id, GLES20.GL_COMPILE_STATUS, status, 0)
            check(status[0] != 0) { "The video surface shader would not compile" }
            return id
        }
        val id = GLES20.glCreateProgram()
        GLES20.glAttachShader(
            id, shader(
                GLES20.GL_VERTEX_SHADER,
                "attribute vec4 aPosition; attribute vec2 aTexCoord; varying vec2 vTexCoord;" +
                    "void main() { gl_Position = aPosition; vTexCoord = aTexCoord; }",
            )
        )
        GLES20.glAttachShader(
            id, shader(
                GLES20.GL_FRAGMENT_SHADER,
                "precision mediump float; varying vec2 vTexCoord; uniform sampler2D uTexture;" +
                    "void main() { gl_FragColor = texture2D(uTexture, vTexCoord); }",
            )
        )
        GLES20.glLinkProgram(id)
        val status = IntArray(1)
        GLES20.glGetProgramiv(id, GLES20.GL_LINK_STATUS, status, 0)
        check(status[0] != 0) { "The video surface shader would not link" }
        return id
    }

    /** Presents [bitmap] as the frame at [ptsNs]. */
    fun draw(bitmap: Bitmap, ptsNs: Long) {
        GLES20.glViewport(0, 0, width, height)
        GLES20.glUseProgram(program)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texture)
        if (bitmap !== lastBitmap) {
            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bitmap, 0)
            lastBitmap = bitmap
        }
        // a full-screen quad; texture v runs the other way to the bitmap's rows, so it is flipped here
        val vertices = floatBufferOf(
            -1f, -1f, 0f, 1f,
            1f, -1f, 1f, 1f,
            -1f, 1f, 0f, 0f,
            1f, 1f, 1f, 0f,
        )
        val position = GLES20.glGetAttribLocation(program, "aPosition")
        val texCoord = GLES20.glGetAttribLocation(program, "aTexCoord")
        vertices.position(0)
        GLES20.glEnableVertexAttribArray(position)
        GLES20.glVertexAttribPointer(position, 2, GLES20.GL_FLOAT, false, 16, vertices)
        vertices.position(2)
        GLES20.glEnableVertexAttribArray(texCoord)
        GLES20.glVertexAttribPointer(texCoord, 2, GLES20.GL_FLOAT, false, 16, vertices)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GLES20.glDisableVertexAttribArray(position)
        GLES20.glDisableVertexAttribArray(texCoord)
        EGLExt.eglPresentationTimeANDROID(display, eglSurface, ptsNs)
        check(EGL14.eglSwapBuffers(display, eglSurface)) { "The video encoder surface refused a frame" }
    }

    fun release() {
        if (display == EGL14.EGL_NO_DISPLAY) return
        EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
        if (eglSurface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, eglSurface)
        if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context)
        EGL14.eglTerminate(display)
    }

    private fun floatBufferOf(vararg values: Float): FloatBuffer =
        ByteBuffer.allocateDirect(values.size * 4).order(ByteOrder.nativeOrder())
            .asFloatBuffer().apply { put(values); position(0) }
}

/** A frame as tight Y, U and V planes (BT.601 limited range, what AVC expects). */
private class Yuv(val y: ByteArray, val u: ByteArray, val v: ByteArray) {
    fun writeInto(image: android.media.Image, w: Int, h: Int) {
        val planes = image.planes
        if (planes.size < 3) error("The video encoder's frame has no colour planes")
        // the visible picture may sit inside a larger coded frame; the crop says where
        val crop = image.cropRect
        writePlane(planes[0], y, w, h, crop.left, crop.top)
        writePlane(planes[1], u, w / 2, h / 2, crop.left / 2, crop.top / 2)
        writePlane(planes[2], v, w / 2, h / 2, crop.left / 2, crop.top / 2)
    }

    private fun writePlane(
        plane: android.media.Image.Plane, src: ByteArray, w: Int, h: Int, cropLeft: Int, cropTop: Int,
    ) {
        // a plane's buffer may start part-way into its storage (the V of a semi-planar frame does), and
        // absolute writes count from the storage's start, so the plane's own start is added to every index
        val buffer = plane.buffer.duplicate()
        val base = buffer.position()
        val last = base + (cropTop + h - 1) * plane.rowStride + (cropLeft + w - 1) * plane.pixelStride
        if (last >= buffer.limit()) error("The video encoder's frame is smaller than the picture")
        if (plane.pixelStride == 1 && plane.rowStride == w && cropLeft == 0) {
            buffer.position(base + cropTop * plane.rowStride)
            buffer.put(src, 0, w * h)
            return
        }
        for (row in 0 until h) {
            var at = base + (cropTop + row) * plane.rowStride + cropLeft * plane.pixelStride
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
 * Decoded sound reshaped for the AAC encoder: 16-bit, at most stereo, at most 48 kHz. A downloaded hi-res or
 * surround file, or a decoder that hands over float samples, is converted instead of refused — the first two
 * channels are kept, the rate is resampled linearly (a share clip does not need studio resampling), and float
 * samples are scaled to 16-bit. Already-shaped sound comes back as itself, trimmed to a whole frame.
 */
internal fun pcmForEncoder(
    bytes: ByteArray, channels: Int, sampleRate: Int, floatPcm: Boolean,
    outChannels: Int, outRate: Int,
): ByteArray {
    val bytesPerSample = if (floatPcm) 4 else 2
    val frameBytes = channels * bytesPerSample
    if (frameBytes <= 0) return ByteArray(0)
    val frames = bytes.size / frameBytes
    if (!floatPcm && channels == outChannels && sampleRate == outRate) {
        return bytes.copyOf(frames * frameBytes)
    }
    val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
    fun sample(frame: Int, channel: Int): Float {
        val at = (frame * channels + channel) * bytesPerSample
        return if (floatPcm) buffer.getFloat(at) * 32767f else buffer.getShort(at).toFloat()
    }
    val outFrames = if (sampleRate == outRate) frames
        else (frames.toLong() * outRate / sampleRate).toInt()
    val out = ByteBuffer.allocate(outFrames * outChannels * 2).order(ByteOrder.LITTLE_ENDIAN)
    for (frame in 0 until outFrames) {
        val sourceAt = if (sampleRate == outRate) frame.toDouble()
            else frame.toDouble() * sampleRate / outRate
        val first = sourceAt.toInt().coerceAtMost(maxOf(0, frames - 1))
        val second = minOf(first + 1, maxOf(0, frames - 1))
        val mix = (sourceAt - first).toFloat()
        for (channel in 0 until outChannels) {
            val from = minOf(channel, channels - 1)
            val value = sample(first, from) * (1 - mix) + sample(second, from) * mix
            out.putShort(value.toInt().coerceIn(-32768, 32767).toShort())
        }
    }
    return out.array()
}

/**
 * The sound alone: [durationMs] of [audio] from [startMs], decoded and re-encoded as AAC in an MP4, so any file
 * the phone can play (the downloaded m4a/webm/flac, a local mp3) fits the video. Throws when it can't be read.
 * Decoded chunks queue up whether or not the encoder exists yet — a decoder that speaks before naming its
 * format must not deadlock the pass — and a stall is an error, not a hang.
 *
 * The cut is sample-exact against the video's zero (see [AudioTimeline]): the seek lands on the sync point
 * *before* [startMs] — the closest one can sit seconds past it in a WebM download, which is how the vocal
 * used to drift away from the words — and decoded sound before the start is skipped frame by frame, gaps
 * become silence where they belong, and the encoder is stamped from a frame count, so no rounding or
 * decoder quirk accumulates. Returns how much earlier the join must move the track (the AAC priming, see [audioShiftUs]).
 */
private suspend fun renderAudioTrack(
    context: Context, out: File, audio: AudioSegment, startMs: Long, durationMs: Long,
    onProgress: (Float) -> Unit,
): Long {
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
        // before the start, never past it: what is decoded early is skipped exactly, what is sought past
        // would be missing from the cut and everything after it would sit late against the words
        extractor.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)

        val dec = MediaCodec.createDecoderByType(mime).also { decoder = it }
        dec.configure(sourceFormat, null, null, 0)
        dec.start()

        var srcRate = if (sourceFormat.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
            sourceFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        } else 44_100
        var srcChannels = if (sourceFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
            sourceFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        } else 2
        var floatPcm = false
        var outRate = srcRate.coerceAtMost(48_000)
        var outChannels = srcChannels.coerceIn(1, 2)
        // where decoded chunks belong in the video; made with the encoder, whose rate it counts in
        var timeline: AudioTimeline? = null
        // frames handed to the encoder so far: its stamps come from this count, never from adding up
        // per-chunk durations, so they cannot drift from the frames themselves
        var framesQueued = 0L
        var primingFrames = AAC_PRIMING_FRAMES
        // the first stamp the encoder puts on its sound: usually 0, with the priming inside the samples;
        // an encoder that already stamps past its priming (negative, or a gap) must not be shifted twice
        var firstOutputPtsUs: Long? = null
        var extractorDone = false
        var decoderDone = false
        var encoderDone = false
        var eosQueued = false
        var tailDone = false
        // decoded PCM waiting to be placed, each chunk with the time it was sung at
        val queue = ArrayDeque<Pair<ByteArray, Long>>()
        // placed PCM waiting for the encoder, in video order (silence pads included)
        val ready = ArrayDeque<ByteArray>()
        // the chunk being handed over, and how much of it is handed over
        var head: ByteArray? = null
        var headAt = 0
        val info = MediaCodec.BufferInfo()
        var lastMovedAt = System.currentTimeMillis()

        fun ensureEncoder() {
            if (encoder != null) return
            outRate = srcRate.coerceAtMost(48_000)
            outChannels = srcChannels.coerceIn(1, 2)
            timeline = AudioTimeline(startUs, durationMs, outRate)
            val encFormat = MediaFormat.createAudioFormat(
                MediaFormat.MIMETYPE_AUDIO_AAC, outRate, outChannels,
            ).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, 128_000)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16_384)
            }
            encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC).also {
                it.configure(encFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                it.start()
            }
        }

        // silence owed by a gap (or the song ending early), queued a second at a time so a long gap
        // never becomes one huge array
        fun enqueueSilence(frames: Long) {
            var left = frames
            val frameBytes = outChannels * 2
            while (left > 0) {
                val piece = minOf(left, outRate.toLong())
                ready.addLast(ByteArray((piece * frameBytes).toInt()))
                left -= piece
            }
        }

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

            if (!decoderDone) {
                val index = dec.dequeueOutputBuffer(info, 0)
                when {
                    index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        moved = true
                        val f = dec.outputFormat
                        if (f.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                            floatPcm = f.getInteger(MediaFormat.KEY_PCM_ENCODING) ==
                                android.media.AudioFormat.ENCODING_PCM_FLOAT
                        }
                        if (f.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                            srcRate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        }
                        if (f.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                            srcChannels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        }
                        ensureEncoder()
                    }
                    index >= 0 -> {
                        moved = true
                        val eos = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                        val buffer = dec.getOutputBuffer(index)
                        if (buffer != null && info.size > 0) {
                            buffer.position(info.offset); buffer.limit(info.offset + info.size)
                            queue.addLast(
                                ByteArray(info.size).also { buffer.get(it) } to info.presentationTimeUs
                            )
                        }
                        dec.releaseOutputBuffer(index, false)
                        if (eos) decoderDone = true
                    }
                }
            }
            // a decoder that never names its format still gets an encoder, from the file's own numbers
            if (encoder == null && decoderDone) ensureEncoder()

            // place the next decoded chunk on the timeline: the part before the picked lines start (the
            // seek landed on the sync point before it) is skipped frame-exactly, a gap before the chunk
            // becomes silence in its place, and nothing past the video's length is kept
            val line = timeline
            if (line != null && queue.isNotEmpty() && ready.size < 8) {
                val (raw, ptsUs) = queue.removeFirst()
                val bytes = pcmForEncoder(raw, srcChannels, srcRate, floatPcm, outChannels, outRate)
                val frameBytes = outChannels * 2
                val plan = line.plan(ptsUs, (bytes.size / frameBytes).toLong())
                if (plan.padFrames > 0) enqueueSilence(plan.padFrames)
                if (plan.takeFrames > 0) {
                    val from = (plan.skipFrames * frameBytes).toInt()
                    val to = from + (plan.takeFrames * frameBytes).toInt()
                    ready.addLast(bytes.copyOfRange(from, to))
                }
                moved = true
            }

            // the song ran out (or the cut is complete): silence fills whatever of the video is left, so
            // the sound track ends with the picture; a cut that held no song at all is an error, not a
            // silent track pretending to be sound
            if (line != null && decoderDone && queue.isEmpty() && !tailDone) {
                tailDone = true
                if (line.contentFrames == 0L) error("The song file holds no sound where the picked lines are")
                enqueueSilence(line.tailPadFrames())
                moved = true
            }

            if (head == null && ready.isNotEmpty()) { head = ready.removeFirst(); headAt = 0 }

            val enc = encoder
            if (enc != null && (head != null || tailDone && ready.isEmpty() && !eosQueued)) {
                val input = enc.dequeueInputBuffer(0)
                if (input >= 0) {
                    moved = true
                    val buffer = enc.getInputBuffer(input) ?: error("The sound encoder gave no buffer")
                    val bytes = head
                    if (bytes == null) {
                        enc.queueInputBuffer(
                            input, 0, 0, framesQueued * 1_000_000L / outRate,
                            MediaCodec.BUFFER_FLAG_END_OF_STREAM,
                        )
                        eosQueued = true
                    } else {
                        val frameBytes = outChannels * 2
                        buffer.clear()
                        val chunk = minOf(buffer.remaining(), bytes.size - headAt)
                            .let { it - it % frameBytes }
                        if (chunk <= 0) error("The sound encoder gave no room for the sound")
                        buffer.put(bytes, headAt, chunk)
                        enc.queueInputBuffer(input, 0, chunk, framesQueued * 1_000_000L / outRate, 0)
                        framesQueued += chunk / frameBytes
                        headAt += chunk
                        if (headAt >= bytes.size) { head = null; headAt = 0 }
                    }
                }
            }

            if (enc != null) {
                val index = enc.dequeueOutputBuffer(info, 0)
                when {
                    index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        moved = true
                        // an encoder that names its own priming is believed over the usual figure
                        val delay = enc.outputFormat
                            .takeIf { it.containsKey(MediaFormat.KEY_ENCODER_DELAY) }
                            ?.getInteger(MediaFormat.KEY_ENCODER_DELAY) ?: 0
                        if (delay > 0) primingFrames = delay
                        if (!started) {
                            track = muxer.addTrack(enc.outputFormat)
                            muxer.start(); started = true
                        }
                    }
                    index >= 0 -> {
                        moved = true
                        val buffer = enc.getOutputBuffer(index)
                        if (buffer != null && info.size > 0 && started &&
                            info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0
                        ) {
                            if (firstOutputPtsUs == null) firstOutputPtsUs = info.presentationTimeUs
                            buffer.position(info.offset); buffer.limit(info.offset + info.size)
                            muxer.writeSampleData(track, buffer, info)
                        }
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) encoderDone = true
                        enc.releaseOutputBuffer(index, false)
                    }
                }
            }

            if (moved) {
                lastMovedAt = System.currentTimeMillis()
            } else {
                if (System.currentTimeMillis() - lastMovedAt > 10_000) {
                    error("The sound decoder stopped answering")
                }
                delay(2)
            }
        }
        if (!started) error("The song file's sound couldn't be cut")
        return audioShiftUs(firstOutputPtsUs, primingFrames, outRate)
    } finally {
        decoder?.let { runCatching { it.stop() }; it.release() }
        encoder?.let { runCatching { it.stop() }; it.release() }
        if (started) runCatching { muxer.stop() }
        muxer.release()
        extractor.release()
    }
}

/**
 * Copies the video track of [video] and the sound track of [audio] into one MP4, samples untouched, written in
 * the order they play across both tracks — the order muxers are built for. The sound's stamps are moved by
 * [audioShiftUs] (negative by the AAC priming, so the first real sample lands on the video's zero and the
 * muxer writes the edit list that skips the priming); the picture's are left alone, its first frame already
 * being the zero. Each sample gets a buffer its own size, so a large key frame cannot overflow a fixed one.
 */
private suspend fun joinTracks(
    video: File, audio: File, out: File, audioShiftUs: Long, onProgress: (Float) -> Unit,
) {
    val muxer = MediaMuxer(out.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
    val extractors = mutableListOf<MediaExtractor>()
    var started = false
    try {
        class Job(val extractor: MediaExtractor, val track: Int, val shiftUs: Long) {
            var ptsUs: Long? = extractor.sampleTime.takeIf { it >= 0 }?.plus(shiftUs)
            fun advance() {
                extractor.advance()
                ptsUs = extractor.sampleTime.takeIf { it >= 0 }?.plus(shiftUs)
            }
        }
        val jobs = listOf(Triple(video, "video/", 0L), Triple(audio, "audio/", audioShiftUs)).map { (file, kind, shift) ->
            val extractor = MediaExtractor().also { extractors += it }
            extractor.setDataSource(file.absolutePath)
            val index = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith(kind) == true
            } ?: error("A piece of the video is missing")
            extractor.selectTrack(index)
            Job(extractor, muxer.addTrack(extractor.getTrackFormat(index)), shift)
        }
        muxer.start(); started = true
        val info = MediaCodec.BufferInfo()
        val totalBytes = (video.length() + audio.length()).coerceAtLeast(1)
        var writtenBytes = 0L
        while (true) {
            currentCoroutineContext().ensureActive()
            val job = jobs.filter { it.ptsUs != null }.minByOrNull { it.ptsUs!! } ?: break
            val buffer = ByteBuffer.allocate(4 * 1024 * 1024)
            val read = job.extractor.readSampleData(buffer, 0)
            if (read < 0) { job.ptsUs = null; continue }
            // Extractor sample flags and codec buffer flags are different sets; only the sync
            // (key frame) and partial marks carry over to the muxer.
            val flags = (if (job.extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0)
                MediaCodec.BUFFER_FLAG_KEY_FRAME else 0) or
                (if (job.extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_PARTIAL_FRAME != 0)
                    MediaCodec.BUFFER_FLAG_PARTIAL_FRAME else 0)
            info.set(0, read, job.extractor.sampleTime + job.shiftUs, flags)
            muxer.writeSampleData(job.track, buffer, info)
            writtenBytes += read
            onProgress((writtenBytes.toFloat() / totalBytes).coerceIn(0f, 1f))
            job.advance()
        }
    } finally {
        if (started) runCatching { muxer.stop() }
        muxer.release()
        extractors.forEach { it.release() }
    }
}
