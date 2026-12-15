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

    @Test fun unsupportedLocalesFallBackToEnglish() {
        // blank, undetermined, private-use, malformed and unknown codes are not sent to Google as-is
        for (code in listOf("", "  ", "und", "und-US", "qaa", "qtz", "x", "123", "!!", "zzz", "tlh")) {
            assertEquals(code, "en", LyricsTranslate.normalizeTarget(code))
        }
        // real languages keep working, including ones Google spells differently
        assertEquals("id", LyricsTranslate.normalizeTarget("id-ID"))
        assertEquals("ms", LyricsTranslate.normalizeTarget("ms-MY"))
        assertEquals("tl", LyricsTranslate.normalizeTarget("fil-PH"))
        assertEquals("no", LyricsTranslate.normalizeTarget("nb-NO"))
        assertEquals("zh-TW", LyricsTranslate.normalizeTarget("zh-Hant-TW"))
        assertEquals("zh-CN", LyricsTranslate.normalizeTarget("zh-Hans-CN"))
        assertEquals("pt-PT", LyricsTranslate.normalizeTarget("pt-PT"))
        assertEquals("pt", LyricsTranslate.normalizeTarget("pt-BR"))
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

    @Test fun aSameLanguageBatchIsNotResentWithTheNext() {
        // 100 long lines need several batches; each is already in the phone's language (null)
        val sizes = mutableListOf<Int>()
        val out = LyricsTranslate.translateAll(List(100) { "x".repeat(100) }, "id") { batch, _ -> sizes += batch.size; null }
        assertEquals(100, sizes.sum()) // every line asked once, none carried into the next batch
        assertEquals(List(100) { "" }, out)
    }

    @Test fun translatedBatchesLandOnTheirOwnLines() {
        val out = LyricsTranslate.translateAll(listOf("hello", "", "world"), "id") { batch, _ -> batch.map { "T:$it" } }
        assertEquals(listOf("T:hello", "", "T:world"), out)
    }

    @Test fun markersSplitLinesBackApart() {
        val out = LyricsTranslate.splitByMarkers("__MUVYN_LINE_0__\nsatu\n__MUVYN_LINE_1__\ndua", 2)
        assertEquals(listOf("satu", "dua"), out)
        assertNull(LyricsTranslate.splitByMarkers("tanpa penanda", 2))
    }
}
