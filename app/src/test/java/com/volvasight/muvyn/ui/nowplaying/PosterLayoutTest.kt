package com.volvasight.muvyn.ui.nowplaying

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import kotlin.math.absoluteValue
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.ui.test.click
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import com.volvasight.muvyn.data.NowPlayingArt
import com.volvasight.muvyn.data.testSong
import com.volvasight.muvyn.player.PlayerUiState
import com.volvasight.muvyn.ui.theme.MusicTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp")
class PosterLayoutTest {
    @get:Rule val compose = createComposeRule()
    private val playing = PlayerUiState(current = testSong, isPlaying = true, durationMs = 200_000, queue = listOf(testSong))

    @Test fun posterHeroIs52PercentButNeverStarvesTheBody() {
        // 52% of the screen when the body below leaves room for it
        assertEquals(891f * .52f, posterHeroDp(891f, POSTER_BODY_MIN_DP, 891f), .01f)
        // a short screen: the hero gives way so the button column and words keep their room
        assertEquals(380f, posterHeroDp(800f, POSTER_BODY_MIN_DP, 800f), .01f)
        assertEquals(0f, posterHeroDp(400f, POSTER_BODY_MIN_DP, 400f), .01f)
    }

    @Test fun theCurveSweepsDownFromTheLeftAndFlattensRight() {
        // Kyra's reversed curve: high on the left, falling, nearly flat at the right edge
        val w = 411f; val h = 463f
        assertTrue(posterEdgeY(0f, w, h) < posterEdgeY(w / 2, w, h))
        assertTrue(posterEdgeY(w / 2, w, h) < posterEdgeY(w, w, h))
        assertEquals(h - .282f * w, posterEdgeY(0f, w, h), .01f)
        assertTrue(h - posterEdgeY(w, w, h) < 4f)
        // the fall eases: the first quarter drops more than the last quarter
        val first = posterEdgeY(w / 4, w, h) - posterEdgeY(0f, w, h)
        val last = posterEdgeY(w, w, h) - posterEdgeY(3 * w / 4, w, h)
        assertTrue(first > last * 3)
    }

    @Test fun theCurvedSeekbarMapsTouchesToTheSong() {
        assertEquals(0f, posterSeekFraction(0f, 411f), .001f)
        assertEquals(1f, posterSeekFraction(411f, 411f), .001f)
        assertEquals(.5f, posterSeekFraction(411f / 2, 411f), .001f)
        assertEquals(411f / 2, posterSeekX(.5f, 411f), .01f)
        assertEquals(.25f, posterSeekFraction(posterSeekX(.25f, 411f), 411f), .001f)
    }

    @Test fun theSidewaysCurveIsOneSymmetricProportionedArc() {
        // Kyra: the old sweep-in at the foot was lopsided. One symmetric arc now, both
        // ends at 45.1% of the width, the crown bulging to 49.6% in the middle, the
        // seekbar riding 17 dp right of it and the words' panel starting at 54%
        val w = 891f; val h = 411f
        assertEquals(.451f * w, posterEdgeX(0f, w, h), .5f)
        assertEquals(.451f * w, posterEdgeX(h, w, h), .5f)
        assertEquals(.496f * w, posterEdgeX(h / 2, w, h), .5f)
        assertEquals(posterEdgeX(h / 4, w, h), posterEdgeX(3 * h / 4, w, h), .5f)
        assertTrue(posterEdgeX(h / 2, w, h) > posterEdgeX(0f, w, h))
        // the hero box (54% of the screen) contains the whole curve and its seekbar,
        // and neither reaches into the panel
        assertTrue(posterEdgeX(h / 2, w, h) + 17f < w * .54f)
    }

