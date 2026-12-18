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

    @Test fun layoutSwitchCyclesCoverVinylPoster() {
        var art = NowPlayingArt.Cover
        compose.setContent {
            MusicTheme {
                NowPlayingContent(
                    playing, SaveUi.Unsaved, {}, {}, {}, {}, {}, {}, {}, {}, {},
                    art = art, onArt = { art = it },
                )
            }
        }
        compose.onNodeWithContentDescription("Vinyl").assertIsDisplayed().performClick()
        assertEquals(NowPlayingArt.Vinyl, art)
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

    @Test fun layoutSwitchKeepsOneBottomLeftPlaceInEveryLayout() {
        // the title row sits at the one shared top in every layout — about 534 on a 411x891
        // phone, 20 dp clear of the disc's bottom edge — while the artwork boxes differ (the
        // poster's hero runs taller than the cover). Anchoring the switch to the title row
        // keeps it in the one bottom-left place for Cover, Vinyl and Poster alike.
        val bounds = layoutSwitchBoundsDp(titleTopDp = 534f)
        assertEquals(48f, bounds.right - bounds.left, .01f)
        assertEquals(48f, bounds.bottom - bounds.top, .01f)
        assertEquals(16f, bounds.left, .01f)
        assertEquals(458f, bounds.top, .01f)
        assertEquals(506f, bounds.bottom, .01f)
        // 28 dp clear above the title row, whose ⋯ sits at its right end (left about 340,
        // top about 538) — no shared edge with either, let alone an overlap
        assertEquals(534f - 28f, bounds.bottom, .01f)
        assertTrue(bounds.right < 340f - 100f)
        assertTrue(bounds.bottom < 538f - 20f)
        // the poster's big lyric preview starts under the title row, well below the switch
        assertTrue(bounds.bottom < 534f + 56f - 50f)
        // the same title top gives the same bounds whatever layout asks — the artwork's height
        // never enters into it
        assertEquals(bounds, layoutSwitchBoundsDp(titleTopDp = 534f))
    }

    @Test fun coverAndPosterShareTheBlockTopAndTheSwitchPlace() {
        // switching layouts must not move the block: the title row (its ⋯ as the marker) and
        // the layout switch land at the same place in Poster as in Cover — the vinyl's place,
        // lower than either used to sit — and the poster's lyric preview shows under the title
        // without overlapping it, the tools row still on screen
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
        val coverSwitch = compose.onNodeWithContentDescription("Vinyl").fetchSemanticsNode().boundsInRoot
        compose.runOnIdle { artState.value = NowPlayingArt.Poster }
        compose.waitForIdle()
        val posterMore = compose.onNodeWithContentDescription("More options").fetchSemanticsNode().boundsInRoot
        val posterSwitch = compose.onNodeWithContentDescription("Cover").fetchSemanticsNode().boundsInRoot
        // the numbers ride in the message and on stderr: if this ever fails again, CI says by how much
        System.err.println("block place cover more=$coverMore switch=$coverSwitch poster more=$posterMore switch=$posterSwitch")
        assertEquals("more-options top cover=${coverMore.top} poster=${posterMore.top}", coverMore.top, posterMore.top, 2f)
        assertEquals("switch left cover=${coverSwitch.left} poster=${posterSwitch.left}", coverSwitch.left, posterSwitch.left, 2f)
        assertEquals("switch top cover=${coverSwitch.top} poster=${posterSwitch.top}", coverSwitch.top, posterSwitch.top, 2f)
        assertTrue("switch bottom=${posterSwitch.bottom} more top=${posterMore.top}", posterSwitch.bottom < posterMore.top - 20f)
        // no lyrics in this song, so the peek is the quiet "Lyrics" row — it carries no
        // "Show all lyrics" content description (that is the sung line's), only its test tag
        val peek = compose.onNodeWithTag("lyrics peek").assertIsDisplayed()
            .fetchSemanticsNode().boundsInRoot
        System.err.println("poster peek=$peek more=$posterMore")
        assertTrue("peek top=${peek.top} more bottom=${posterMore.bottom}", peek.top >= posterMore.bottom)
        compose.onNodeWithContentDescription("Queue").assertIsDisplayed()
    }

    @Test fun posterLayoutSwitchIsBottomLeftWellClearOfTheMoreOptionsButton() {
        compose.setContent {
            MusicTheme {
                NowPlayingContent(
                    playing, SaveUi.Unsaved, {}, {}, {}, {}, {}, {}, {}, {}, {},
                    art = NowPlayingArt.Poster,
                )
            }
        }
        val switch = compose.onNodeWithContentDescription("Cover").fetchSemanticsNode().boundsInRoot
        val more = compose.onNodeWithContentDescription("More options").fetchSemanticsNode().boundsInRoot
        // the same 48 dp touch area, on the left, above and far from the ⋯ on the right
        assertTrue(switch.right < more.left - 100f)
        assertTrue(switch.bottom < more.top - 20f)
        assertTrue(switch.width >= 48f && switch.height >= 48f)
    }

    @Test fun posterShowsTheLayoutSwitchAndNoVideoPill() {
        compose.setContent {
            MusicTheme {
                NowPlayingContent(
                    playing, SaveUi.Unsaved, {}, {}, {}, {}, {}, {}, {}, {}, {},
                    art = NowPlayingArt.Poster,
                )
            }
        }
        compose.onNodeWithContentDescription("Cover").assertIsDisplayed()
        compose.onNodeWithText("Video").assertDoesNotExist()
        compose.onNodeWithText("Thumbnail").assertDoesNotExist()
    }
}
