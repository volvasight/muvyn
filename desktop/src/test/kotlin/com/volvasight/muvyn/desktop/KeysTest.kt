@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.volvasight.muvyn.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.dp
import com.volvasight.muvyn.data.db.toEntity
import com.volvasight.muvyn.data.source.MusicSource
import com.volvasight.muvyn.data.source.ResolvedStream
import com.volvasight.muvyn.data.source.Song
import com.volvasight.muvyn.player.MusicPlayer
import com.volvasight.muvyn.player.PlayerUiState
import com.volvasight.muvyn.player.Trim
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The keyboard: shortcuts, the list of them, the focus ring, and the one-time tip. */
class KeysTest {
    private val song = Song("a", "Jalan Pulang", "Kala Biru", 211, null)
    private val source = object : MusicSource {
        override suspend fun search(query: String) = emptyList<Song>()
        override suspend fun resolve(song: Song, low: Boolean) = ResolvedStream("", "", 0, 0)
        override suspend fun related(song: Song) = emptyList<Song>()
    }
    private var toggles = 0
    private var nexts = 0
    private val player = object : MusicPlayer {
        override val state = MutableStateFlow(PlayerUiState(current = song, queue = listOf(song), currentIndex = 0, durationMs = 211_000))
        override val position = MutableStateFlow(30_000L)
        override fun playList(songs: List<Song>, startIndex: Int, from: String?) = Unit
        override fun toggle() { toggles++ }
        override fun pause() = Unit; override fun next() { nexts++ }; override fun previous() = Unit
        override fun seekTo(ms: Long) = Unit; override fun cycleShuffle() = Unit; override fun remove(index: Int, id: String) = Unit
        override fun insert(index: Int, song: Song, upcoming: List<Int>?) = Unit; override fun move(from: Int, to: Int) = Unit
        override fun cycleRepeat() = Unit; override fun skipTo(index: Int) = Unit
        override fun setTrim(id: String, trim: Trim?, skip: Boolean) = Unit; override fun listen(atMs: Long, forMs: Long?) = Unit
    }