    @Test fun posterLightsExactlyLikeTheLyricsPage() {
        // Kyra: Poster lagged the panel. One engine now: at the same sung position (player
        // position + trim + her "0.5 s earlier" shift) the Poster's line and lit words are the
        // panel's — indexAt for the line, sweepFraction for timed words, lineLight for a line
        // without word times.
        val lines = listOf(
            com.volvasight.muvyn.data.LyricLine(
                1_000, "hold the light",
                listOf(
                    com.volvasight.muvyn.data.LyricWord(1_000, 1_400, "hold "),
                    com.volvasight.muvyn.data.LyricWord(1_400, 1_700, "the "),
                    com.volvasight.muvyn.data.LyricWord(1_700, 2_400, "light"),
                ),
            ),
            // a long line with no word times, as YouTube lyrics arrive: the panel lights it
            // whole 300 ms after it starts; spreading its words to the next line was the delay
            com.volvasight.muvyn.data.LyricLine(3_000, "to face my past and ask for forgiveness"),
            com.volvasight.muvyn.data.LyricLine(9_000, "cleaning up my dirty side"),
        )
        fun panel(at: Long): Pair<Int, List<Float>> {
            val i = lines.indexOfLast { it.atMs <= at }.coerceAtLeast(0)
            val line = lines[i]
            val lit = if (line.words.isNotEmpty()) line.words.map { sweepFraction(at, it) }
            else line.text.split(" ").map { lineLight(at, line) }
            return i to lit
        }
        // player position 700 + trim 0 + shift 500 = sung 1_200, mid-"hold"
        for (at in listOf(500L, 1_200L, 1_550L, 2_999L, 3_000L, 3_300L, 5_000L, 8_999L)) {
            val (i, lit) = panel(at)
            val poster = sungWords(lines, at)!!
            assertEquals("line at $at", i, poster.index)
            assertEquals("words at $at", lit, poster.words.map { it.second })
        }
        // the regression in one line: 300 ms into the untimed line every word is lit, as on the page
        assertTrue(sungWords(lines, 3_300)!!.words.all { it.second == 1f })
        assertEquals(listOf("♪" to 1f), sungWords(listOf(com.volvasight.muvyn.data.LyricLine(0, "")), 0)!!.words)
    }

    @Test fun railwayLightsWordByWordLikeImpact() {
        // Kyra: the styles read per-line while Impact boxed the sung word. Both now take the
        // active word from the same sungWords fractions, and timed words light per word even
        // when they don't spell the line (here the censored word), instead of the whole line.
        val lines = listOf(
            com.volvasight.muvyn.data.LyricLine(
                1_000, "can't ******* stand it",
                listOf(
                    com.volvasight.muvyn.data.LyricWord(1_000, 1_400, "can't "),
                    com.volvasight.muvyn.data.LyricWord(1_400, 1_900, "fucking "),
                    com.volvasight.muvyn.data.LyricWord(1_900, 2_300, "stand "),
                    com.volvasight.muvyn.data.LyricWord(2_300, 2_800, "it"),
                ),
            ),
            com.volvasight.muvyn.data.LyricLine(3_000, "someone tell me"),
        )
        // mid second word: first fully lit, second part-lit, the rest dark — not one line light
        val mid = sungWords(lines, 1_650)!!
        assertEquals(listOf(1f, .5f, 0f, 0f), mid.words.map { it.second })
        assertEquals(1, activeWordIndex(mid.words.map { it.second }))
        // between words the last sung word stays the active one; before the line, none
        assertEquals(0, activeWordIndex(sungWords(lines, 1_400)!!.words.map { it.second }))
        assertEquals(-1, activeWordIndex(sungWords(lines, 500)!!.words.map { it.second }))
        // a line without word times invents no active word in either style
        assertEquals(-1, activeWordIndex(sungWords(lines, 3_300)!!.words.map { it.second }))
        // Kyra's screenshot: every word white, no active pill. In the gap after a word-timed
        // line's last word every fraction is 1, exactly like a line-timed line lit as a
        // whole; only the data tells them apart, and the last sung word stays active.
        assertEquals(3, activeWordIndex(listOf(1f, 1f, 1f, 1f), wordTimed = true))
        assertEquals(-1, activeWordIndex(listOf(1f, 1f, 1f, 1f), wordTimed = false))
        assertEquals(-1, activeWordIndex(listOf(0f, 0f, 0f), wordTimed = true))
        // syllable spans (Apple/KuGou: "si" + "lence?" with no space between) join back into
        // the whole word before lighting, so the styles box "silence?", never "si lence?"
        val syllables = listOf(
            com.volvasight.muvyn.data.LyricLine(
                1_000, "hear the silence?",
                listOf(
                    com.volvasight.muvyn.data.LyricWord(1_000, 1_400, "hear "),
                    com.volvasight.muvyn.data.LyricWord(1_400, 1_700, "the "),
                    com.volvasight.muvyn.data.LyricWord(1_700, 2_100, "si"),
                    com.volvasight.muvyn.data.LyricWord(2_100, 2_800, "lence?"),
                ),
            ),
        )
        val joined = sungWords(syllables, 2_450)!!
        assertEquals(listOf("hear", "the", "silence?"), joined.words.map { it.first })
        assertEquals(2, activeWordIndex(joined.words.map { it.second }))
    }

