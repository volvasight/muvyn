package com.volvasight.muvyn.ui.saved

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.volvasight.muvyn.data.DownloadState
import com.volvasight.muvyn.data.source.Song
import com.volvasight.muvyn.ui.theme.MusicTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h1400dp")
class SavingScreenTest {
    @get:Rule val compose = createComposeRule()

    private val ferry = Song("s", "Night Ferry", "Mara Vell", 200, null)
    private val lantern = Song("w", "Lantern Season", "Mara Vell", 200, null)
    private val kettle = Song("f", "Copper Kettle Blues", "Ida Larsen", 200, null)

    private val cancelled = mutableListOf<String>()
    private var cancelAlls = 0
    private val retried = mutableListOf<String>()
    private val dismissed = mutableListOf<String>()

    private fun show(saving: List<Pair<Song, DownloadState>>, failed: List<Pair<Song, String>>, done: Int) = compose.setContent {
        MusicTheme {
            SavingContent(saving, failed, done, {}, { cancelled += it }, { cancelAlls++ }, { retried += it.id }, { dismissed += it })
        }
    }

    private fun showAll() = show(listOf(ferry to DownloadState.Downloading(0.6f), lantern to DownloadState.Waiting), listOf(kettle to "No connection"), done = 2)

    private fun top(text: String) = compose.onNodeWithText(text).getUnclippedBoundsInRoot().top

    @Test fun rowsLandInTheirSections() {
        showAll()
        compose.onNodeWithText("2 of 5 done").assertIsDisplayed()
        compose.onNodeWithText("3 at a time").assertIsDisplayed()
        compose.onNodeWithText("60% · Mara Vell").assertIsDisplayed()
        compose.onNodeWithText("Waiting · Mara Vell").assertIsDisplayed()
        compose.onNodeWithText("Saving · 60%").assertDoesNotExist() // the album-row form
        compose.onAllNodesWithText("Waiting").assertCountEquals(1) // the section only
        compose.onNodeWithText("No connection").assertIsDisplayed()
        val order = listOf(top("Saving now"), top("Night Ferry"), top("Lantern Season"), top("Couldn’t save"), top("Copper Kettle Blues"))
        assertEquals(order.sorted(), order)
        assertTrue(top("Night Ferry") < compose.onAllNodesWithText("Waiting")[0].getUnclippedBoundsInRoot().top)
    }

    @Test fun closeOnASavingRowCancelsItWithoutAsking() {
        showAll()
        compose.onNodeWithContentDescription("Cancel saving Lantern Season").performClick()
        assertEquals(listOf("w"), cancelled)
        compose.onNodeWithText("Cancel saves").assertDoesNotExist()
    }

    @Test fun aFailedRowCanBeRetriedOrRemoved() {
        showAll()
        compose.onNodeWithText("Try again").performClick()
        compose.onNodeWithContentDescription("Remove Copper Kettle Blues from the list").performClick()
        assertEquals(listOf("f"), retried)
        assertEquals(listOf("f"), dismissed)
        assertEquals(emptyList<String>(), cancelled)
    }

    @Test fun cancelAllAsksFirstAndOnlyCancelSavesCancels() {
        showAll()
        compose.onNodeWithText("Cancel all").performClick()
        compose.onNodeWithText("Cancel 2 saves?").assertIsDisplayed()
        compose.onNodeWithText("The 2 songs already saved stay saved. The other 2 stop and won’t be saved.").assertIsDisplayed()
        assertEquals(0, cancelAlls)
        compose.onNodeWithText("Keep saving").performClick()
        compose.onNodeWithText("Cancel 2 saves?").assertDoesNotExist()
        assertEquals(0, cancelAlls)
        compose.onNodeWithText("Cancel all").performClick()
        compose.onNodeWithText("Cancel saves").performClick()
        assertEquals(1, cancelAlls)
    }

    @Test fun nothingSavingSaysSo() {
        show(emptyList(), emptyList(), done = 0)
        compose.onNodeWithText("Nothing saving").assertIsDisplayed()
        compose.onNodeWithText("Songs you save show here until they’re done. Your saved songs are in Saved.").assertIsDisplayed()
        compose.onNodeWithText("Cancel all").assertDoesNotExist()
    }

    @Test fun stripCountsTheBatchAndOpensThePage() {
        var opened = 0
        compose.setContent { MusicTheme { SavingStrip(saving = 5, done = 2, failed = 1) { opened++ } } }
        compose.onNodeWithText("Saving 5 songs").assertIsDisplayed()
        compose.onNodeWithText("2 of 8 done · 1 couldn’t save").performClick()
        assertEquals(1, opened)
    }

    @Test fun reasonsAreShort() {
        assertEquals("Not enough space", shortReason("write failed: ENOSPC (No space left on device)"))
        assertEquals("Not available", shortReason("HTTP 404"))
        assertEquals("No connection", shortReason("timeout"))
    }
}
