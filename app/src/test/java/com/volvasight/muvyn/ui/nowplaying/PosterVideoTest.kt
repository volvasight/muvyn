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