    @Test fun impactBoxVisitsEveryWord() {
        // Kyra's v0.1.50 phone test: Impact's accent box only ever sat on the first word.
        // A line-timed line shares one light fraction across its words, so reading
        // activeWordIndex alone boxed word 0 while the line lit, then nothing. The box
        // now walks by line progress and visits every word in turn.
        val lines = listOf(
            com.volvasight.muvyn.data.LyricLine(1_000, "break the chain drag it"),
            com.volvasight.muvyn.data.LyricLine(6_000, "next line here"),
        )
        val visited = (0..20).map { step ->
            val pos = 1_000L + step * 250L
            val sung = sungWords(lines, pos)!!
            styledActiveIndex(sung.words.map { it.second }, wordTimed = false, lineProgress(lines, 0, pos))
        }
        assertEquals(listOf(0, 1, 2, 3, 4), visited.distinct())
        // real word times still name the sung word, box following it word by word
        val timed = listOf(
            com.volvasight.muvyn.data.LyricLine(
                1_000, "break the chain",
                listOf(
                    com.volvasight.muvyn.data.LyricWord(1_000, 1_400, "break "),
                    com.volvasight.muvyn.data.LyricWord(1_400, 1_800, "the "),
                    com.volvasight.muvyn.data.LyricWord(1_800, 2_400, "chain"),
                ),
            ),
        )
        assertEquals(0, styledActiveIndex(sungWords(timed, 1_200)!!.words.map { it.second }, true, 0f))
        assertEquals(1, styledActiveIndex(sungWords(timed, 1_600)!!.words.map { it.second }, true, 0f))
        assertEquals(2, styledActiveIndex(sungWords(timed, 2_100)!!.words.map { it.second }, true, 0f))
        // before a word-timed line starts, no box is invented
        assertEquals(-1, styledActiveIndex(sungWords(timed, 500)!!.words.map { it.second }, true, 0f))
    }

    @Test fun eightLyricsStylesKeepTheirNames() {
        // Kyra removed Railway and Subtitle after her v0.1.49 phone video; the picker lists
        // the eight that remain and a stored name from any of them reads back as itself.
        // A stored Railway/Subtitle name no longer resolves, so Settings falls back to Classic.
        assertEquals(
            listOf("Classic", "Impact", "Night Glass", "Pop", "Kinetic", "Drift", "Wave", "Glitch"),
            com.volvasight.muvyn.data.LyricsStyle.entries.map { it.label },
        )
        com.volvasight.muvyn.data.LyricsStyle.entries.forEach {
            assertEquals(it, com.volvasight.muvyn.data.LyricsStyle.valueOf(it.name))
        }
        // Kyra's alignment (2026-12-21), every surface: Classic and Night Glass from the
        // left, Impact/Pop/Kinetic/Drift/Wave/Glitch centred
        assertEquals(
            listOf(false, true, false, true, true, true, true, true),
            com.volvasight.muvyn.data.LyricsStyle.entries.map { it.centered },
        )
        assertEquals(
            com.volvasight.muvyn.data.LyricsStyle.Classic,
            runCatching { com.volvasight.muvyn.data.LyricsStyle.valueOf("Railway") }
                .getOrDefault(com.volvasight.muvyn.data.LyricsStyle.Classic),
        )
        assertEquals(
            com.volvasight.muvyn.data.LyricsStyle.Classic,
            runCatching { com.volvasight.muvyn.data.LyricsStyle.valueOf("Subtitle") }
                .getOrDefault(com.volvasight.muvyn.data.LyricsStyle.Classic),
        )
    }

    @Test fun lineTimedStylesMoveOnLineProgress() {
        // Kyra's v0.1.49 video: Pop/Kinetic/Drift/Wave/Glitch sat frozen on a line-timed
        // song because they only moved on word times. Line progress now drives them.
        val lines = listOf(
            com.volvasight.muvyn.data.LyricLine(1_000, "many perceptions have become toxic"),
            com.volvasight.muvyn.data.LyricLine(5_000, "next line here"),
        )
        assertEquals(0f, lineProgress(lines, 0, 1_000), .001f)
        assertEquals(.5f, lineProgress(lines, 0, 3_000), .001f)
        assertEquals(1f, lineProgress(lines, 0, 5_000), .001f)
        // the walking word crosses the whole line as progress runs
        assertEquals(0f, walkingWords(0f, 5), .001f)
        assertEquals(2.5f, walkingWords(.5f, 5), .001f)
        assertEquals(5f, walkingWords(1f, 5), .001f)
        // staggered entrances: later words start later, all land
        assertEquals(0f, entranceFraction(0, 0), .001f)
        assertTrue(entranceFraction(300, 0) > entranceFraction(300, 3))
        assertEquals(1f, entranceFraction(3_000, 4), .001f)
        assertTrue(bounce01(.7f) > 1f) // overshoots, so Pop/Kinetic visibly bounce
        assertEquals(1f, bounce01(1f), .001f)
        // Glitch bursts at a word turn-over and pulses again mid-line, never rests long
        assertTrue(glitchSplit(0f, 0) > .9f)
        assertEquals(0f, glitchSplit(.9f, 500), .001f)
        assertTrue(glitchSplit(.9f, 950) > 0f)
        // no style's driving value is constant across the line's span
        val samples = listOf(0f, .25f, .5f, .75f, 1f)
        assertTrue(samples.map { walkingWords(it, 5) }.toSet().size == samples.size)
        // entrance runs 380 ms after its 90 ms stagger, so sample inside that window:
        // 1 s steps would all read landed and prove nothing
        assertTrue(samples.map { entranceFraction((it * 800).toLong(), 2) }.toSet().size > 2)
    }

