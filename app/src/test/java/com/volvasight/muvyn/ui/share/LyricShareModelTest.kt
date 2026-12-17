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

    @Test fun tappingNextToTheBlockGrowsItToTenAtMost() {
        var picked = nextSelection(null, 5, 30)
        assertEquals(5..5, picked)
        for (tap in listOf(6, 4, 7, 3, 8, 2, 9, 1, 10)) picked = nextSelection(picked, tap, 30)
        assertEquals(1..10, picked)
        // an eleventh line in a row is refused, whichever end is tapped
        assertEquals(1..10, nextSelection(picked, 11, 30))
        assertEquals(1..10, nextSelection(picked, 0, 30))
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

    @Test fun thePickedLinesDecideTheLengthUpToSixtySeconds() {
        // four long lines are no longer cut at fifteen seconds: their whole span is the video
        val window = videoWindow(listOf(timed(0, 9_000), timed(9_000, 18_000), timed(18_000, 27_000), timed(27_000, 36_000)))
        assertEquals(36_400L, window.durationMs)
        assertFalse(window.trimmed)
        // past a minute the video is held there, and says so instead of pretending the pick fits
        val long = videoWindow((0..9).map { timed(it * 10_000L, it * 10_000L + 10_000) })
        assertEquals(MAX_VIDEO_MS, long.durationMs)
        assertEquals(100_400L, long.wantedMs)
        assertTrue(long.trimmed)
        // even one very long line is capped
        assertEquals(MAX_VIDEO_MS, videoWindow(listOf(timed(5_000, 90_000))).durationMs)
    }

    @Test fun aVideoEndsWhereTheSongEnds() {
        val window = videoWindow(listOf(timed(50_000, 54_000), timed(54_000, 58_000)), songDurationMs = 55_000)
        assertEquals(5_000L, window.durationMs)
        assertTrue(window.cutBySongEnd)
        assertFalse(window.trimmed)
        // a song length that makes no sense against the pick is ignored, not obeyed into a blink
        val odd = videoWindow(listOf(timed(10_000, 13_000)), songDurationMs = 5_000)
        assertEquals(3_400L, odd.durationMs)
        assertFalse(odd.cutBySongEnd)
    }

    @Test fun aPresetPicksLinesToAboutThatMuchSong() {
        // lines of four seconds each, back to back
        val lines = (0 until 20).map { timed(it * 4_000L, it * 4_000L + 4_000) }
        // 15 s from the third line: four lines span 16.4 s with the breath, three only 12.4 — the
        // preset picks the four and the span, not the preset, is the video's length
        assertEquals(2..5, selectionForPreset(lines, 2..2, 15_000))
        assertEquals(16_400L, videoWindow(lines.subList(2, 6)).durationMs)
        assertEquals(2..6, selectionForPreset(lines, 2..2, 20_000))
        assertEquals(2..9, selectionForPreset(lines, 2..2, 30_000))
        // a block longer than the preset is re-picked from its first line, not merely trimmed at the cap
        assertEquals(0..3, selectionForPreset(lines, 0..9, 15_000))
        // near the song's end the pick grows backwards when forwards runs out
        assertEquals(16..19, selectionForPreset(lines, 18..18, 15_000))
        // ten lines at most, however short they are
        val short = (0 until 30).map { timed(it * 1_000L, it * 1_000L + 1_000) }
        assertEquals(0..9, selectionForPreset(short, 0..0, 30_000))
        // untimed lines count their plain showing time each
        val plain = List(20) { ShareLine("line $it", null, null) }
        assertEquals(0..5, selectionForPreset(plain, 0..0, 15_000))
    }

    @Test fun theLengthIsSaidPlainly() {
        assertEquals("15 s", videoLengthLabel(15_000))
        assertEquals("60 s", videoLengthLabel(60_000))
        assertEquals("23.4 s", videoLengthLabel(23_400))
        assertEquals("23.5 s", videoLengthLabel(23_460))
        assertEquals("2 s", videoLengthLabel(2_000))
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

    @Test fun thePlayerSitsOnTopAndTheWordsUnderItNeverOverlap() {
        // every layout the listener can pick, every shape, picture and video, however many lines
        for (art in SharePlayerArt.entries) {
            for (ratio in LyricShareRatio.entries) {
                for ((w, h) in listOf(ratio.pictureW to ratio.pictureH, ratio.videoW to ratio.videoH)) {
                    for (lines in 1..MAX_SHARE_LINES) {
                        val place = lyricShareLayout(w, h, lines, art)
                        val where = "$art $ratio ${w}x$h lines=$lines"
                        assertEquals(where, art, place.art)
                        // watermark, words and footer inside the frame
                        for (r in listOf(place.watermark, place.lyricBand, place.footer, place.footerText)) {
                            assertTrue(where, r.left >= 0 && r.top >= 0 && r.right <= w && r.bottom <= h)
                        }
                        // the player across the top, inside the frame, the words clear under it
                        assertTrue(where, place.hero.left >= 0 && place.hero.top >= 0 && place.hero.right <= w && place.hero.bottom < h)
                        assertFalse(where, place.lyricBand.overlaps(place.watermark))
                        assertFalse(where, place.lyricBand.overlaps(place.hero))
                        assertFalse(where, place.lyricBand.overlaps(place.footer))
                        assertFalse(where, place.lyricBand.overlaps(place.footerText))
                        assertTrue(where, place.hero.bottom < place.lyricBand.top)
                        assertTrue(where, place.footer.top > place.lyricBand.bottom)
                        assertEquals(where, w / 2f, place.lyricBand.centerX, .01f)
                        assertTrue(where, place.lyricBand.width > w * .8f)
                        // at least 22% of the frame: the square cover lands exactly on it
                        assertTrue(where, place.lyricBand.height >= h * .22f - .01f)
                        when (art) {
                            SharePlayerArt.Vinyl -> {
                                // the disc is the big element, its cover label 54% of it as in the
                                // player, fully in view, and the tonearm's needle rides the groove
                                // between label and rim at both ends of the song
                                assertEquals(where, .54f, place.label.width / place.hero.width, .001f)
                                // in a square frame the disc is height-bound (it must end by 52%
                                // so the words keep their band), landing at 44% of the width
                                assertTrue(where, place.hero.width > w * .43f)
                                assertTrue(where, place.label.left >= 0 && place.label.top >= 0 &&
                                    place.label.right <= w && place.label.bottom <= h)
                                assertTrue(where, place.armLength > 0f)
                                // the much shorter arm, as in the player: under a third of the
                                // disc's width, where the old one was well over half
                                assertTrue(where, place.armLength < place.hero.width * .3f)
                                // mirrored right like the player: disc centre right of the
                                // frame's middle, tonearm pivot left of the disc
                                assertTrue(where, place.hero.centerX > w / 2f)
                                assertTrue(where, place.armPivotX < place.hero.centerX)
                                for (progress in listOf(0f, .5f, 1f)) {
                                    val a = Math.toRadians((90f - shareArmSwingDeg(progress)).toDouble())
                                    val nx = place.armPivotX + kotlin.math.cos(a) * place.armLength
                                    val ny = place.armPivotY + kotlin.math.sin(a) * place.armLength
                                    val groove = kotlin.math.hypot(nx - place.hero.centerX, ny - place.hero.centerY)
                                    // on the upper grooves, about 10 to 11 o'clock: above and
                                    // left of the centre, between label and rim, walking in
                                    assertTrue(where, nx < place.hero.centerX && ny < place.hero.centerY)
                                    assertTrue(where, groove > place.label.width / 2 * 1.4f)
                                    assertTrue(where, groove in place.hero.width / 2 * .84f..place.hero.width / 2 * .91f)
                                }
                            }
                            SharePlayerArt.Poster -> {
                                // the hero full width from the very top, a little over half the frame
                                assertEquals(where, 0f, place.hero.left, .01f)
                                assertEquals(where, 0f, place.hero.top, .01f)
                                assertEquals(where, w.toFloat(), place.hero.width, .01f)
                                assertEquals(where, .52f * h, place.hero.height, .01f)
                                assertEquals(where, 0f, place.armLength, .01f)
                            }
                            SharePlayerArt.Cover -> {
                                // the plain cover square and centred under the watermark
                                assertEquals(where, place.hero.width, place.hero.height, .01f)
                                assertEquals(where, w / 2f, place.hero.centerX, .01f)
                                assertTrue(where, place.hero.top > place.watermark.bottom)
                                assertEquals(where, 0f, place.armLength, .01f)
                            }
                        }
                    }
                }
            }
        }
    }

    @Test fun theVideoPlayerMovesLikeTheRealOne() {
        // the label turns at the player's 15 degrees a second, wrapping round
        assertEquals(0f, shareLabelAngleDeg(0), .001f)
        assertEquals(15f, shareLabelAngleDeg(1_000), .001f)
        assertEquals(180f, shareLabelAngleDeg(12_000), .001f)
        assertEquals(0f, shareLabelAngleDeg(24_000), .001f)
        assertEquals(0f, shareLabelAngleDeg(-5_000), .001f)
        // the poster/cover hero pushes in slowly and holds at the end
        assertEquals(1f, shareHeroZoom(0, 10_000), .001f)
        assertEquals(1.035f, shareHeroZoom(5_000, 10_000), .001f)
        assertEquals(1.07f, shareHeroZoom(10_000, 10_000), .001f)
        assertEquals(1.07f, shareHeroZoom(99_000, 10_000), .001f)
        // the needle settles at 75 degrees across the top of the disc and eases 15 back
        // across the song as it walks the upper grooves in, clamped at both ends
        assertEquals(75f, shareArmSwingDeg(0f), .001f)
        assertEquals(67.5f, shareArmSwingDeg(.5f), .001f)
        assertEquals(60f, shareArmSwingDeg(1f), .001f)
        assertEquals(60f, shareArmSwingDeg(3f), .001f)
        assertEquals(75f, shareArmSwingDeg(-1f), .001f)
    }

    @Test fun fewerPickedLinesGetBiggerWords() {
        val sizes = (1..MAX_SHARE_LINES).map { lyricShareLayout(608, 1080, it, SharePlayerArt.Vinyl).lyricTextEm }
        assertEquals(sizes.sortedDescending(), sizes)
        // even four lines start bigger than the old fixed size, and the names stay readable under them;
        // ten lines start small enough that the draw's shrink-to-fit has little left to do
        assertTrue(sizes[3] > 1.5f)
        assertTrue(sizes.last() in .8f..1f)
        val place = lyricShareLayout(608, 1080, 2, SharePlayerArt.Vinyl)
        assertTrue(place.titleEm > place.artistEm)
        assertTrue(place.lyricTextEm > place.titleEm)
    }
}
