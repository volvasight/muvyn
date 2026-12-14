@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.volvasight.muvyn.desktop

import androidx.compose.ui.test.*
import com.volvasight.muvyn.data.DownloadState
import com.volvasight.muvyn.data.source.Song
import org.junit.Assert.assertEquals
import org.junit.Test

class SavingPageTest {
    private fun song(n: String) = Song(n, n, "Band", 100, null)
    private val failed = listOf(song("Bad") to "No connection")
    private val saving = listOf(song("Now") to DownloadState.Downloading(0.6f), song("Later") to DownloadState.Waiting)

    @Test fun listsCouldntSaveThenSavingThenWaiting() = runDesktopComposeUiTest(1100, 900) {
        setContent { MuvynTheme { SavingContent(saving, failed, 2, {}, {}, {}, {}) } }
        val y = { t: String -> onNodeWithText(t).fetchSemanticsNode().boundsInRoot.top }
        assert(y("Couldn’t save · 1") < y("Saving now · 3 at a time"))
        assert(y("Saving now · 3 at a time") < y("Waiting · 1"))
        onNodeWithText("2 of 5 done · 1 couldn’t save").assertExists()
        onNodeWithText("60%").assertExists()
    }

    @Test fun crossCancelsOneAndTryAgainRetries() = runDesktopComposeUiTest(1100, 900) {
        val cancelled = mutableListOf<String>(); val retried = mutableListOf<String>()
        setContent { MuvynTheme { SavingContent(saving, failed, 0, { cancelled += it }, {}, { retried += it.id }, {}) } }
        onNodeWithContentDescription("Cancel saving Later").performClick()
        onNodeWithText("Try again").performClick()
        assertEquals(listOf("Later"), cancelled); assertEquals(listOf("Bad"), retried)
    }

    @Test fun cancelAllAsksFirst() = runDesktopComposeUiTest(1100, 900) {
        var all = 0
        setContent { MuvynTheme { SavingContent(saving, emptyList(), 2, {}, { all++ }, {}, {}) } }
        onNodeWithText("Cancel all").performClick()
        assertEquals(0, all)
        onNodeWithText("Cancel 2 saves?").assertExists()
        onNodeWithText("The 2 songs already saved stay saved. The other 2 stop and won’t be saved.").assertExists()
        onNodeWithText("Keep saving").performClick()
        assertEquals(0, all)
        onNodeWithText("Cancel all").performClick()
        onNodeWithText("Cancel saves").performClick()
        assertEquals(1, all)
    }

    @Test fun emptyShowsNothingSaving() = runDesktopComposeUiTest(1100, 900) {
        setContent { MuvynTheme { SavingContent(emptyList(), emptyList(), 0, {}, {}, {}, {}) } }
        onNodeWithText("Nothing saving").assertExists()
        onNodeWithText("Cancel all").assertDoesNotExist()
    }

    @Test fun buttonShowsCountThenFailureThenNothing() = runDesktopComposeUiTest(1100, 300) {
        val s = androidx.compose.runtime.mutableStateOf(Triple(6, 0, 2))
        setContent { MuvynTheme { SavingChip(s.value.first, s.value.second, s.value.third) {} } }
        onNodeWithText("Saving 6").assertExists()
        s.value = Triple(0, 1, 7); waitForIdle()
        onNodeWithText("1 didn’t save").assertExists()
        s.value = Triple(0, 0, 0); waitForIdle()
        onNodeWithText("1 didn’t save").assertDoesNotExist()
    }

    @Test fun rowsInACopyBatchSayTheyGetCopied() = runDesktopComposeUiTest(1100, 900) {
        setContent { MuvynTheme { SavingContent(saving, emptyList(), 0, {}, {}, {}, {}, copy = setOf("Now")) } }
        onAllNodesWithText("Then copied to Music folder").assertCountEquals(1)
    }
}
