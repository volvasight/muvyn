package com.volvasight.muvyn.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoOffsetEmbeddedTest {
    @Test fun estimatorFindsTheShiftMostLinesAgreeOn() {
        val starts = listOf(10_000L, 14_000L, 18_500L, 23_000L, 27_500L, 32_000L)
        // the voice starts 800 ms after every line says, plus stray beat onsets
        val onsets = starts.map { it + 800 } + listOf(11_000L, 20_000L, 29_000L)
        val s = estimateLyricsShift(starts, onsets)!!
        assertEquals(-800, s.shiftMs)
        assertTrue(s.linesMatched >= 5)
        assertTrue(s.sure)
    }

    @Test fun estimatorRefusesWhenNothingAgrees() {
        assertNull(estimateLyricsShift(listOf(1_000L, 5_000L), listOf(2_000L, 9_000L, 20_000L)))
        assertNull(estimateLyricsShift(listOf(10_000L, 20_000L, 30_000L, 40_000L), listOf(11_000L, 23_000L, 37_000L, 55_000L)))
    }

    @Test fun embeddedLrcStaysTimedAndPlainStaysPlain() {
        val timed = embeddedLyrics("[00:10.00] first line\n[00:14.50] second line") as Lyrics.Timed
        assertEquals(Lyrics.EMBEDDED, timed.from)
        assertEquals(listOf(10_000L, 14_500L), timed.lines.map { it.atMs })
        val plain = embeddedLyrics("just words\nmore words") as Lyrics.Plain
        assertEquals(2, plain.lines.size)
        assertNull(embeddedLyrics("  \n "))
    }

    @Test fun embeddedTagsAreReadFromFileHeads() {
        // Vorbis LYRICS= with its little-endian length
        val value = "LYRICS=[00:01.00] halo"
        val vorbis = byteArrayOf(value.length.toByte(), 0, 0, 0) + value.toByteArray(Charsets.UTF_8)
        assertEquals("[00:01.00] halo", EmbeddedLyrics.extract(vorbis))
        // ID3 USLT, UTF-8, empty description
        val body = byteArrayOf(3) + "eng".toByteArray() + byteArrayOf(0) + "halo dunia".toByteArray(Charsets.UTF_8)
        val uslt = "USLT".toByteArray() + byteArrayOf(0, 0, 0, body.size.toByte(), 0, 0) + body
        assertEquals("halo dunia", EmbeddedLyrics.extract(uslt))
        assertNull(EmbeddedLyrics.extract("no lyrics here".toByteArray()))
    }
}
