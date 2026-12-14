package com.volvasight.muvyn.ui.share

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.volvasight.muvyn.data.PlaylistLink
import com.volvasight.muvyn.data.source.Song
import com.volvasight.muvyn.ui.theme.MusicTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SharePlaylistSheetTest {
    @get:Rule val compose = createComposeRule()
    private val target = ShareTarget.of("Road trip", listOf(Song("abc", "One", "A", 100, null)))

    private fun show(make: suspend () -> PlaylistLink.Made, send: (String) -> Unit = {}, dismissed: () -> Unit = {}) =
        compose.setContent { MusicTheme { SharePlaylistSheet(target, {}, dismissed, make, send) } }

    // MUVYN has no share server of its own yet, so playlist links are off (never the upstream server).
    @Test fun linkIsOffAndPictureStillOffered() {
        var made = false
        show({ made = true; error("unused") })
        compose.onNodeWithText("Send a link").assertIsDisplayed().assertIsNotEnabled()
        compose.onNodeWithText("Playlist links are off in MUVYN for now. Send a picture instead, or share songs one by one.").assertIsDisplayed()
        compose.onNodeWithText("Send a link").performClick()
        compose.waitForIdle()
        assertTrue(!made)
        compose.onNodeWithText("Send a picture").assertIsDisplayed()
    }
}
