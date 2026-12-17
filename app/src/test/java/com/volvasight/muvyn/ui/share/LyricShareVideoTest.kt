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
