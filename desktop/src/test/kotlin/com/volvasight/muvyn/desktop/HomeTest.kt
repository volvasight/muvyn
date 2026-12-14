@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.volvasight.muvyn.desktop

import androidx.compose.ui.test.*
import androidx.compose.ui.unit.dp
import com.volvasight.muvyn.data.db.ListenEntity
import com.volvasight.muvyn.data.db.toEntity
import com.volvasight.muvyn.data.source.MusicSource
import com.volvasight.muvyn.data.source.ResolvedStream
import com.volvasight.muvyn.data.source.Song
import com.volvasight.muvyn.player.MusicPlayer
import com.volvasight.muvyn.player.PlayerUiState
import com.volvasight.muvyn.player.Trim
import kotlinx.coroutines.flow.MutableStateFlow
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import org.junit.Assert.assertTrue
import org.junit.Test

/** Home's first screen: the song, your rotation at full size with Radio beside it, and Recently played in view. */
class HomeTest {
    private val songs = (1..8).map { Song("s$it", "Song $it", "Artist $it", 200, null) }
    private val source = object : MusicSource {
        override suspend fun search(query: String) = emptyList<Song>()
        override suspend fun resolve(song: Song, low: Boolean) = ResolvedStream("", "", 0, 0)
        override suspend fun related(song: Song) = emptyList<Song>()
    }
    private val player = object : MusicPlayer {
        override val state = MutableStateFlow(PlayerUiState(current = songs[0], queue = songs, currentIndex = 0, isPlaying = true, wantsPlay = true, durationMs = 200_000))
        override val position = MutableStateFlow(30_000L)
        override fun playList(songs: List<Song>, startIndex: Int, from: String?) = Unit
        override fun toggle() = Unit; override fun pause() = Unit; override fun next() = Unit; override fun previous() = Unit
        override fun seekTo(ms: Long) = Unit; override fun cycleShuffle() = Unit; override fun remove(index: Int, id: String) = Unit
        override fun insert(index: Int, song: Song, upcoming: List<Int>?) = Unit; override fun move(from: Int, to: Int) = Unit
        override fun cycleRepeat() = Unit; override fun skipTo(index: Int) = Unit
        override fun setTrim(id: String, trim: Trim?, skip: Boolean) = Unit; override fun listen(atMs: Long, forMs: Long?) = Unit
    }

    private fun services(): Services {
        val dir = java.nio.file.Files.createTempDirectory("muvyn-home").toFile()
        val db = androidx.room.Room.inMemoryDatabaseBuilder<com.volvasight.muvyn.data.db.AppDatabase>(factory = { com.volvasight.muvyn.data.db.AppDatabase_Impl() })
            .setDriver(androidx.sqlite.driver.bundled.BundledSQLiteDriver()).setQueryCoroutineContext(kotlinx.coroutines.Dispatchers.IO).build()
        val lib = Library(db, com.volvasight.muvyn.data.MemoryPrefs(), com.volvasight.muvyn.data.MemoryPrefs(), com.volvasight.muvyn.data.MemoryPrefs(), dir,
            okhttp3.OkHttpClient(), com.volvasight.muvyn.data.StreamResolver(source))
        lib.settings.markFirstLaunchSeen()
        kotlinx.coroutines.runBlocking {
            songs.forEachIndexed { i, s -> db.songs().upsert(s.toEntity()); db.history().record(s.id, 100L + i) }
            val now = System.currentTimeMillis()
            songs.forEachIndexed { i, s -> db.listens().insert(ListenEntity(now - i * 3_600_000L, s.id, 180)) }
        }
        return Services(kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO), source, lib, player, setVolume = {})
    }

    @Test fun rotationCardKeepsItsParts() = runDesktopComposeUiTest(1280, 800) {
        setContent { MuvynTheme { App(services()) } }
        mainClock.advanceTimeBy(2_000); waitForIdle()
        listOf("YOUR ROTATION · THIS WEEK", "See your rotation ›", "Muvyn Wrapped ›", "min", "Radio", "Live stations and nonstop music", "Open ›").forEach { onNodeWithText(it).assertExists() }
        onNodeWithText("listener.", substring = true).assertExists()
        onNodeWithText("Most around", substring = true).assertExists()
        onNodeWithTag("today", useUnmergedTree = true).assertExists()
        // full size: the ring never shrinks below the mockup's
        val ring = onNodeWithTag("rotation-ring", useUnmergedTree = true).fetchSemanticsNode().size
        assertTrue("ring ${ring.width} px", ring.width >= 190)
        // Radio stands beside the rotation, not under it
        val radio = onNodeWithText("Radio", useUnmergedTree = true).fetchSemanticsNode().positionInRoot
        val rotation = onNodeWithText("See your rotation ›", useUnmergedTree = true).fetchSemanticsNode().positionInRoot
        assertTrue("Radio $radio right of $rotation", radio.x > rotation.x)
        // the first screen leads on: Recently played and the top of its covers above the player bar (its top is at 696)
        val recent = onNodeWithText("Recently played").fetchSemanticsNode()
        assertTrue("Recently played ends at ${recent.positionInRoot.y + recent.size.height}", recent.positionInRoot.y + recent.size.height + 24 < 696)
    }

    /** In the light theme Shuffle and Save are white frosted pills with dark text; the dark theme keeps its dark glass. */
    @Test fun lightThemeFrostIsWhite() {
        fun fill(dark: Boolean): Float {
            Palette.dark = dark
            var lum = 0f
            try {
                runDesktopComposeUiTest(300, 100) {
                    setContent { MuvynTheme { androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.background(androidx.compose.ui.graphics.Color(0xFF808080)).padding(10.dp)) {
                        androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.testTag("pill")) { Pill("Shuffle", Icons.Shuffle, glass = true) {} } } } }
                    waitForIdle()
                    val px = onNodeWithTag("pill").captureToImage().toPixelMap().let { it[8, it.height / 2] }
                    lum = (px.red + px.green + px.blue) / 3
                }
            } finally { Palette.dark = true }
            return lum
        }
        assertTrue("light theme pill fill", fill(false) > 0.85f)
        assertTrue("dark theme pill fill", fill(true) < 0.45f)
    }

    /** At 850 by 700 the rotation card's links can scroll clear of the player bar: pages end with the bar's room. */
    @Test fun rotationLinksScrollClearOfTheBar() = runDesktopComposeUiTest(850, 700) {
        setContent { MuvynTheme { App(services()) } }
        mainClock.advanceTimeBy(2_000); waitForIdle()
        val bar = onNodeWithTag("player-bar").fetchSemanticsNode().positionInRoot.y
        fun link() = onNodeWithText("See your rotation ›", useUnmergedTree = true).fetchSemanticsNode().let { it.positionInRoot.y to it.positionInRoot.y + it.size.height }
        val dy = link().second - (bar - 16)
        if (dy > 0) onAllNodes(hasScrollToIndexAction()).onFirst().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.ScrollBy) { it(0f, dy) }
        mainClock.advanceTimeBy(500); waitForIdle()
        val (top, bottom) = link()
        assertTrue("link at $top..$bottom, bar at $bar", bottom <= bar - 8 && top >= TOP_BAR.value)
    }
}
