package com.volvasight.muvyn.ui.share

import android.media.MediaCodecInfo
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class LyricShareVideoTest {
    private val flexible = MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible
    private val planar = MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Planar
    private val semiplanar = MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420SemiPlanar
    private val surface = MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface

    private fun encoder(
        name: String, hardware: Boolean,
        formats: Set<Int> = setOf(flexible, planar, semiplanar, surface),
        sizeSupported: Boolean = true,
        bitrateRange: IntRange? = null,
    ) = EncoderCandidate(name, hardware, formats, sizeSupported, bitrateRange)

    @Test fun attemptsTryEveryShapeOnTheHardwareEncoderThenOtherEncoders() {
        val attempts = videoAttempts(
            listOf(
                encoder("c2.android.avc.encoder", hardware = false),
                encoder("c2.qti.avc.encoder", hardware = true),
                encoder("OMX.MTK.VIDEO.ENCODER.AVC", hardware = true),
            ),
            720, 1280,
        )
        // hardware first, every input shape, then the same encoder without the Baseline ask
        assertEquals(
            listOf(
                VideoInputKind.IMAGE_FLEXIBLE, VideoInputKind.IMAGE_PLANAR,
                VideoInputKind.IMAGE_SEMIPLANAR, VideoInputKind.SURFACE,
            ),
            attempts.take(4).map { it.kind },
        )
        assertTrue(attempts.take(4).all { it.encoderName == "OMX.MTK.VIDEO.ENCODER.AVC" && it.baselineProfile })
        assertEquals("OMX.MTK.VIDEO.ENCODER.AVC", attempts[4].encoderName)
        assertFalse(attempts[4].baselineProfile)
        // another hardware encoder and the software one still get their turn, and the list stays short
        assertTrue(attempts.any { it.encoderName == "c2.qti.avc.encoder" })
        assertTrue(attempts.any { it.encoderName == "c2.android.avc.encoder" })
        assertTrue(attempts.size <= 8)
        assertEquals(attempts.distinct(), attempts)
    }

    @Test fun attemptsRespectWhatAnEncoderClaimsAndItsBitrateRange() {
        val attempts = videoAttempts(
            listOf(
                encoder(
                    "c2.qti.avc.encoder", hardware = true,
                    formats = setOf(surface), bitrateRange = 100_000..2_000_000,
                ),
            ),
            720, 1280,
        )
        // the flexible image is tried even unlisted; planar and semi-planar are not invented for it
        assertEquals(
            listOf(VideoInputKind.IMAGE_FLEXIBLE, VideoInputKind.SURFACE),
            attempts.filter { it.baselineProfile }.map { it.kind },
        )
        assertTrue(attempts.all { it.bitrate == 2_000_000 })
    }

    @Test fun anEncoderThatRefusesTheSizeIsSkippedUnlessTheyAllDo() {
        val attempts = videoAttempts(
            listOf(
                encoder("aaa.hw", hardware = true, sizeSupported = false),
                encoder("bbb.hw", hardware = true),
            ),
            720, 1280,
        )
        assertTrue(attempts.none { it.encoderName == "aaa.hw" })
        val allRefuse = videoAttempts(
            listOf(encoder("aaa.hw", hardware = true, sizeSupported = false)), 720, 1280,
        )
        assertTrue(allRefuse.isNotEmpty() && allRefuse.all { it.encoderName == "aaa.hw" })
        // no encoder list at all still leaves the system's own pick to try
        val none = videoAttempts(emptyList(), 720, 1280)
        assertEquals(2, none.size)
        assertTrue(none.all { it.encoderName == null })
    }

    @Test fun retryStopsAtTheFirstAttemptThatWorks() = runBlocking {
        val attempts = videoAttempts(listOf(encoder("hw", hardware = true)), 720, 1280)
        val tried = mutableListOf<VideoInputKind>()
        val result = retryVideoAttempts(attempts) { attempt ->
            tried += attempt.kind
            if (attempt.kind != VideoInputKind.SURFACE) error("refused ${attempt.kind}")
            "made it"
        }
        assertEquals("made it", result)
        assertEquals(
            listOf(
                VideoInputKind.IMAGE_FLEXIBLE, VideoInputKind.IMAGE_PLANAR,
                VideoInputKind.IMAGE_SEMIPLANAR, VideoInputKind.SURFACE,
            ),
            tried,
        )
        Unit
    }

    @Test fun retryReportsEveryFailureAndNeverSwallowsACancel() = runBlocking {
        val attempts = videoAttempts(listOf(encoder("hw", hardware = true)), 720, 1280).take(3)
        try {
            retryVideoAttempts(attempts) { error("codec died") }
            fail("all attempts failing must throw")
        } catch (e: IllegalStateException) {
            assertTrue(e.message!!.contains("3 tries"))
            assertTrue(e.message!!.contains("codec died"))
            assertEquals(2, e.suppressed.size)
        }
        var tried = 0
        try {
            retryVideoAttempts(attempts) { tried++; throw CancellationException("cancelled") }
            fail("a cancel must throw")
        } catch (_: CancellationException) {
            assertEquals(1, tried)
        }
        Unit
    }

    @Test fun theSoundIsPlacedFrameExactAgainstTheVideosZero() {
        // the first picked line starts 60 s into the song; the video runs 15 s at 48 kHz
        val startUs = 60_000_000L
        val line = AudioTimeline(startUs, 15_000, 48_000)
        assertEquals(720_000L, line.totalFrames)
        // the seek landed on the sync point before the start (a WebM cluster, 3.2 s early): that much
        // of the first chunk is skipped, the rest kept, and nothing is padded — the frame at video
        // time 0 is the song at 60 s exactly
        var plan = line.plan(startUs - 3_200_000, 4L * 48_000)
        assertEquals(AudioTimeline.Plan(skipFrames = 153_600, padFrames = 0, takeFrames = 38_400), plan)
        assertEquals(38_400L, line.placedFrames)
        // the next chunk follows on: no skip, no pad
        plan = line.plan(startUs + 800_000, 48_000)
        assertEquals(AudioTimeline.Plan(0, 0, 48_000), plan)
        // a chunk stamped over what is already placed (a decoder repeating itself) is skipped into,
        // so the vocal cannot slide late chunk by chunk
        plan = line.plan(startUs + 1_300_000, 48_000)
        assertEquals(AudioTimeline.Plan(skipFrames = 24_000, padFrames = 0, takeFrames = 24_000), plan)
        // a genuine gap becomes silence where it belongs, not a shift of everything after it
        plan = line.plan(startUs + 4_300_000, 48_000)
        assertEquals(AudioTimeline.Plan(skipFrames = 0, padFrames = 96_000, takeFrames = 48_000), plan)
        assertEquals(254_400L, line.placedFrames)
        assertEquals(158_400L, line.contentFrames)
        // the song runs out: silence fills the rest, ending the track exactly at the video's length
        assertEquals(720_000L - 254_400L, line.tailPadFrames())
        assertEquals(720_000L, line.placedFrames)
    }

    @Test fun aFirstChunkPastTheStartPadsSilenceInsteadOfShiftingTheVocal() {
        // the old bug's shape: the first sound in hand starts 3.2 s after the first line. It is placed
        // at 3.2 s with silence before it — late sound in its right place — never stamped at zero,
        // which would put the vocal 3.2 s ahead of the words
        val line = AudioTimeline(60_000_000, 15_000, 44_100)
        val plan = line.plan(63_200_000, 44_100)
        assertEquals(141_120L, plan.padFrames)
        assertEquals(0L, plan.skipFrames)
        assertEquals(44_100L, plan.takeFrames)
        // and a chunk running past the video's end is trimmed to it, frame-exact
        val end = AudioTimeline(0, 2_000, 44_100)
        assertEquals(88_200L, end.plan(0, 200_000).takeFrames)
        assertEquals(0L, end.tailPadFrames())
    }

    @Test fun frameCountsRoundToTheNearestFrameEitherSideOfZero() {
        assertEquals(48_000L, framesAtUs(1_000_000, 48_000))
        assertEquals(-153_600L, framesAtUs(-3_200_000, 48_000))
        assertEquals(0L, framesAtUs(11, 44_100)) // 0.485 frames: nearest is none
        assertEquals(1L, framesAtUs(12, 44_100)) // 0.529 frames: nearest is one
        assertEquals(-1L, framesAtUs(-12, 44_100))
    }

    @Test fun theJoinShiftsPastTheAacPrimingOnceOnly() {
        // the usual encoder: stamps from 0, 2048 priming frames inside the samples — about 46 ms at
        // 44.1 kHz, 43 ms at 48 kHz, which is how late every word used to land
        assertEquals(46_439L, aacPrimingUs(AAC_PRIMING_FRAMES, 44_100))
        assertEquals(42_666L, aacPrimingUs(AAC_PRIMING_FRAMES, 48_000))
        assertEquals(46_439L, audioShiftUs(0, AAC_PRIMING_FRAMES, 44_100))
        // a gap before the sound is shifted past as well as the priming
        assertEquals(56_439L, audioShiftUs(10_000, AAC_PRIMING_FRAMES, 44_100))
        // an encoder that already stamps past its priming is not shifted a second time
        assertEquals(0L, audioShiftUs(-46_439, AAC_PRIMING_FRAMES, 44_100))
        assertEquals(0L, audioShiftUs(null, AAC_PRIMING_FRAMES, 44_100))
    }

    @Test fun pcmIsReshapedForTheEncoderInsteadOfRefused() {
        fun shorts(bytes: ByteArray): List<Int> {
            val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            return List(bytes.size / 2) { buffer.getShort(it * 2).toInt() }
        }
        // float samples become 16-bit
        val floats = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
            .putFloat(0.5f).putFloat(-1f).array()
        assertEquals(
            listOf(16383, -32767),
            shorts(pcmForEncoder(floats, 1, 44_100, floatPcm = true, outChannels = 1, outRate = 44_100)),
        )
        // surround keeps its first two channels
        val surround = ByteBuffer.allocate(6 * 2 * 2).order(ByteOrder.LITTLE_ENDIAN).apply {
            repeat(2) { for (channel in 1..6) putShort((channel * 1000).toShort()) }
        }.array()
        assertEquals(
            listOf(1000, 2000, 1000, 2000),
            shorts(pcmForEncoder(surround, 6, 48_000, floatPcm = false, outChannels = 2, outRate = 48_000)),
        )
        // hi-res is resampled down to what AAC encoders take, keeping the length in time
        val hires = ByteArray(96_000 * 2) // one second of mono 96 kHz
        val resampled = pcmForEncoder(hires, 1, 96_000, floatPcm = false, outChannels = 1, outRate = 48_000)
        assertEquals(48_000 * 2, resampled.size)
        // already-shaped sound is itself, trimmed to a whole frame
        val shaped = byteArrayOf(1, 2, 3, 4, 5)
        assertTrue(
            pcmForEncoder(shaped, 2, 44_100, floatPcm = false, outChannels = 2, outRate = 44_100)
                .contentEquals(byteArrayOf(1, 2, 3, 4))
        )
    }
}
