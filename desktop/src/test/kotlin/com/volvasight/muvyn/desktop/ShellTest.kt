@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.volvasight.muvyn.desktop

import androidx.compose.ui.test.*
import com.volvasight.muvyn.data.source.MusicSource
import com.volvasight.muvyn.data.source.ResolvedStream
import com.volvasight.muvyn.data.source.Song
import com.volvasight.muvyn.data.db.toEntity
import com.volvasight.muvyn.player.MusicPlayer
import com.volvasight.muvyn.player.PlayerUiState
import com.volvasight.muvyn.player.Trim
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertTrue
import org.junit.Test

/** The window's frame: the top bar's places, how it folds up when narrow, and the pages it leads to. */
class ShellTest {
    private val song = Song("a", "Jalan Pulang", "Kala Biru", 211, null)
    private val source = object : MusicSource {
        override suspend fun search(query: String) = emptyList<Song>()
        override suspend fun resolve(song: Song, low: Boolean) = ResolvedStream("", "", 0, 0)
        override suspend fun related(song: Song) = emptyList<Song>()
        // as slow as the network: Back has to find its place in a list that is empty for a while
        override suspend fun searchPages(query: String, type: com.volvasight.muvyn.data.source.SearchType) = kotlinx.coroutines.delay(800).let {
            (1..40).map { com.volvasight.muvyn.data.source.PageLink(type, "https://example.org/$it", "Album $it", "Kala Biru", null) } }
        override suspend fun page(link: com.volvasight.muvyn.data.source.PageLink) = com.volvasight.muvyn.data.source.PageContent(link.name, "Kala Biru", "Album", null, emptyList())
    }
    private val player = object : MusicPlayer {
        override val state = MutableStateFlow(PlayerUiState(current = song, queue = listOf(song), currentIndex = 0, durationMs = 211_000))
        override val position = MutableStateFlow(0L)
        override fun playList(songs: List<Song>, startIndex: Int, from: String?) = Unit
        override fun toggle() = Unit; override fun pause() = Unit; override fun next() = Unit; override fun previous() = Unit
        override fun seekTo(ms: Long) = Unit; override fun cycleShuffle() = Unit; override fun remove(index: Int, id: String) = Unit
        override fun insert(index: Int, song: Song, upcoming: List<Int>?) = Unit; override fun move(from: Int, to: Int) = Unit
        override fun cycleRepeat() = Unit; override fun skipTo(index: Int) = Unit
        override fun setTrim(id: String, trim: Trim?, skip: Boolean) = Unit; override fun listen(atMs: Long, forMs: Long?) = Unit
    }

