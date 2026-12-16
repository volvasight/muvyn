package com.volvasight.muvyn.data.source

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VideoCandidateTest {
    @Test fun picksTallestAtMost480() {
        val picked = pickVideoCandidate(
            listOf(
                VideoCandidate("720", 720, videoOnly = true),
                VideoCandidate("360", 360),
                VideoCandidate("480", 480, videoOnly = true),
                VideoCandidate("144", 144, videoOnly = true),
            ),
        )
        assertEquals("480", picked?.url)
    }

    @Test fun videoOnlyWinsAtSameHeight() {
        val picked = pickVideoCandidate(
            listOf(VideoCandidate("muxed", 360, bitrateKbps = 900), VideoCandidate("only", 360, bitrateKbps = 400, videoOnly = true)),
        )
        assertEquals("only", picked?.url)
    }

    @Test fun nothingLightEnoughIsNoVideo() {
        assertNull(pickVideoCandidate(listOf(VideoCandidate("1080", 1080, videoOnly = true))))
        assertNull(pickVideoCandidate(listOf(VideoCandidate("", 360), VideoCandidate("x", 0))))
        assertNull(pickVideoCandidate(emptyList()))
    }
}
