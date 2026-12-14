package com.volvasight.muvyn.ui.home

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.volvasight.muvyn.data.FakeMusicSource
import com.volvasight.muvyn.data.source.MusicSource
import com.volvasight.muvyn.data.source.PageContent
import com.volvasight.muvyn.data.source.PageLink
import com.volvasight.muvyn.data.source.SearchType
import com.volvasight.muvyn.data.source.Song
import com.volvasight.muvyn.ui.components.skipLine
import com.volvasight.muvyn.ui.theme.MusicTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h2000dp")
class SelectModeTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val songs = (1..10).map { Song("s$it", "Song $it", "Mara Vell", 180, null) }
    private val saves = mutableListOf<Pair<List<String>, Boolean>>()
    private val selecting = mutableListOf<Boolean>()

    /** Whether the page is on screen; off is like going to another page and keeping this one on the back stack. */
    private var onPage by mutableStateOf(true)

    /** An album of ten songs; songs 1 and 2 are saved already. [starts] false: the save waits on a question that gets cancelled. */
    private fun show(canExport: Boolean = true, starts: Boolean = true) {
        val vm = PageViewModel(object : MusicSource by FakeMusicSource() {
            override suspend fun page(link: PageLink) = PageContent("Low Tide Hours", "Mara Vell", "Album", null, songs)
        }, PageLink(SearchType.ALBUMS, "u", "Low Tide Hours", "Mara Vell", null))
        val actions = PageActions(saveMany = { list, export, started -> saves += list.map { it.id } to export; if (starts) started() }, onSelecting = { selecting += it }, canExport = canExport)
        compose.setContent {
            // keeps saved state across leaving and coming back, as the app's page stack does
            val holder = rememberSaveableStateHolder()
            MusicTheme { if (onPage) holder.SaveableStateProvider("page") { PageScreen(vm, setOf("s1", "s2"), {}, { _, _, _ -> }, { _, _ -> }, {}, actions, 0.dp) } }
        }
        compose.waitForIdle()
    }

    private fun startSelecting() {
        compose.onAllNodesWithContentDescription("More options").onFirst().performClick()
        compose.onNodeWithText("Select songs").performClick()
    }

    @Test fun menuHasBulkItems() {
        show()
        compose.onAllNodesWithContentDescription("More options").onFirst().performClick()
        compose.onNodeWithText("Save all").assertExists()
        compose.onNodeWithText("8 to save").assertExists()
        compose.onNodeWithText("Export all to Music folder").assertExists()
        compose.onNodeWithText("Select songs").assertExists()
        compose.onNodeWithText("Save as playlist").assertExists()
    }

    @Test fun exportItemsHideWithoutTheMusicFolder() {
        show(canExport = false)
        compose.onAllNodesWithContentDescription("More options").onFirst().performClick()
        compose.onNodeWithText("Save all").assertExists()
        compose.onNodeWithText("Export all to Music folder").assertDoesNotExist()
        compose.onNodeWithText("Select songs").performClick()
        compose.onNodeWithText("Save on this phone").assertExists()
        compose.onNodeWithText("Save and export to Music folder").assertDoesNotExist()
    }

    @Test fun saveAllSendsEveryPageSong() {
        show()
        compose.onAllNodesWithContentDescription("More options").onFirst().performClick()
        compose.onNodeWithText("Export all to Music folder").performClick()
        assertEquals(listOf(songs.map { it.id } to true), saves)
    }

    @Test fun selectSongsShowsTickBoxesAndCount() {
        show()
        startSelecting()
        compose.onNodeWithText("0 selected").assertExists()
        compose.onNodeWithText("Play").assertDoesNotExist()
        listOf("Song 2", "Song 3", "Song 4").forEach { compose.onNodeWithText(it).performClick() }
        compose.onNodeWithText("3 selected").assertExists()
        compose.onNodeWithText("1 of these is already saved. It won’t be saved again.").assertExists()
        compose.onNodeWithText("Select all").performClick()
        compose.onNodeWithText("10 selected").assertExists()
        compose.onNodeWithText("Select none").performClick()
        compose.onNodeWithText("0 selected").assertExists()
        assertEquals(true, selecting.last())
    }

    @Test fun backClosesSelectMode() {
        show()
        startSelecting()
        compose.onNodeWithText("0 selected").assertExists()
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithText("0 selected").assertDoesNotExist()
        compose.onNodeWithText("Play").assertExists()
        assertEquals(false, selecting.last())
        // and × does the same
        startSelecting()
        compose.onNodeWithContentDescription("Close").performClick()
        compose.onNodeWithText("0 selected").assertDoesNotExist()
    }

    @Test fun saveCallsSaveManyWithPicked() {
        show()
        startSelecting()
        compose.onNodeWithText("Song 5").performClick()
        compose.onNodeWithText("Song 3").performClick()
        compose.onNodeWithText("Save on this phone").performClick()
        assertEquals(listOf(listOf("s3", "s5") to false), saves)
        compose.onNodeWithText("2 selected").assertDoesNotExist()
        assertEquals(false, selecting.last())
    }

    @Test fun cancellingTheLosslessQuestionKeepsThePicks() {
        show(starts = false)
        startSelecting()
        compose.onNodeWithText("Song 3").performClick()
        compose.onNodeWithText("Song 5").performClick()
        compose.onNodeWithText("Save on this phone").performClick()
        assertEquals(listOf(listOf("s3", "s5") to false), saves)
        compose.onNodeWithText("2 selected").assertExists()
        assertEquals(true, selecting.last())
    }

    @Test fun leavingThePageClearsThePicks() {
        show()
        startSelecting()
        compose.onNodeWithText("Song 3").performClick()
        compose.onNodeWithText("1 selected").assertExists()
        onPage = false
        compose.waitForIdle()
        assertEquals(false, selecting.last())
        onPage = true
        compose.waitForIdle()
        compose.onNodeWithText("1 selected").assertDoesNotExist()
        compose.onNodeWithText("Play").assertExists()
        assertEquals(false, selecting.last())
    }

    @Test fun onlySavedSongsPickedReadsAlreadySaved() {
        show()
        startSelecting()
        compose.onNodeWithText("Song 1").performClick()
        compose.onNodeWithText("Already saved").assertExists()
        compose.onNodeWithText("Export to Music folder").performClick()
        assertEquals(listOf(listOf("s1") to true), saves)
    }

    @Test fun skipLineWords() {
        assertEquals(null, skipLine(0))
        assertEquals("3 of these are already saved. They won’t be saved again.", skipLine(3))
    }
}