    internal fun services(): Services {
        val dir = java.nio.file.Files.createTempDirectory("muvyn-shell").toFile()
        val db = androidx.room.Room.inMemoryDatabaseBuilder<com.volvasight.muvyn.data.db.AppDatabase>(factory = { com.volvasight.muvyn.data.db.AppDatabase_Impl() })
            .setDriver(androidx.sqlite.driver.bundled.BundledSQLiteDriver()).setQueryCoroutineContext(kotlinx.coroutines.Dispatchers.IO).build()
        val lib = Library(db, com.volvasight.muvyn.data.MemoryPrefs(), com.volvasight.muvyn.data.MemoryPrefs(), com.volvasight.muvyn.data.MemoryPrefs(), dir,
            okhttp3.OkHttpClient(), com.volvasight.muvyn.data.StreamResolver(source))
        lib.settings.markFirstLaunchSeen()
        kotlinx.coroutines.runBlocking { db.songs().upsert(song.toEntity()); db.history().record(song.id, 100L) }
        return Services(kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO), source, lib, player, setVolume = {})
    }

    private fun window(width: Int, start: Route = Route.Home, test: ComposeUiTest.() -> Unit) = runDesktopComposeUiTest(width, 800) {
        setContent { MuvynTheme { App(services(), startOn = start) } }
        waitForIdle()
        test()
    }

    private fun ComposeUiTest.x(tag: String) = onNodeWithTag(tag).fetchSemanticsNode().positionInRoot.x

    @Test fun fourPlacesInOrder() = window(1280) {
        listOf("HOME", "SEARCH", "LIBRARY", "NOW PLAYING").forEach { onNodeWithText(it).assertExists() }
        val xs = listOf("tab:Home", "tab:Search", "tab:Library", "tab:NowPlaying").map { x(it) }
        assertTrue("in order: $xs", xs.zipWithNext().all { (a, b) -> a < b })
        assertTrue("then the jump field and the gear", x("tab:NowPlaying") < onNodeWithText("Jump to anything").fetchSemanticsNode().positionInRoot.x)
        onNodeWithTag("tab:Library").performClick(); waitForIdle()
        onNodeWithText("SONGS").assertExists()
    }

    @Test fun narrowShowsIconsAndActiveLabel() = window(850) {
        onNodeWithText("HOME").assertExists()
        listOf("SEARCH", "LIBRARY", "NOW PLAYING").forEach { onNodeWithText(it).assertDoesNotExist() }
        onNodeWithContentDescription("Library").assertExists()
    }

    @Test fun jumpCollapsesUnder1060() {
        window(1000) {
            onNodeWithText("Jump to anything").assertDoesNotExist()
            onNodeWithContentDescription("Jump to anything").assertExists()
            listOf("HOME", "SEARCH", "LIBRARY", "NOW PLAYING").forEach { onNodeWithText(it).assertExists() }
        }
        window(1280) { onNodeWithText("Jump to anything").assertExists() }
    }

    @Test fun libraryHasThreeSegments() = window(1280, Route.Library()) {
        onNodeWithText("Library.").assertExists()
        listOf("SONGS", "PLAYLISTS", "MUSIC FOLDER").forEach { onNodeWithText(it).assertExists() }
        listOf("All", "Saved", "On this computer", "Played lately", "Not copied").forEach { onNodeWithText(it).assertExists() }
        onNodeWithText("PLAYLISTS").performClick(); waitForIdle()
        onNodeWithText("Import a playlist").assertExists()
        onNodeWithText("MUSIC FOLDER").performClick(); waitForIdle()
        onNodeWithText("Pick another folder").assertExists()
    }

    /** Far down the search results, into an album and Back: the results are where you left them. */
    @Test fun backKeepsSearchPlace() = runDesktopComposeUiTest(1280, 800) {
        searchType = com.volvasight.muvyn.data.source.SearchType.ALBUMS
        try {
            setContent { MuvynTheme { App(services(), startOn = Route.Search, initialQuery = "kala") } }
            mainClock.advanceTimeBy(2_000); waitForIdle()
            onNode(hasScrollToIndexAction()).performScrollToIndex(30)
            waitForIdle()
            onNodeWithText("Album 30").performClick()
            mainClock.advanceTimeBy(1_000); waitForIdle()
            onNodeWithText("‹ Search").performClick()
            mainClock.advanceTimeBy(2_000); waitForIdle()
            onNodeWithText("Album 30").assertIsDisplayed()
        } finally { searchType = com.volvasight.muvyn.data.source.SearchType.SONGS }
    }

    /** Clicking the Albums chip after a song search shows albums, not the songs again. */
    @Test fun searchChipSwitchesKind() = runDesktopComposeUiTest(1280, 800) {
        try {
            setContent { MuvynTheme { App(services(), startOn = Route.Search, initialQuery = "kala") } }
            mainClock.advanceTimeBy(2_000); waitForIdle()
            onNodeWithText("Albums").performClick()
            mainClock.advanceTimeBy(2_000); waitForIdle()
            onNodeWithText("Album 1").assertExists()
        } finally { searchType = com.volvasight.muvyn.data.source.SearchType.SONGS }
    }

    @Test fun searchStartsWithRadio() = window(1280, Route.Search) {
        val radio = onNodeWithTag("tile:Radio").fetchSemanticsNode().positionInRoot
        val first = onNodeWithText(MOODS.first().name).fetchSemanticsNode().positionInRoot
        assertTrue("Radio comes first: $radio before $first", radio.y < first.y || (radio.y == first.y && radio.x < first.x))
        assertTrue("under the heading", onNodeWithText("Moods and genres").fetchSemanticsNode().positionInRoot.y < radio.y)
    }

    /** Library's title line holds Play all and Shuffle; a song not yet in the Music folder shows a small folder mark, named by its tooltip. */
    @Test fun libraryTitleRowHoldsPlayAll() = runDesktopComposeUiTest(1280, 800) {
        val s = services()
        kotlinx.coroutines.runBlocking { s.library.db.songs().markSaved("a", "/x/a", null, 1) }
        setContent { MuvynTheme { App(s, startOn = Route.Library()) } }
        mainClock.advanceTimeBy(2_000); waitForIdle()
        val title = onNodeWithText("Library.").fetchSemanticsNode()
        listOf("Play all", "Shuffle").forEach {
            val b = onNodeWithText(it).fetchSemanticsNode()
            assertTrue("$it on the title line", b.positionInRoot.x > title.positionInRoot.x + title.size.width &&
                b.positionInRoot.y < title.positionInRoot.y + title.size.height + 40 && b.positionInRoot.y + b.size.height > title.positionInRoot.y)
        }
        onNodeWithText("not in your Music folder yet", substring = true).assertDoesNotExist()
        // the mark carries the words its tooltip shows (the hover tooltip doesn't open in the test window)
        onNodeWithContentDescription("Not in your Music folder yet").assertExists()
    }
}
