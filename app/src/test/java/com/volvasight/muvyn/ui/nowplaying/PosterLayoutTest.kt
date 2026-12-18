package com.volvasight.muvyn.ui.nowplaying

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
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

    @Test fun posterHeroIs61PercentButNeverPushesControlsOffOrOverTheTitle() {
        // 61% of the screen when the controls and the title row both leave room for it
        assertEquals(891f * .61f, posterHeroDp(891f, 300f, 600f), .01f)
        // a taller body leaves only what is left of the screen for the hero
        assertEquals(291f, posterHeroDp(891f, 300f + 300f, 600f), .01f)
        assertEquals(0f, posterHeroDp(500f, 600f, 600f), .01f)
        // a tall phone (412x960): 61% would be 585.6, running the hero's curved edge over the
        // title row at the shared block top (about 535) — the hero gives way at the title, its
        // curve ending clear above the words
        assertEquals(535f, posterHeroDp(960f, 390f + 16f, 535f), .01f)
        assertTrue(posterHeroDp(960f, 406f, 535f) - 26.4f < 535f - 20f)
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
        // the lyric preview keeps its own tap: it opens lyrics, it does not cycle the layout
        compose.onNodeWithTag("lyrics peek").performClick()
        assertEquals(NowPlayingMode.Lyrics, mode)
        assertEquals(NowPlayingArt.Poster, artState.value)
    }

    @Test fun coverAndPosterShareTheBlockTop() {
        // switching layouts must not move the block: the title row (its ⋯ as the marker) lands
        // at the same place in Poster as in Cover — the vinyl's place, lower than either used
        // to sit — and the poster's lyric preview shows under the title without overlapping
        // it, the tools row still on screen
        val artState = androidx.compose.runtime.mutableStateOf(NowPlayingArt.Cover)
        compose.setContent {
            MusicTheme {
                NowPlayingContent(
                    playing, SaveUi.Unsaved, {}, {}, {}, {}, {}, {}, {}, {}, {},
                    art = artState.value, onArt = { artState.value = it },
                )
            }
        }
        val coverMore = compose.onNodeWithContentDescription("More options").fetchSemanticsNode().boundsInRoot
        compose.runOnIdle { artState.value = NowPlayingArt.Poster }
        compose.waitForIdle()
        val posterMore = compose.onNodeWithContentDescription("More options").fetchSemanticsNode().boundsInRoot
        // the numbers ride in the message and on stderr: if this ever fails again, CI says by how much
        System.err.println("block place cover more=$coverMore poster more=$posterMore")
        assertEquals("more-options top cover=${coverMore.top} poster=${posterMore.top}", coverMore.top, posterMore.top, 2f)
        // no lyrics in this song, so the peek is the quiet "Lyrics" row — it carries no
        // "Show all lyrics" content description (that is the sung line's), only its test tag
        val peek = compose.onNodeWithTag("lyrics peek").assertIsDisplayed()
            .fetchSemanticsNode().boundsInRoot
        System.err.println("poster peek=$peek more=$posterMore")
        assertTrue("peek top=${peek.top} more bottom=${posterMore.bottom}", peek.top >= posterMore.bottom)
        compose.onNodeWithContentDescription("Queue").assertIsDisplayed()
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
}