    @Test fun nightGlassPutsTheSungLineInTheMiddle() {
        // Kyra's sketch: the glass in the middle, lyrics above and below it blurred away
        val lines = (0..6).map { com.volvasight.muvyn.data.LyricLine(it * 1_000L, "line number $it") }
        compose.setContent {
            MusicTheme {
                androidx.compose.foundation.layout.Box(
                    androidx.compose.ui.Modifier.size(411.dp, 891.dp)
                ) {
                    StyledLyrics(
                        com.volvasight.muvyn.data.LyricsStyle.NightGlass,
                        com.volvasight.muvyn.data.Lyrics.Timed(lines),
                        sung = { 3_500L }, playing = false, speed = 1f,
                        translate = false, compact = false,
                        modifier = androidx.compose.ui.Modifier.fillMaxSize(),
                    )
                }
            }
        }
        val root = compose.onRoot().fetchSemanticsNode().boundsInRoot
        val sung = compose.onNodeWithText("line number 3").fetchSemanticsNode().boundsInRoot
        System.err.println("night glass sung=$sung root=$root")
        assertEquals(root.center.y, sung.center.y, root.height * .12f)
    }

    // the window itself turned sideways: under the class's portrait window the 891 dp box
    // below is coerced to 411x411, the landscape layout never engages, and the portrait
    // stack runs off the bottom of the square
    @Test @Config(qualifiers = "w891dp-h411dp") fun landscapePlayerAndPosterKeepEveryControlOnScreen() {
        // the phone turned sideways: artwork left, controls right, nothing off the bottom
        compose.setContent {
            MusicTheme {
                androidx.compose.foundation.layout.Box(
                    androidx.compose.ui.Modifier.size(891.dp, 411.dp)
                ) {
                    NowPlayingContent(
                        playing.copy(isPlaying = false), SaveUi.Unsaved, {}, {}, {}, {}, {}, {}, {}, {}, {},
                        art = NowPlayingArt.Cover,
                    )
                }
            }
        }
        val root = compose.onRoot().fetchSemanticsNode().boundsInRoot
        // every button in the right pane's bottom rows — download and ⋯ included,
        // none left over the artwork — and no grabber or "Playing from" header
        for (label in listOf("Play", "Lyrics", "Queue", "Save on this phone", "More options", "Audio output: Phone speaker", "Translate lyrics")) {
            val b = compose.onNodeWithContentDescription(label).fetchSemanticsNode().boundsInRoot
            System.err.println("landscape $label=$b root=$root")
            assertTrue("$label bottom ${b.bottom} past ${root.bottom}", b.bottom <= root.bottom + 1f)
            assertTrue("$label in the right pane", b.center.x > root.center.x)
            assertTrue("$label in the bottom rows", b.top > root.height * .55f)
        }
        compose.onNodeWithText("Now playing").assertDoesNotExist()
        compose.onNodeWithText("Playing from", substring = true).assertDoesNotExist()
        // the right panel starts at 54% of the width, the same place as the Poster's,
        // with a generous left margin — Cover and Vinyl used to sit too far left
        val title = compose.onNodeWithText("Title").fetchSemanticsNode().boundsInRoot
        System.err.println("landscape title=$title root=$root")
        assertTrue("title left ${title.left} before the 54% panel", title.left >= root.width * .54f)
        // the seekbar under the words, above the buttons
        val seek = compose.onNodeWithContentDescription("Song position").fetchSemanticsNode().boundsInRoot
        assertTrue(seek.bottom <= compose.onNodeWithContentDescription("Play").fetchSemanticsNode().boundsInRoot.top + 2f)
    }

