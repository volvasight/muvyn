@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.volvasight.muvyn.desktop

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.*
import com.volvasight.muvyn.data.db.toEntity
import com.volvasight.muvyn.data.source.Song
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SelectTest {
    @Test fun toggleTicksAndUnticks() {
        val p = Picks()
        p.toggle(2); p.toggle(4); p.toggle(2)
        assertEquals(setOf(4), p.ids); assertTrue(p.active)
    }

    @Test fun rangeGoesBothWays() {
        val p = Picks()
        p.toggle(2); p.range(5)
        assertEquals(setOf(2, 3, 4, 5), p.ids)
        val q = Picks()
        q.toggle(5); q.range(3)
        assertEquals(setOf(3, 4, 5), q.ids)
    }

    @Test fun rangeWithoutAnchorTicksOnlyThatSong() {
        val p = Picks()
        p.range(3)
        assertEquals(setOf(3), p.ids)
    }

    @Test fun allNoneAndLeave() {
        val p = Picks()
        p.all(3); assertEquals(setOf(0, 1, 2), p.ids)
        p.none(); assertTrue(p.ids.isEmpty())
        p.toggle(1); p.leave()
        assertTrue(p.ids.isEmpty()); assertFalse(p.active)
    }

    private val source = object : com.volvasight.muvyn.data.source.MusicSource {
        override suspend fun search(query: String) = emptyList<Song>()
        override suspend fun resolve(song: Song, low: Boolean) = com.volvasight.muvyn.data.source.ResolvedStream("", "", 0, 0)
        override suspend fun related(song: Song) = emptyList<Song>()
    }
    private val played = mutableListOf<Int>()
    private val player = object : com.volvasight.muvyn.player.MusicPlayer {
        override val state = kotlinx.coroutines.flow.MutableStateFlow(com.volvasight.muvyn.player.PlayerUiState())
        override val position = kotlinx.coroutines.flow.MutableStateFlow(0L)
        override fun playList(songs: List<Song>, startIndex: Int, from: String?) { played += startIndex }
        override fun toggle() = Unit; override fun pause() = Unit; override fun next() = Unit; override fun previous() = Unit
        override fun seekTo(ms: Long) = Unit; override fun cycleShuffle() = Unit; override fun remove(index: Int, id: String) = Unit
        override fun insert(index: Int, song: Song, upcoming: List<Int>?) = Unit; override fun move(from: Int, to: Int) = Unit
        override fun cycleRepeat() = Unit; override fun skipTo(index: Int) = Unit
        override fun setTrim(id: String, trim: com.volvasight.muvyn.player.Trim?, skip: Boolean) = Unit; override fun listen(atMs: Long, forMs: Long?) = Unit
    }

    /** On a real playlist page: a plain click plays, Ctrl-click ticks and shows the bar, a plain click then ticks, leaving clears. */
    @Test fun ctrlClickPicksAndPlainClickThenTicksInsteadOfPlaying() = runDesktopComposeUiTest(1100, 1200) {
        val dir = java.nio.file.Files.createTempDirectory("muvyn-select").toFile()
        val lib = Library.open(dir, okhttp3.OkHttpClient(), com.volvasight.muvyn.data.StreamResolver(source))
        val services = Services(kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO), source, lib, player, setVolume = {})
        val id = kotlinx.coroutines.runBlocking {
            val pid = lib.db.playlists().create("Mine")
            listOf("One", "Two", "Three").forEachIndexed { n, t ->
                lib.db.songs().upsert(Song("s$n", t, "Band", 100, null).toEntity()); lib.db.playlists().addSong(pid, "s$n")
            }
            pid
        }
        setContent { MuvynTheme { PlaylistPage(services, id, {}) } }
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithText("Two").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithText("Two").performClick()
        assertEquals(listOf(1), played)
        onNodeWithText("Two").performKeyInput { keyDown(Key.CtrlLeft) }
        onNodeWithText("Two").performClick()
        onNodeWithText("Two").performKeyInput { keyUp(Key.CtrlLeft) }
        waitForIdle()
        onNodeWithText("1 selected").assertExists()
        onNodeWithText("Three").performClick()
        waitForIdle()
        onNodeWithText("2 selected").assertExists()
        assertEquals(listOf(1), played)
        services.picks!!.leave()
        waitForIdle()
        onNodeWithText("2 selected").assertDoesNotExist()
        onNodeWithText("Select songs").assertExists()
        lib.db.close(); dir.deleteRecursively()
    }

    private fun inApp(test: ComposeUiTest.(Services) -> Unit) = runDesktopComposeUiTest(1280, 900) {
        val dir = java.nio.file.Files.createTempDirectory("muvyn-esc").toFile()
        val lib = Library.open(dir, okhttp3.OkHttpClient(), com.volvasight.muvyn.data.StreamResolver(source))
        lib.settings.markFirstLaunchSeen()
        val services = Services(kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO), source, lib, player, setVolume = {})
        val id = kotlinx.coroutines.runBlocking {
            val pid = lib.db.playlists().create("Mine")
            listOf("One", "Two").forEachIndexed { n, t -> lib.db.songs().upsert(Song("s$n", t, "Band", 100, null).toEntity()); lib.db.playlists().addSong(pid, "s$n") }
            pid
        }
        setContent { MuvynTheme { App(services, startOn = Route.Playlist(id)) } }
        mainClock.advanceTimeBy(1_000); waitForIdle()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithText("Two").fetchSemanticsNodes().isNotEmpty() }
        test(services)
        lib.db.close(); dir.deleteRecursively()
    }

    @Test fun escLeavesPickingThroughTheApp() = inApp {
        onNodeWithText("Select songs").performClick(); waitForIdle()
        onNodeWithText("Two").performClick(); waitForIdle()
        onNodeWithText("1 selected").assertExists()
        onNodeWithTag("app").performKeyInput { pressKey(Key.Escape) }
        mainClock.advanceTimeBy(500); waitForIdle()
        onNodeWithText("1 selected").assertDoesNotExist()
        onNodeWithText("Select songs").assertExists()
    }

    @Test fun escWithTheLosslessDialogOpenKeepsThePicks() = inApp { services ->
        onNodeWithText("Select songs").performClick(); waitForIdle()
        onNodeWithText("Two").performClick(); waitForIdle()
        services.losslessAsk = LosslessAsk(listOf(Song("s1", "Two", "Band", 100, null)), false, listOf(Song("s1", "Two", "Band", 100, null)))
        waitForIdle()
        onNodeWithText("Lossless is on").assertExists()
        onNodeWithText("Lossless is on").performKeyInput { pressKey(Key.Escape) }
        waitForIdle()
        onNodeWithText("Lossless is on").assertDoesNotExist()
        onNodeWithText("1 selected").assertExists()
    }
}
