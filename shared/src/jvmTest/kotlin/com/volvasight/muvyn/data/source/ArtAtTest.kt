package com.volvasight.muvyn.data.source

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ArtAtTest {
    @Test fun bigMusicCoversAskFor1080() {
        assertEquals("https://yt3.googleusercontent.com/a=w1080-h1080", artAt("https://yt3.googleusercontent.com/a=w544-h544", large = true))
        // the suffixes after the size stay
        assertEquals("https://yt3.googleusercontent.com/a=w1080-h1080-l90-rj", artAt("https://yt3.googleusercontent.com/a=w544-h544-l90-rj", large = true))
        assertEquals("https://yt3.googleusercontent.com/a=s1080-c", artAt("https://yt3.googleusercontent.com/a=s544-c", large = true))
        assertEquals("https://yt3.googleusercontent.com/a=w1080", artAt("https://yt3.googleusercontent.com/a=w544", large = true))
    }

    @Test fun rowCoversStaySmall() {
        assertEquals("https://yt3.googleusercontent.com/a=w160-h160", artAt("https://yt3.googleusercontent.com/a=w544-h544", large = false))
        assertEquals("https://yt3.googleusercontent.com/a=s160-c", artAt("https://yt3.googleusercontent.com/a=s544-c", large = false))
        assertEquals("https://i.ytimg.com/vi/abc123XYZ09/mqdefault.jpg", artAt("https://i.ytimg.com/vi/abc123XYZ09/hqdefault.jpg", large = false))
    }

    @Test fun bigVideoCoversTryMaxresThenHq720() {
        // then the smaller frames a small channel's upload may stop at, before the listing's 320 px one
        assertEquals(
            listOf(
                "https://i.ytimg.com/vi/abc123XYZ09/maxresdefault.jpg",
                "https://i.ytimg.com/vi/abc123XYZ09/hq720.jpg",
                "https://i.ytimg.com/vi/abc123XYZ09/sddefault.jpg",
                "https://i.ytimg.com/vi/abc123XYZ09/hqdefault.jpg",
            ),
            artCandidates("https://i.ytimg.com/vi/abc123XYZ09/hqdefault.jpg", large = true),
        )
        // artAt alone stays at hq720: callers that can't spot the placeholder must not get maxres
        assertEquals("https://i.ytimg.com/vi/abc123XYZ09/hq720.jpg", artAt("https://i.ytimg.com/vi/abc123XYZ09/hqdefault.jpg", large = true))
        // rows and other hosts have the one candidate
        assertEquals(listOf("https://i.ytimg.com/vi/abc123XYZ09/mqdefault.jpg"), artCandidates("https://i.ytimg.com/vi/abc123XYZ09/hqdefault.jpg", large = false))
        assertEquals(listOf("https://example.com/cover.jpg"), artCandidates("https://example.com/cover.jpg", large = true))
    }

    @Test fun onlyThe120x90MaxresAnswerIsThePlaceholder() {
        val maxres = "https://i.ytimg.com/vi/abc123XYZ09/maxresdefault.jpg"
        assertTrue(isPlaceholderArt(maxres, 120, 90))
        assertFalse(isPlaceholderArt(maxres, 1280, 720))
        assertFalse(isPlaceholderArt("https://i.ytimg.com/vi/abc123XYZ09/hq720.jpg", 120, 90))
    }
}