    @Test @Config(qualifiers = "w891dp-h411dp") fun landscapeVinylKeepsEveryButtonInTheBottomRows() {
        compose.setContent {
            MusicTheme {
                androidx.compose.foundation.layout.Box(
                    androidx.compose.ui.Modifier.size(891.dp, 411.dp)
                ) {
                    NowPlayingContent(
                        playing.copy(isPlaying = false), SaveUi.Unsaved, {}, {}, {}, {}, {}, {}, {}, {}, {},
                        art = NowPlayingArt.Vinyl,
                    )
                }
            }
        }
        val root = compose.onRoot().fetchSemanticsNode().boundsInRoot
        for (label in listOf("Play", "Lyrics", "Queue", "Save on this phone", "More options")) {
            val b = compose.onNodeWithContentDescription(label).fetchSemanticsNode().boundsInRoot
            System.err.println("landscape vinyl $label=$b root=$root")
            assertTrue("$label bottom ${b.bottom} past ${root.bottom}", b.bottom <= root.bottom + 1f)
            assertTrue("$label in the right pane", b.center.x > root.center.x)
            assertTrue("$label in the bottom rows", b.top > root.height * .55f)
        }
        compose.onNodeWithText("Now playing").assertDoesNotExist()
    }

    // the window itself turned sideways: under the class's portrait window the 891 dp box
    // below is coerced to 411x411, the landscape layout never engages, and the portrait
    // stack runs off the bottom of the square
    @Test @Config(qualifiers = "w891dp-h411dp") fun landscapePosterKeepsHeroAndButtons() {
        compose.setContent {
            MusicTheme {
                androidx.compose.foundation.layout.Box(
                    androidx.compose.ui.Modifier.size(891.dp, 411.dp)
                ) {
                    NowPlayingContent(
                        playing.copy(isPlaying = false), SaveUi.Unsaved, {}, {}, {}, {}, {}, {}, {}, {}, {},
                        art = NowPlayingArt.Poster,
                    )
                }
            }
        }
        val root = compose.onRoot().fetchSemanticsNode().boundsInRoot
        compose.onNodeWithContentDescription("Title cover art").assertIsDisplayed()
        // the same bottom rows as the other layouts; download and ⋯ no longer sit in
        // the hero's corner, and the curved seekbar rides the hero's upright edge
        for (label in listOf("Play", "Lyrics", "Queue", "Save on this phone", "More options", "Audio output: Phone speaker")) {
            val b = compose.onNodeWithContentDescription(label).fetchSemanticsNode().boundsInRoot
            System.err.println("landscape poster $label=$b root=$root")
            assertTrue("$label bottom ${b.bottom} past ${root.bottom}", b.bottom <= root.bottom + 1f)
            assertTrue("$label in the right pane", b.center.x > root.center.x)
            assertTrue("$label in the bottom rows", b.top > root.height * .55f)
        }
        compose.onNodeWithText("Now playing").assertDoesNotExist()
        compose.onNodeWithContentDescription("Song position").assertIsDisplayed()
    }

    // Kyra sideways: tapping the right pane hides every button but the seekbar —
    // title, artist and words stay, the words taking the buttons' room — tapping
    // again brings them back, and tapping the words never opens the full lyrics
    // page sideways (that stays upright-only). The artwork still cycles layouts.
    @Test @Config(qualifiers = "w891dp-h411dp") fun landscapeTapHidesButtonsButSeekbarAndWordsNeverOpenFullLyrics() {
        val artState = androidx.compose.runtime.mutableStateOf(NowPlayingArt.Cover)
        val modes = mutableListOf<NowPlayingMode>()
        compose.setContent {
            MusicTheme {
                androidx.compose.foundation.layout.Box(
                    androidx.compose.ui.Modifier.size(891.dp, 411.dp)
                ) {
                    NowPlayingContent(
                        playing.copy(isPlaying = false), SaveUi.Unsaved, {}, {}, {}, {}, {}, {}, {}, {}, {},
                        onMode = { modes += it },
                        art = artState.value, onArt = { artState.value = it },
                    )
                }
            }
        }
        compose.onNodeWithContentDescription("Play").assertIsDisplayed()
        // a real touch on the words: one toggle only, not the pane's detector too
        compose.onNodeWithContentDescription("Hide buttons").performTouchInput { click(center) }
        compose.onNodeWithContentDescription("Play").assertDoesNotExist()
        compose.onNodeWithContentDescription("Lyrics").assertDoesNotExist()
        compose.onNodeWithContentDescription("More options").assertDoesNotExist()
        // what stays: the seekbar, the title and the artist
        compose.onNodeWithContentDescription("Song position").assertIsDisplayed()
        compose.onNodeWithText("Title").assertIsDisplayed()
        assertTrue("words sideways must not open full lyrics: $modes", modes.none { it == NowPlayingMode.Lyrics })
        compose.onNodeWithContentDescription("Show buttons").performTouchInput { click(center) }
        compose.onNodeWithContentDescription("Play").assertIsDisplayed()
        assertTrue("words sideways must not open full lyrics: $modes", modes.none { it == NowPlayingMode.Lyrics })
        // the artwork on the left still cycles the layout
        compose.onNodeWithContentDescription("Title cover art").performClick()
        assertEquals(NowPlayingArt.Vinyl, artState.value)
    }

