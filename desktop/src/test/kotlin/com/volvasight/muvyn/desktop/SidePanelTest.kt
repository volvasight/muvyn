@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.volvasight.muvyn.desktop

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.dp
import com.volvasight.muvyn.data.LyricLine
import com.volvasight.muvyn.data.Lyrics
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

/** The side panel: shown, hidden, laid over a narrow window, and never on the pages that have no room for it. */
class SidePanelTest {
    private val song = Song("a", "Jalan Pulang", "Kala Biru", 211, null)
    private val queue = listOf(song) + (1..12).map { Song("n$it", "Next $it", "Artist $it", 200, null) }
    private val source = object : MusicSource {
        override suspend fun search(query: String) = emptyList<Song>()
        override suspend fun resolve(song: Song, low: Boolean) = ResolvedStream("", "", 0, 0)
        override suspend fun related(song: Song) = emptyList<Song>()
    }
    private val player = object : MusicPlayer {
        override val state = MutableStateFlow(PlayerUiState(current = song, queue = queue, currentIndex = 0, durationMs = 211_000))
        override val position = MutableStateFlow(30_000L)
        override fun playList(songs: List<Song>, startIndex: Int, from: String?) = Unit
        override fun toggle() = Unit; override fun pause() = Unit; override fun next() = Unit; override fun previous() = Unit
        override fun seekTo(ms: Long) = Unit; override fun cycleShuffle() = Unit; override fun remove(index: Int, id: String) = Unit
        override fun insert(index: Int, song: Song, upcoming: List<Int>?) = Unit; override fun move(from: Int, to: Int) = Unit
        override fun cycleRepeat() = Unit; override fun skipTo(index: Int) = Unit
        override fun setTrim(id: String, trim: Trim?, skip: Boolean) = Unit; override fun listen(atMs: Long, forMs: Long?) = Unit
    }
    private val words = Lyrics.Timed(listOf(LyricLine(0, "Lampu jalan mulai menyala"), LyricLine(20_000, "Kupegang tiket yang sama"), LyricLine(40_000, "Jalan pulang tak pernah jauh")))

