@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.volvasight.muvyn.desktop

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.ClipboardManager
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.test.*
import androidx.compose.ui.text.AnnotatedString
import com.volvasight.muvyn.data.PlaylistLink
import com.volvasight.muvyn.data.ShareText
import com.volvasight.muvyn.data.source.MusicSource
import com.volvasight.muvyn.data.source.ResolvedStream
import com.volvasight.muvyn.data.source.Song
import com.volvasight.muvyn.player.MusicPlayer
import com.volvasight.muvyn.player.PlayerUiState
import com.volvasight.muvyn.player.Trim
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class PlaylistLinkDesktopTest {
    private val source = object : MusicSource {
        override suspend fun search(query: String) = emptyList<Song>()
        override suspend fun resolve(song: Song, low: Boolean) = ResolvedStream("", "", 0, 0)
        override suspend fun related(song: Song) = emptyList<Song>()
    }
    private val player = object : MusicPlayer {
        override val state = MutableStateFlow(PlayerUiState())
        override val position = MutableStateFlow(0L)
        override fun playList(songs: List<Song>, startIndex: Int, from: String?) = Unit
        override fun toggle() = Unit; override fun pause() = Unit; override fun next() = Unit; override fun previous() = Unit
        override fun seekTo(ms: Long) = Unit; override fun cycleShuffle() = Unit; override fun remove(index: Int, id: String) = Unit
        override fun insert(index: Int, song: Song, upcoming: List<Int>?) = Unit; override fun move(from: Int, to: Int) = Unit
        override fun cycleRepeat() = Unit; override fun skipTo(index: Int) = Unit
        override fun setTrim(id: String, trim: Trim?, skip: Boolean) = Unit; override fun listen(atMs: Long, forMs: Long?) = Unit
    }
    private val songs = listOf(Song("aaaaaaaaaaa", "One", "Me", 0, null), Song("bbbbbbbbbbb", "Two", "You", 0, null))

    private fun services(make: suspend (String, List<Song>) -> PlaylistLink.Made = { _, _ -> error("unused") }, open: suspend (String) -> ShareText.Shared? = { null }): Services {
        val dir = java.nio.file.Files.createTempDirectory("muvyn-link").toFile()
        val db = androidx.room.Room.inMemoryDatabaseBuilder<com.volvasight.muvyn.data.db.AppDatabase>(factory = { com.volvasight.muvyn.data.db.AppDatabase_Impl() })
            .setDriver(androidx.sqlite.driver.bundled.BundledSQLiteDriver()).setQueryCoroutineContext(kotlinx.coroutines.Dispatchers.IO).build()
        val lib = Library(db, com.volvasight.muvyn.data.MemoryPrefs(), com.volvasight.muvyn.data.MemoryPrefs(), com.volvasight.muvyn.data.MemoryPrefs(), dir,
            okhttp3.OkHttpClient(), com.volvasight.muvyn.data.StreamResolver(source))
        return Services(kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO), source, lib, player, setVolume = {}, linkMake = make, linkOpen = open)
    }

    private class FakeClipboard : ClipboardManager {
        var text: String? = null
        override fun getText() = text?.let(::AnnotatedString)
        override fun setText(annotatedString: AnnotatedString) { text = annotatedString.text }
    }

    private fun share(s: Services, clip: FakeClipboard, test: ComposeUiTest.() -> Unit) = runDesktopComposeUiTest(1100, 900) {
        setContent { MuvynTheme { CompositionLocalProvider(LocalClipboardManager provides clip) { ShareDialog(s) {} } } }
        test()
    }

    @Test fun copyLinkMakesTheLinkAndCopiesTheMessage() {
        val made = PlaylistLink.Made("https://muvyn.volvasight.workers.dev/x7Kq2ab", 0)
        val s = services(make = { _, _ -> made }).also { it.sharing = ShareTarget.of("Chill", songs) }
        val clip = FakeClipboard()
        share(s, clip) {
            onNodeWithText("Copy link").performClick()
            waitUntil(timeoutMillis = 5_000) { onAllNodesWithText("Copied").fetchSemanticsNodes().isNotEmpty() }
            assertEquals(PlaylistLink.message("Chill", 2, made), clip.text)
        }
    }

    @Test fun aFailedLinkShowsTheFailureCopyAndCopiesNothing() {
        val s = services(make = { _, _ -> throw IOException("down") }).also { it.sharing = ShareTarget.of("Chill", songs) }
        val clip = FakeClipboard()
        share(s, clip) {
            onNodeWithText("Copy link").performClick()
            waitUntil(timeoutMillis = 5_000) { onAllNodesWithText("Couldn't make the link. Check your connection, then try again.").fetchSemanticsNodes().isNotEmpty() }
            assertEquals(null, clip.text)
        }
    }

    private fun bring(s: Services, link: String, opened: (Long) -> Unit = {}, test: ComposeUiTest.() -> Unit) = runDesktopComposeUiTest(1100, 900) {
        s.importer.open()
        setContent { MuvynTheme { ImportDialog(s, opened) } }
        onNodeWithText("Paste a link from Spotify, YouTube or MUVYN.").assertExists()
        onNode(hasSetTextAction()).performTextInput(link)
        onNodeWithText("Open the playlist").performClick()
        test()
    }

    @Test fun aMuvynLinkSavesAPlaylistWithFreeNameAndGoesToIt() {
        val s = services(open = { ShareText.Shared("Chill", songs, 0) })
        runBlocking { s.library.db.playlists().create("Chill") }
        var id = -1L
        bring(s, "https://muvyn.volvasight.workers.dev/x7Kq2ab", { id = it }) {
            waitUntil(timeoutMillis = 5_000) { id != -1L }
            val lists = runBlocking { s.library.db.playlists().observePlaylists().first() }
            assertEquals(listOf("Chill", ShareText.freeName("Chill", listOf("Chill"))).sorted(), lists.map { it.name }.sorted())
            assertEquals(listOf("aaaaaaaaaaa", "bbbbbbbbbbb"), runBlocking { s.library.db.playlists().observeSongs(id).first() }.map { it.id })
        }
    }

    @Test fun anUnknownCodeShowsCouldntOpen() {
        val s = services(open = { null })
        bring(s, "https://muvyn.volvasight.workers.dev/x7Kq2ab") {
            waitUntil(timeoutMillis = 5_000) { onAllNodesWithText("Couldn't open that playlist.").fetchSemanticsNodes().isNotEmpty() }
            assertTrue(onAllNodesWithText("Opening the playlist…").fetchSemanticsNodes().isEmpty())
        }
    }
}