    @Test fun noLayoutButtonAndTheArtworkItselfCyclesCoverVinylPoster() {
        // the bottom-left layout button is gone; the artwork carries the action instead, named
        // for accessibility, and activating it cycles Cover -> Vinyl -> Poster -> Cover
        val artState = androidx.compose.runtime.mutableStateOf(NowPlayingArt.Cover)
        compose.setContent {
            MusicTheme {
                NowPlayingContent(
                    playing.copy(isPlaying = false), SaveUi.Unsaved, {}, {}, {}, {}, {}, {}, {}, {}, {},
                    art = artState.value, onArt = { artState.value = it },
                )
            }
        }
        compose.onNodeWithContentDescription("Vinyl").assertDoesNotExist()
        compose.onNodeWithContentDescription("Poster").assertDoesNotExist()
        compose.onNodeWithContentDescription("Cover").assertDoesNotExist()
        compose.onNodeWithContentDescription("Title cover art").assertIsDisplayed().performClick()
        assertEquals(NowPlayingArt.Vinyl, artState.value)
        compose.onNodeWithContentDescription("Title cover art").performClick()
        assertEquals(NowPlayingArt.Poster, artState.value)
        compose.onNodeWithContentDescription("Title cover art").performClick()
        assertEquals(NowPlayingArt.Cover, artState.value)
    }

    @Test fun lyricsAndQueueSitUnderPreviousAndNextWithTheOutputCentred() {
        compose.setContent {
            MusicTheme {
                NowPlayingContent(
                    playing, SaveUi.Unsaved, {}, {}, {}, {}, {}, {}, {}, {}, {},
                )
            }
        }
        fun centerX(description: String) =
            compose.onNodeWithContentDescription(description).fetchSemanticsNode().boundsInRoot.center.x
        val lyrics = compose.onNodeWithContentDescription("Lyrics").fetchSemanticsNode().boundsInRoot
        val queue = compose.onNodeWithContentDescription("Queue").fetchSemanticsNode().boundsInRoot
        val output = compose.onNodeWithContentDescription("Audio output: Phone speaker").fetchSemanticsNode().boundsInRoot
        val root = compose.onRoot().fetchSemanticsNode().boundsInRoot
        System.err.println("tools lyrics=$lyrics queue=$queue output=$output root=$root")
        // centred under Previous and Next (the icon nodes sit centred in their 64 dp buttons),
        // below the transport row, the output still in the middle of the screen
        assertEquals(centerX("Previous song"), lyrics.center.x, 2f)
        assertEquals(centerX("Next song"), queue.center.x, 2f)
        assertEquals(root.center.x, output.center.x, 2f)
        assertTrue(lyrics.top > compose.onNodeWithContentDescription("Previous song").fetchSemanticsNode().boundsInRoot.bottom)
        assertTrue(queue.top > compose.onNodeWithContentDescription("Next song").fetchSemanticsNode().boundsInRoot.bottom)
    }

    @Test fun tappingTheArtCyclesTheLayoutButThePeekKeepsItsTap() {
        val artState = androidx.compose.runtime.mutableStateOf(NowPlayingArt.Cover)
        var mode = NowPlayingMode.Cover
        compose.setContent {
            MusicTheme {
                NowPlayingContent(
                    // paused: a playing vinyl spins on every frame and the test never idles,
                    // so the second tap would wait for an idle that cannot come
                    playing.copy(isPlaying = false), SaveUi.Unsaved, {}, {}, {}, {}, {}, {}, {}, {}, {},
                    mode = mode, onMode = { mode = it },
                    art = artState.value, onArt = { artState.value = it },
                )
            }
        }
        // a tap on the artwork, well above the title row: Cover -> Vinyl -> Poster
        compose.onRoot().performTouchInput { click(androidx.compose.ui.geometry.Offset(width / 2f, height * .25f)) }
        assertEquals(NowPlayingArt.Vinyl, artState.value)
        compose.onRoot().performTouchInput { click(androidx.compose.ui.geometry.Offset(width / 2f, height * .25f)) }
        assertEquals(NowPlayingArt.Poster, artState.value)
        // the poster's words keep their own tap: they open lyrics, they do not cycle the layout
        compose.onNodeWithContentDescription("Show all lyrics").performClick()
        assertEquals(NowPlayingMode.Lyrics, mode)
        assertEquals(NowPlayingArt.Poster, artState.value)
    }