    private fun services(): Services {
        val dir = java.nio.file.Files.createTempDirectory("muvyn-keys").toFile()
        val db = androidx.room.Room.inMemoryDatabaseBuilder<com.volvasight.muvyn.data.db.AppDatabase>(factory = { com.volvasight.muvyn.data.db.AppDatabase_Impl() })
            .setDriver(androidx.sqlite.driver.bundled.BundledSQLiteDriver()).setQueryCoroutineContext(kotlinx.coroutines.Dispatchers.IO).build()
        val lib = Library(db, com.volvasight.muvyn.data.MemoryPrefs(), com.volvasight.muvyn.data.MemoryPrefs(), com.volvasight.muvyn.data.MemoryPrefs(), dir,
            okhttp3.OkHttpClient(), com.volvasight.muvyn.data.StreamResolver(source))
        lib.settings.markFirstLaunchSeen()
        kotlinx.coroutines.runBlocking { db.songs().upsert(song.toEntity()); db.history().record(song.id, 100L) }
        return Services(kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO), source, lib, player, setVolume = {})
    }

    private fun window(s: Services = services(), test: ComposeUiTest.() -> Unit) = runDesktopComposeUiTest(1280, 800) {
        setContent { MuvynTheme { App(s) } }
        mainClock.advanceTimeBy(1_000); waitForIdle()
        test()
    }

    private fun ComposeUiTest.keys(input: KeyInjectionScope.() -> Unit) { onNodeWithTag("app").performKeyInput(input); mainClock.advanceTimeBy(500); waitForIdle() }

    @Test fun spaceTogglesPlayButNotInAField() = window {
        keys { pressKey(Key.Spacebar) }
        assertEquals(1, toggles)
        keys { withKeyDown(Key.CtrlLeft) { pressKey(Key.DirectionRight) } }
        assertEquals(1, nexts)
        // typing in the jump field: Space is a space
        keys { withKeyDown(Key.CtrlLeft) { pressKey(Key.K) } }
        onNode(hasSetTextAction()).performKeyInput { pressKey(Key.Spacebar); pressKey(Key.S) }
        mainClock.advanceTimeBy(300); waitForIdle()
        assertEquals(1, toggles)
    }

    @Test fun focusedButtonTakesSpace() = window {
        onNodeWithContentDescription("Settings").performSemanticsAction(SemanticsActions.RequestFocus)
        onNodeWithContentDescription("Settings").performKeyInput { pressKey(Key.Spacebar) }
        mainClock.advanceTimeBy(500); waitForIdle()
        assertEquals(0, toggles)
        onNodeWithText("Keyboard shortcuts").assertDoesNotExist()
        onAllNodesWithText("About").onFirst().assertExists()
    }

    @Test fun ctrlTwoOpensSearch() = window {
        keys { withKeyDown(Key.CtrlLeft) { pressKey(Key.Two) } }
        onNodeWithText("Moods and genres").assertExists()
        keys { withKeyDown(Key.CtrlLeft) { pressKey(Key.Comma) } }
        onAllNodesWithText("About").onFirst().assertExists()
    }

    @Test fun questionMarkOpensTheListAndEscReturnsFocus() = window {
        onNodeWithContentDescription("Settings").performSemanticsAction(SemanticsActions.RequestFocus)
        onNodeWithContentDescription("Settings").performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.Slash) } }
        mainClock.advanceTimeBy(500); waitForIdle()
        onNodeWithText("Keyboard shortcuts").assertExists()
        listOf("PLAYING", "MOVING AROUND", "WINDOW").forEach { onNodeWithText(it).assertExists() }
        onNodeWithText("Single keys and Shift keys work", substring = true).assertExists()
        // Space while the list is open does not play
        onNodeWithContentDescription("Close the list").performKeyInput { pressKey(Key.Escape) }
        mainClock.advanceTimeBy(500); waitForIdle()
        onNodeWithText("Keyboard shortcuts").assertDoesNotExist()
        onNodeWithContentDescription("Settings").assertIsFocused()
        assertEquals(0, toggles)
    }

    /** How many pixels around [tag] are close to the accent colour. */
    private fun ComposeUiTest.accentPixels(tag: String): Int {
        val map = onNodeWithTag(tag).captureToImage().toPixelMap()
        val a = Palette.accent
        var n = 0
        for (x in 0 until map.width) for (y in 0 until map.height) {
            val p = map[x, y]
            if (kotlin.math.abs(p.red - a.red) + kotlin.math.abs(p.green - a.green) + kotlin.math.abs(p.blue - a.blue) < 0.12f) n++
        }
        return n
    }

    @Test fun ringAfterTabNotAfterClick() = runDesktopComposeUiTest(400, 200) {
        setContent { MuvynTheme { Box(Modifier.trackInput().focusable().background(Palette.bg)) {
            Column(Modifier.testTag("pills").padding(12.dp)) {
                Box(Modifier.padding(8.dp)) { Pill("Shuffle", Icons.Shuffle) {} }
                Box(Modifier.padding(8.dp)) { Pill("Save", Icons.Download) {} }
            }
        } } }
        waitForIdle()
        // a mouse click, then focus moved by the app: no ring
        onNodeWithText("Shuffle").performMouseInput { click() }
        onNodeWithText("Save").performSemanticsAction(SemanticsActions.RequestFocus)
        waitForIdle()
        assertEquals(0, accentPixels("pills"))
        // Tab: the ring
        onNodeWithText("Save").performKeyInput { pressKey(Key.Tab) }
        onNodeWithText("Shuffle").performSemanticsAction(SemanticsActions.RequestFocus)
        waitForIdle()
        assertTrue("a ring after Tab", accentPixels("pills") > 100)
    }

    @Test fun tipShowsOnceAfterAClickOnPlay() {
        val s = services()
        window(s) {
            mainClock.autoAdvance = false
            val play = onNode(hasAnyAncestor(hasTestTag("player-bar")) and hasContentDescription("Play"), useUnmergedTree = true)
            play.performClick(); mainClock.advanceTimeBy(500); waitForIdle()
            onNodeWithText("plays and pauses", substring = true, useUnmergedTree = true).assertExists()
            assertTrue(s.library.prefs.getBoolean(SPACE_TIP_KEY, false))
            onNodeWithContentDescription("Close tip").performClick(); mainClock.advanceTimeBy(500); waitForIdle()
            onNodeWithText("plays and pauses", substring = true, useUnmergedTree = true).assertDoesNotExist()
            // and never again, even after the next click
            play.performClick(); mainClock.advanceTimeBy(500); waitForIdle()
            onNodeWithText("plays and pauses", substring = true, useUnmergedTree = true).assertDoesNotExist()
        }
    }

    @Test fun tipHidesAfterSevenSeconds() = runDesktopComposeUiTest(800, 200) {
        var shown by androidx.compose.runtime.mutableStateOf(true)
        mainClock.autoAdvance = false
        setContent { MuvynTheme { SpaceTipHost(shown) { shown = false } } }
        mainClock.advanceTimeBy(6_500); waitForIdle()
        onNodeWithText("plays and pauses", substring = true, useUnmergedTree = true).assertExists()
        mainClock.advanceTimeBy(1_000); waitForIdle()
        onNodeWithText("plays and pauses", substring = true, useUnmergedTree = true).assertDoesNotExist()
    }

    @Test fun macLabelsUseCommand() {
        assertEquals(listOf("⌘", "K"), keyCaps("C K", mac = true))
        assertEquals(listOf("Ctrl", "K"), keyCaps("C K", mac = false))
        assertEquals(listOf("⇧", "→"), keyCaps("Shift →", mac = true))
        runDesktopComposeUiTest(1000, 800) {
            setContent { MuvynTheme { CompositionLocalProvider(LocalMac provides true) { ShortcutList {} } } }
            waitForIdle()
            assertTrue(onAllNodesWithText("⌘").fetchSemanticsNodes().size >= 5)
            onAllNodesWithText("Ctrl").assertCountEquals(0)
            onAllNodesWithText("Alt").assertCountEquals(0)
            onAllNodesWithText("F11").assertCountEquals(0)
        }
        assertFalse(keyCaps("Alt ←", mac = false).contains("⌘"))
    }
}
