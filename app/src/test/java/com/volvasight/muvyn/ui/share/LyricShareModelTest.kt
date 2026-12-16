package com.volvasight.muvyn.ui.share

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricShareModelTest {
    @Test fun pictureIs1080OnTheLongSideAndVideo720Wide() {
        assertEquals(608 to 1080, LyricShareRatio.STORY.pictureW to LyricShareRatio.STORY.pictureH)
        assertEquals(1080 to 1080, LyricShareRatio.SQUARE.pictureW to LyricShareRatio.SQUARE.pictureH)
        assertEquals(864 to 1080, LyricShareRatio.PORTRAIT.pictureW to LyricShareRatio.PORTRAIT.pictureH)
        assertEquals(720 to 1280, LyricShareRatio.STORY.videoW to LyricShareRatio.STORY.videoH)
        assertEquals(720 to 720, LyricShareRatio.SQUARE.videoW to LyricShareRatio.SQUARE.videoH)
        assertEquals(720 to 900, LyricShareRatio.PORTRAIT.videoW to LyricShareRatio.PORTRAIT.videoH)
        // AVC wants even sides
        for (r in LyricShareRatio.entries) {
            assertTrue(r.pictureW % 2 == 0 && r.pictureH % 2 == 0 && r.videoW % 2 == 0 && r.videoH % 2 == 0)
        }
    }

    @Test fun tappingNextToTheBlockGrowsItToFourAtMost() {
        var picked = nextSelection(null, 5, 20)
        assertEquals(5..5, picked)
        picked = nextSelection(picked, 6, 20)
        picked = nextSelection(picked, 4, 20)
        picked = nextSelection(picked, 7, 20)
        assertEquals(4..7, picked)
        // a fifth line in a row is refused, whichever end is tapped
        assertEquals(4..7, nextSelection(picked, 8, 20))
        assertEquals(4..7, nextSelection(picked, 3, 20))
    }

    @Test fun tappingAnEndShrinksAndTappingElsewhereStartsAgain() {
        assertEquals(5..7, nextSelection(4..7, 4, 20))
        assertEquals(4..6, nextSelection(4..7, 7, 20))
        assertEquals(6..6, nextSelection(4..7, 6, 20))
        assertEquals(12..12, nextSelection(4..7, 12, 20))
        // one line stays picked: a share always has at least one
        assertEquals(3..3, nextSelection(3..3, 3, 20))
        // taps are kept inside the song
        assertEquals(0..0, nextSelection(null, -2, 20))
        assertEquals(19..19, nextSelection(null, 99, 20))
    }

    private fun timed(start: Long, end: Long) = ShareLine("line", start, end)

    @Test fun videoRunsFromTheFirstLineToABreathAfterTheLast() {
        val window = videoWindow(listOf(timed(10_000, 13_000), timed(13_000, 16_500)))
        assertTrue(window.timed)
        assertEquals(10_000L, window.startMs)
        assertEquals(16_900L, window.endMs)
        assertFalse(window.trimmed)
    }

    @Test fun videoNeverRunsLongerThanFifteenSeconds() {
        val window = videoWindow(listOf(timed(0, 9_000), timed(9_000, 18_000), timed(18_000, 27_000), timed(27_000, 36_000)))
        assertEquals(15_000L, window.durationMs)
        assertTrue(window.trimmed)
        // even one very long line is capped
        assertEquals(15_000L, videoWindow(listOf(timed(5_000, 60_000))).durationMs)
    }

    @Test fun aBlinkOfALineStillGetsTwoSeconds() {
        assertEquals(2_000L, videoWindow(listOf(timed(10_000, 10_300))).durationMs)
    }

    @Test fun untimedLinesShowOneAfterAnother() {
        val lines = List(4) { ShareLine("line $it", null, null) }
        val window = videoWindow(lines)
        assertFalse(window.timed)
        assertEquals(0L, window.startMs)
        assertEquals(4 * PLAIN_LINE_MS, window.durationMs)
        assertEquals(1, plainLinesShown(4, 0, window.durationMs))
        assertEquals(2, plainLinesShown(4, PLAIN_LINE_MS, window.durationMs))
        assertEquals(4, plainLinesShown(4, window.durationMs - 1, window.durationMs))
        assertEquals(4, plainLinesShown(4, window.durationMs * 2, window.durationMs))
    }

    @Test fun wordsSpreadEvenlyOverALineTimedOnlyAsAWhole() {
        val words = spreadWords("satu dua tiga empat", 1_000, 5_000)
        assertEquals(listOf("satu", "dua", "tiga", "empat"), words.map { it.text })
        assertEquals(1_000L, words.first().startMs)
        assertEquals(5_000L, words.last().endMs)
        assertTrue(words.zipWithNext().all { (a, b) -> a.endMs == b.startMs })
        assertTrue(spreadWords("   ", 0, 1_000).isEmpty())
    }

    @Test fun aWordLightsAsItIsSung() {
        val word = ShareWord("halo", 1_000, 2_000)
        assertEquals(0f, wordLight(word, 999), 0f)
        assertEquals(.5f, wordLight(word, 1_500), .001f)
        assertEquals(1f, wordLight(word, 2_000), 0f)
    }

    @Test fun frameCountCoversTheWholeVideo() {
        assertEquals(450, frameCount(15_000))
        assertEquals(30, frameCount(1_000))
        assertEquals(1, frameCount(1))
    }

    @Test fun theVinylSitsOnTopAndTheWordsUnderItNeverOverlap() {
        // every shape, picture and video, however many lines were picked
        for (ratio in LyricShareRatio.entries) {
            for ((w, h) in listOf(ratio.pictureW to ratio.pictureH, ratio.videoW to ratio.videoH)) {
                for (lines in 1..MAX_SHARE_LINES) {
                    val place = lyricShareLayout(w, h, lines)
                    val where = "$ratio ${w}x$h lines=$lines"
                    // watermark, words and footer inside the frame; the disc is cropped only by the top edge
                    for (r in listOf(place.watermark, place.lyricBand, place.footer, place.footerText, place.vinylLabel)) {
                        assertTrue(where, r.left >= 0 && r.top >= 0 && r.right <= w && r.bottom <= h)
                    }
                    assertTrue(where, place.vinyl.left >= 0 && place.vinyl.right <= w && place.vinyl.top < 0 && place.vinyl.bottom < h)
                    // the disc is the big element across the top, centred, its cover label 47% of it
                    assertEquals(where, w / 2f, place.vinyl.centerX, .01f)
                    assertEquals(where, .47f, place.vinylLabel.width / place.vinyl.width, .001f)
                    assertTrue(where, place.vinyl.width > w * .45f)
                    assertTrue(where, place.vinylLabel.width > w * .2f)
                    // nothing overlaps the words: not the watermark, the disc, its label or the footer
                    assertFalse(where, place.lyricBand.overlaps(place.watermark))
                    assertFalse(where, place.lyricBand.overlaps(place.vinyl))
                    assertFalse(where, place.lyricBand.overlaps(place.vinylLabel))
                    assertFalse(where, place.lyricBand.overlaps(place.footer))
                    assertFalse(where, place.lyricBand.overlaps(place.footerText))
                    // the order down the frame: watermark, disc, words, names along the bottom
                    assertTrue(where, place.watermark.bottom < place.lyricBand.top)
                    assertTrue(where, place.vinyl.bottom < place.lyricBand.top)
                    assertTrue(where, place.footer.top > place.lyricBand.bottom)
                    assertEquals(where, w / 2f, place.lyricBand.centerX, .01f)
                    assertTrue(where, place.lyricBand.width > w * .8f)
                    assertTrue(where, place.lyricBand.height > h * .22f)
                }
            }
        }
    }

    @Test fun fewerPickedLinesGetBiggerWords() {
        val sizes = (1..MAX_SHARE_LINES).map { lyricShareLayout(608, 1080, it).lyricTextEm }
        assertEquals(sizes.sortedDescending(), sizes)
        // even four lines start bigger than the old fixed size, and the names stay readable under them
        assertTrue(sizes.last() > 1.5f)
        val place = lyricShareLayout(608, 1080, 2)
        assertTrue(place.titleEm > place.artistEm)
        assertTrue(place.lyricTextEm > place.titleEm)
    }
}
