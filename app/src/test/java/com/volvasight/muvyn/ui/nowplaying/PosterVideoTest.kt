package com.volvasight.muvyn.ui.nowplaying

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.volvasight.muvyn.data.NowPlayingArt
import com.volvasight.muvyn.data.testSong
import com.volvasight.muvyn.player.PlayerUiState
import com.volvasight.muvyn.ui.theme.MusicTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp")
class PosterVideoTest {
    @get:Rule val compose = createComposeRule()
    private val playing = PlayerUiState(current = testSong, isPlaying = true, durationMs = 200_000, queue = listOf(testSong))

    @Test fun videoSeeksOnlyPastTwoSecondsOfDrift() {
        assertFalse(videoNeedsSeek(10_000, 11_999))
        assertFalse(videoNeedsSeek(10_000, 12_000))
        assertTrue(videoNeedsSeek(10_000, 12_001))
        assertTrue(videoNeedsSeek(20_000, 10_000))
    }

    @Test fun posterHeroIs61PercentButNeverPushesControlsOff() {
        assertEquals(891f * .61f, posterHeroDp(891f, 300f), .01f)
        // a taller body leaves only what is left of the screen for the hero
        assertEquals(291f, posterHeroDp(891f, 300f + 300f), .01f)
        assertEquals(0f, posterHeroDp(500f, 600f), .01f)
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

    @Test fun layoutSwitchKeepsOneBottomLeftPlaceInEveryLayout() {
        // a tall phone (412x960): the title row is placed from a 500 dp cover height in every
        // layout, while the poster's hero runs to 554 — anchoring the switch to the artwork
        // box would move it per layout (and, at the hero's bottom, land it on the title row).
        // Anchored to the cover height it is the one bottom-left place for all three.
        val bounds = layoutSwitchBoundsDp(shownDp = 500f)
        assertEquals(48f, bounds.right - bounds.left, .01f)
        assertEquals(48f, bounds.bottom - bounds.top, .01f)
        assertEquals(16f, bounds.left, .01f)
        assertEquals(440f, bounds.top, .01f)
        assertEquals(488f, bounds.bottom, .01f)
        // 28 dp clear above the title row (top 516), whose ⋯ sits at its right end (left 340,
        // top 520) — no shared edge with either, let alone an overlap
        assertEquals(516f - 28f, bounds.bottom, .01f)
        assertTrue(bounds.right < 340f - 100f)
        assertTrue(bounds.bottom < 520f - 20f)
        // the Video pill keeps the hero's bottom-right (bottom 486, top about 458, left about
        // 330): level with the switch, but on the opposite side of the screen
        assertTrue(bounds.right < 330f - 100f)
        // the poster's big lyric preview starts under the title row (top about 582)
        assertTrue(bounds.bottom < 582f - 50f)
        // a shorter phone (411x891, poster): the cover height the title is placed from is 485,
        // the switch follows it and keeps the same 28 dp clear above the title (top 501)
        val shorter = layoutSwitchBoundsDp(shownDp = 485f)
        assertEquals(16f, shorter.left, .01f)
        assertEquals(501f - 28f, shorter.bottom, .01f)
    }

    @Test fun posterLayoutSwitchIsBottomLeftWellClearOfTheMoreOptionsButton() {
        compose.setContent {
            MusicTheme {
                NowPlayingContent(
                    playing, SaveUi.Unsaved, {}, {}, {}, {}, {}, {}, {}, {}, {},
                    art = NowPlayingArt.Poster, videoStream = { null },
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

    @Test fun posterShowsTheLayoutSwitchAndNoVideoPillWithoutVideo() {
        compose.setContent {
            MusicTheme {
                NowPlayingContent(
                    playing, SaveUi.Unsaved, {}, {}, {}, {}, {}, {}, {}, {}, {},
                    art = NowPlayingArt.Poster, videoStream = { null },
                )
            }
        }
        compose.onNodeWithContentDescription("Cover").assertIsDisplayed()
        compose.onNodeWithText("Video").assertDoesNotExist()
        compose.onNodeWithText("Thumbnail").assertDoesNotExist()
    }
}