    @Test fun tappingTheCurvedSeekbarSeeksInsteadOfCycling() {
        // the seekbar canvas spans the hero to draw its curve, but only the band around
        // the line is its own: a tap there seeks and keeps the poster, while a tap on
        // the artwork above it still cycles (covered by the cycle test)
        val artState = androidx.compose.runtime.mutableStateOf(NowPlayingArt.Poster)
        var sought = -1L
        compose.setContent {
            MusicTheme {
                NowPlayingContent(
                    playing.copy(isPlaying = false), SaveUi.Unsaved, {}, {}, {}, {},
                    onSeek = { sought = it }, onShuffle = {}, onRepeat = {}, onSave = {}, onMore = {},
                    art = artState.value, onArt = { artState.value = it },
                )
            }
        }
        // the curve at mid-width sits at about 51% of the screen height on this phone
        compose.onRoot().performTouchInput { click(androidx.compose.ui.geometry.Offset(width / 2f, height * .51f)) }
        assertEquals(NowPlayingArt.Poster, artState.value)
        assertTrue("sought=$sought", sought in 90_000..110_000)
    }

    @Test fun posterButtonsRunDownTheLeftAndTheWordsSitBesideThem() {
        // Kyra's rombak: transport down the left, title and big words right of the column,
        // download and the output small in the hero's corner, no peek row any more
        compose.setContent {
            MusicTheme {
                NowPlayingContent(
                    playing.copy(isPlaying = false), SaveUi.Unsaved, {}, {}, {}, {}, {}, {}, {}, {}, {},
                    lyrics = LyricsUi.Ready(
                        com.volvasight.muvyn.data.Lyrics.Timed(
                            listOf(com.volvasight.muvyn.data.LyricLine(0, "hold the light tonight")),
                        ),
                    ),
                    position = { 1_000L },
                    art = NowPlayingArt.Poster,
                )
            }
        }
        fun bounds(description: String) =
            compose.onNodeWithContentDescription(description).fetchSemanticsNode().boundsInRoot
        val root = compose.onRoot().fetchSemanticsNode().boundsInRoot
        System.err.println("poster play=${bounds("Play")} title=${compose.onNodeWithText("Title").fetchSemanticsNode().boundsInRoot} root=$root")
        // the column hugs the left edge, play above next above queue, all below the hero
        assertTrue(bounds("Play").center.x < root.width * .25f)
        assertTrue(bounds("Previous song").bottom <= bounds("Play").top + 2f)
        assertTrue(bounds("Play").bottom <= bounds("Next song").top + 2f)
        assertTrue(bounds("Next song").bottom <= bounds("Queue").top + 2f)
        assertTrue(bounds("Shuffle").top > root.height * .45f)
        // title right of the column; the words themselves are on the page, no peek row
        assertTrue(compose.onNodeWithText("Title").fetchSemanticsNode().boundsInRoot.left > bounds("Play").right)
        compose.onNodeWithText("hold the light tonight").assertIsDisplayed()
        compose.onNodeWithTag("lyrics peek").assertDoesNotExist()
        // corner: download, more and the output over the hero's top right
        assertTrue(bounds("Save on this phone").top < root.height * .2f)
        assertTrue(bounds("Save on this phone").center.x > root.width * .6f)
        assertTrue(bounds("Audio output: Phone speaker").center.x > bounds("More options").center.x)
        // the curved seekbar is there to drag
        compose.onNodeWithContentDescription("Song position").assertIsDisplayed()
    }

    @Test fun posterShowsNoLayoutButtonAndNoVideoPill() {
        compose.setContent {
            MusicTheme {
                NowPlayingContent(
                    playing, SaveUi.Unsaved, {}, {}, {}, {}, {}, {}, {}, {}, {},
                    art = NowPlayingArt.Poster,
                )
            }
        }
        // no layout button in the corner any more; the artwork itself is the way back to Cover
        compose.onNodeWithContentDescription("Cover").assertDoesNotExist()
        compose.onNodeWithContentDescription("Title cover art").assertIsDisplayed()
        compose.onNodeWithText("Video").assertDoesNotExist()
        compose.onNodeWithText("Thumbnail").assertDoesNotExist()
    }

