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

    @Test fun posterLayoutSwitchSitsTopRightClearOfDotsAndVideoPill() {
        // a tall phone (412x960) where the poster hero (554) runs past the cover height the title
        // row is placed from (500): the old bottom-right corner landed on the title row's ⋯
        // (top 520, right 388), right under the Video pill (bottom 486, top about 458)
        val bounds = layoutSwitchBoundsDp(poster = true, headerPills = false, widthDp = 412f, heroDp = 554f, statusBarDp = 24f)
        assertEquals(48f, bounds.right - bounds.left, .01f)
        assertEquals(48f, bounds.bottom - bounds.top, .01f)
        assertEquals(396f, bounds.right, .01f)
        // under the 48 dp header below the status bar, with 8 dp of air
        assertEquals(24f + 48f + 8f, bounds.top, .01f)
        // far above the Video pill's top and the ⋯: no shared edge, let alone an overlap
        assertTrue(bounds.bottom < 458f - 100f)
        assertTrue(bounds.bottom < 520f - 100f)
        // with the speed/sleep pills showing, it drops below that row (48 + 6 + 32) instead
        val withPills = layoutSwitchBoundsDp(poster = true, headerPills = true, widthDp = 412f, heroDp = 554f, statusBarDp = 24f)
        assertEquals(24f + 48f + 6f + 32f + 8f, withPills.top, .01f)
        assertTrue(withPills.bottom < 458f - 100f)
    }

    @Test fun coverAndVinylLayoutSwitchKeepsItsCornerClearOfTheDots() {
        // Cover and Vinyl: the artwork box ends at or above the cover height the title row is
        // placed from, so the switch's bottom (hero - 12) stays at least 32 dp above the ⋯,
        // whose top is the title row's top + 4 (the 56 dp row centres the 48 dp button)
        for (hero in listOf(461f, 500f)) {
            val bounds = layoutSwitchBoundsDp(poster = false, headerPills = false, widthDp = 412f, heroDp = hero, statusBarDp = 24f)
            assertEquals(48f, bounds.bottom - bounds.top, .01f)
            assertEquals(hero - 12f, bounds.bottom, .01f)
            assertTrue(bounds.bottom <= hero + 20f - 32f)
        }
    }

    @Test fun posterLayoutSwitchIsWellAboveTheMoreOptionsButton() {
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
        // the switch is the same 48 dp touch area, up under the header, nowhere near the ⋯
        assertTrue(switch.bottom < more.top - 100f)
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
