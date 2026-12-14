package com.volvasight.muvyn.ui.components

import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import com.volvasight.muvyn.data.DownloadState
import com.volvasight.muvyn.data.source.Song
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SongRowSelectTest {
    @get:Rule val compose = createComposeRule()

    private val song = Song("a", "Night Ferry", "Mara Vell", 200, null)

    @Test fun selectModeSwapsTheDotsForATickBoxThatFollowsSelected() {
        compose.setContent { SongRow(song, saved = false, onClick = {}, onMore = {}, selected = true) }
        compose.onNodeWithContentDescription("More options").assertDoesNotExist()
        compose.onNode(isToggleable()).assertIsOn()
    }

    @Test fun anUnpickedRowHasAnOffTickBox() {
        compose.setContent { SongRow(song, saved = false, onClick = {}, onMore = {}, selected = false) }
        compose.onNode(isToggleable()).assertIsOff()
    }

    @Test fun normalRowKeepsItsDots() {
        compose.setContent { SongRow(song, saved = false, onClick = {}, onMore = {}) }
        compose.onNodeWithContentDescription("More options").assertExists()
    }

    @Test fun savingShowsPercent() {
        compose.setContent { SongRow(song, saved = false, onClick = {}, onMore = {}, saving = DownloadState.Downloading(0.6f)) }
        compose.onNodeWithText("Saving · 60%").assertExists()
    }

    @Test fun waitingShowsWaiting() {
        compose.setContent { SongRow(song, saved = false, onClick = {}, onMore = {}, saving = DownloadState.Waiting) }
        compose.onNodeWithText("Waiting").assertExists()
    }

    @Test fun tappingThePlayingRowInSelectModeCallsOnClickNotOpen() {
        var clicks = 0; var opens = 0
        compose.setContent {
            androidx.compose.runtime.CompositionLocalProvider(LocalNowPlaying provides NowPlayingMark("a", true) { opens++ }) {
                SongRow(song, saved = false, onClick = { clicks++ }, onMore = null, selected = false)
            }
        }
        compose.onNodeWithText("Night Ferry").performClick()
        org.junit.Assert.assertEquals(1, clicks)
        org.junit.Assert.assertEquals(0, opens)
    }
}