    @Test fun posterShowsTheComingLinesUnderTheSungOne() {
        // Kyra's phone test: one line alone in a tall empty box. The lines after the sung
        // one now follow dimmer underneath, filling the area as in her reference
        compose.setContent {
            MusicTheme {
                NowPlayingContent(
                    playing.copy(isPlaying = false), SaveUi.Unsaved, {}, {}, {}, {}, {}, {}, {}, {}, {},
                    lyrics = LyricsUi.Ready(
                        com.volvasight.muvyn.data.Lyrics.Timed(
                            listOf(
                                com.volvasight.muvyn.data.LyricLine(0, "nameless hooded forms"),
                                com.volvasight.muvyn.data.LyricLine(5_000, "appear before my eyes"),
                                com.volvasight.muvyn.data.LyricLine(10_000, "the dark eternal night"),
                                com.volvasight.muvyn.data.LyricLine(15_000, "is falling over me"),
                            ),
                        ),
                    ),
                    position = { 1_000L },
                    art = NowPlayingArt.Poster,
                )
            }
        }
        compose.onNodeWithText("nameless hooded forms").assertIsDisplayed()
        compose.onNodeWithText("appear before my eyes").assertIsDisplayed()
        compose.onNodeWithText("the dark eternal night").assertIsDisplayed()
        compose.onNodeWithText("is falling over me").assertExists()
    }

    @Test fun translateToggleSitsInTheLyricsOfEveryLayout() {
        // Kyra: a translate button in the lyrics part of every mode, on by default,
        // switchable there instead of only in Settings — all writing the one setting
        val artState = androidx.compose.runtime.mutableStateOf(NowPlayingArt.Cover)
        val modeState = androidx.compose.runtime.mutableStateOf(NowPlayingMode.Cover)
        val translateState = androidx.compose.runtime.mutableStateOf(true)
        compose.setContent {
            MusicTheme {
                NowPlayingContent(
                    playing.copy(isPlaying = false), SaveUi.Unsaved, {}, {}, {}, {}, {}, {}, {}, {}, {},
                    lyrics = LyricsUi.Ready(
                        com.volvasight.muvyn.data.Lyrics.Timed(
                            listOf(com.volvasight.muvyn.data.LyricLine(0, "hold the light tonight")),
                        ),
                    ),
                    position = { 1_000L },
                    mode = modeState.value, onMode = { modeState.value = it },
                    art = artState.value, onArt = { artState.value = it },
                    lyricsTranslate = translateState.value,
                    onLyricsTranslate = { translateState.value = it },
                )
            }
        }
        // Cover: up in the title row, level with download and ⋯ to Kyra's arrow, and
        // clear above the peek line it used to sit in
        val translate = compose.onNodeWithContentDescription("Translate lyrics").assertIsDisplayed().getUnclippedBoundsInRoot()
        val save = compose.onNodeWithContentDescription("Save on this phone").getUnclippedBoundsInRoot()
        val more = compose.onNodeWithContentDescription("More options").getUnclippedBoundsInRoot()
        assertTrue("translate $translate save $save", ((translate.top + translate.bottom) - (save.top + save.bottom)).value.absoluteValue < 4f)
        assertTrue("translate $translate more $more", translate.right <= save.left && save.right <= more.left + 4.dp)
        assertTrue("translate $translate", translate.bottom <= compose.onNodeWithContentDescription("Show all lyrics. hold the light tonight").getUnclippedBoundsInRoot().top)
        compose.onNodeWithContentDescription("Translate lyrics").performClick()
        assertEquals(false, translateState.value)
        // Vinyl: the same title row
        artState.value = NowPlayingArt.Vinyl
        compose.onNodeWithContentDescription("Translate lyrics").assertIsDisplayed()
        // Poster: beside the style pill, level with it, not stacked under it
        artState.value = NowPlayingArt.Poster
        val posterTranslate = compose.onNodeWithContentDescription("Translate lyrics").assertIsDisplayed().getUnclippedBoundsInRoot()
        val style = compose.onNodeWithContentDescription("Lyrics style: Classic").getUnclippedBoundsInRoot()
        assertTrue("translate $posterTranslate style $style", posterTranslate.right <= style.left + 4.dp)
        assertTrue("translate $posterTranslate style $style", ((posterTranslate.top + posterTranslate.bottom) - (style.top + style.bottom)).value.absoluteValue < 4f)
        compose.onNodeWithContentDescription("Translate lyrics").performClick()
        assertEquals(true, translateState.value)
        // the lyrics page itself: in its header
        modeState.value = NowPlayingMode.Lyrics
        compose.onNodeWithContentDescription("Translate lyrics").assertIsDisplayed().performClick()
        assertEquals(false, translateState.value)
    }
}