    private fun services(lyrics: Lyrics? = null): Services {
        val dir = java.nio.file.Files.createTempDirectory("muvyn-panel").toFile()
        val db = androidx.room.Room.inMemoryDatabaseBuilder<com.volvasight.muvyn.data.db.AppDatabase>(factory = { com.volvasight.muvyn.data.db.AppDatabase_Impl() })
            .setDriver(androidx.sqlite.driver.bundled.BundledSQLiteDriver()).setQueryCoroutineContext(kotlinx.coroutines.Dispatchers.IO).build()
        val lib = Library(db, com.volvasight.muvyn.data.MemoryPrefs(), com.volvasight.muvyn.data.MemoryPrefs(), com.volvasight.muvyn.data.MemoryPrefs(), dir,
            okhttp3.OkHttpClient(), com.volvasight.muvyn.data.StreamResolver(source))
        lib.settings.markFirstLaunchSeen()
        kotlinx.coroutines.runBlocking { db.songs().upsert(song.toEntity()); db.history().record(song.id, 100L) }
        return Services(kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO), source, lib, player, setVolume = {}, lyrics = { lyrics })
    }

    /** The window, [width] by [tall] dp, which the test can change while it runs. */
    private var width by mutableStateOf(1280)
    private var tall by mutableStateOf(800)

    private fun window(s: Services, start: Route = Route.Home, test: ComposeUiTest.() -> Unit) = runDesktopComposeUiTest(1500, 800) {
        setContent { MuvynTheme { Box(Modifier.requiredWidth(width.dp).requiredHeight(tall.dp)) { App(s, startOn = start) } } }
        waitForIdle()
        test()
    }

    private fun ComposeUiTest.settle() { mainClock.advanceTimeBy(1_000); waitForIdle() }

    @Test fun toggleHidesAndRemembers() {
        val s = services()
        window(s) {
            onNodeWithTag("side-panel").assertExists()
            onAllNodesWithContentDescription("Hide lyrics and up next").onFirst().performClick(); settle()
            onNodeWithTag("side-panel").assertDoesNotExist()
            onAllNodesWithContentDescription("Show lyrics and up next").onFirst().assertExists()
        }
        assertFalse(s.library.prefs.getBoolean(SIDE_PANEL_KEY, true))
        // the next start: still hidden
        window(s) { onNodeWithTag("side-panel").assertDoesNotExist() }
    }

    @Test fun narrowThenWideKeepsChoice() = window(services()) {
        width = 1000; settle()
        onNodeWithTag("side-panel").assertDoesNotExist()
        onAllNodesWithContentDescription("Show lyrics and up next").onFirst().performClick(); settle()
        onNodeWithTag("side-panel").assertExists()
        // wide again: docked, as chosen before; nothing left lying over the page
        width = 1300; settle()
        onNodeWithTag("side-panel").assertExists()
        onNodeWithTag("panel-over").assertDoesNotExist()
        // narrow again: off, and the docked choice is untouched
        width = 1000; settle()
        onNodeWithTag("side-panel").assertDoesNotExist()
        width = 1300; settle()
        onNodeWithTag("side-panel").assertExists()
    }

    @Test fun noPanelPagesIgnoreToggle() = window(services(), Route.Settings) {
        onNodeWithTag("side-panel").assertDoesNotExist()
        onAllNodesWithContentDescription("No side panel on this page").onFirst().assertIsNotEnabled().performClick(); settle()
        onNodeWithTag("side-panel").assertDoesNotExist()
    }

    /** Hiding the panel gives its room to the page: the page gets wider, on a wide window too. */
    @Test fun hiddenPanelWidensPage() = runDesktopComposeUiTest(1920, 1080) {
        setContent { MuvynTheme { App(services(), startOn = Route.Library()) } }
        settle()
        val shown = onNodeWithTag("page").fetchSemanticsNode().size.width
        onAllNodesWithContentDescription("Hide lyrics and up next").onFirst().performClick(); settle()
        val hidden = onNodeWithTag("page").fetchSemanticsNode().size.width
        assertTrue("page $shown wide with the panel, $hidden without", hidden >= shown + 300)
    }

    /** Nudging the lyrics' timing: + and − stay where they are when Reset shows up, so a quick second click is still +. */
    @Test fun lyricNudgeButtonsStayPut() = runDesktopComposeUiTest(1500, 900) {
        startFullLyrics = true
        try {
            setContent { MuvynTheme { App(services(words), startNowPlaying = true) } }
            settle()
            val before = onNodeWithText("+").fetchSemanticsNode().positionInRoot
            onNodeWithText("+").performClick(); settle()
            onNodeWithText("Reset").assertExists()
            assertEquals(before, onNodeWithText("+").fetchSemanticsNode().positionInRoot)
            onNodeWithText("+").performClick(); settle()
            onNodeWithText("Reset").assertExists()
        } finally { startFullLyrics = false }
    }

    /** A click on the player bar away from its buttons opens Now playing, and never reaches the page behind it. */
    @Test fun playerBarOpensNowPlaying() = window(services(), Route.Library()) {
        onNodeWithTag("side-panel").assertExists()
        onNodeWithTag("player-bar").performMouseInput { click(androidx.compose.ui.geometry.Offset(width * 0.3f, height * 0.5f)) }
        settle()
        onNodeWithTag("side-panel").assertDoesNotExist()
    }

    /** The panel is one column from the window's top edge, with the search field, gear and its own toggle sitting on it. */
    @Test fun panelRunsFromTheTop() = window(services(words)) {
        settle()
        val panel = onNodeWithTag("side-panel").fetchSemanticsNode()
        assertEquals(0f, panel.positionInRoot.y)
        val left = panel.positionInRoot.x
        listOf("Jump to anything", "Settings").forEach { onNodeWithContentDescription(it, useUnmergedTree = true).let { n -> assertTrue("$it on the panel", n.fetchSemanticsNode().positionInRoot.x > left) } }
        // calm sections instead of a "Playing" label
        onNodeWithText("PLAYING").assertDoesNotExist()
        listOf("LYRICS", "UP NEXT").forEach { onNodeWithText(it).assertExists() }
    }

    @Test fun noFullLyricsLinkWithoutLyrics() {
        window(services()) {
            settle()
            onNodeWithText("No lyrics for this song").assertExists()
            onNodeWithText("full lyrics", substring = true, ignoreCase = true).assertDoesNotExist()
        }
        window(services(words)) {
            settle()
            onNodeWithText("Kupegang tiket yang sama").assertExists()
            onNodeWithText("View full lyrics ›").assertExists()
        }
    }

    /** The panel's toggle is in the top bar only: the player bar has none of its own. */
    @Test fun onePanelToggle() = window(services()) {
        settle()
        onAllNodesWithContentDescription("Hide lyrics and up next").assertCountEquals(1)
        onAllNodes(hasAnyAncestor(hasTestTag("player-bar")) and hasContentDescription("lyrics and up next", substring = true), useUnmergedTree = true).assertCountEquals(0)
    }

    /** No lyrics: one quiet line under the artist, and no Lyrics section taking room from Up next. */
    @Test fun noLyricsIsOneQuietLine() = window(services()) {
        settle()
        onNodeWithText("No lyrics for this song").assertExists()
        onNodeWithText("LYRICS").assertDoesNotExist()
        val artist = onAllNodesWithText("Kala Biru").fetchSemanticsNodes().minOf { it.positionInRoot.y }
        val line = onNodeWithText("No lyrics for this song").fetchSemanticsNode().positionInRoot.y
        val upNext = onNodeWithText("UP NEXT").fetchSemanticsNode().positionInRoot.y
        assertTrue("under the artist ($artist), above Up next ($upNext): $line", line > artist && line < upNext)
    }

    private fun ComposeUiTest.rows() = onAllNodesWithText("Next ", substring = true).fetchSemanticsNodes().size

    /** Up next takes the height left: as many whole rows as fit above the player bar, more in a taller window, then Open queue. */
    @Test fun upNextFillsThePanel() = window(services()) {
        settle()
        assertEquals(6, rows())
        tall = 700; settle()
        val short = rows()
        assertTrue("$short rows at 700 high", short in 1..5)
        tall = 800; settle()
        val link = onNodeWithText("Open queue ›").fetchSemanticsNode()
        val bar = onNodeWithTag("player-bar").fetchSemanticsNode().positionInRoot.y
        assertTrue("Open queue above the player bar", link.positionInRoot.y + link.size.height <= bar)
        onNodeWithText("Open queue ›").performClick(); settle()
        onNodeWithTag("side-panel").assertDoesNotExist()
        onNodeWithText("Recently played").assertExists()
    }

    /** With lyrics the panel shows three lines under LYRICS, and Up next gives up the rows they need. */
    @Test fun lyricsTakeRowsFromUpNext() = window(services(words)) {
        settle()
        onNodeWithText("LYRICS").assertExists()
        listOf("Lampu jalan mulai menyala", "Kupegang tiket yang sama", "Jalan pulang tak pernah jauh").forEach { onNodeWithText(it).assertExists() }
        assertTrue("${rows()} rows", rows() in 1..5)
    }
}
