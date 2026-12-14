package com.volvasight.muvyn.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class LyricsTranslateTest {
    @Test fun targetCodesAreNormalisedForGoogle() {
        assertEquals("id", LyricsTranslate.normalizeTarget("in"))
        assertEquals("id", LyricsTranslate.normalizeTarget("id-ID"))
        assertEquals("en", LyricsTranslate.normalizeTarget("en-US"))
        assertEquals("zh-TW", LyricsTranslate.normalizeTarget("zh-Hant"))
        assertEquals("zh-CN", LyricsTranslate.normalizeTarget("zh"))
        assertEquals("en", LyricsTranslate.normalizeTarget(""))
    }

    @Test fun gtxAnswerGivesTextAndDetectedLanguage() {
        val (text, detected) = LyricsTranslate.parseGtx(
            """[[["Halo dunia","Hello world",null,null,1],["\nbaris dua","\nline two",null,null,1]],null,"en"]""",
        )
        assertEquals("Halo dunia\nbaris dua", text)
        assertEquals("en", detected)
    }

    @Test fun sameLanguageIsDetected() {
        assertTrue(LyricsTranslate.sameLanguage("id", "id"))
        assertTrue(LyricsTranslate.sameLanguage("in", "id"))
        assertFalse(LyricsTranslate.sameLanguage("en", "id"))
        assertFalse(LyricsTranslate.sameLanguage(null, "id"))
    }

    @Test fun markersSplitLinesBackApart() {
        val out = LyricsTranslate.splitByMarkers("__MUVYN_LINE_0__\nsatu\n__MUVYN_LINE_1__\ndua", 2)
        assertEquals(listOf("satu", "dua"), out)
        assertNull(LyricsTranslate.splitByMarkers("tanpa penanda", 2))
    }
}
