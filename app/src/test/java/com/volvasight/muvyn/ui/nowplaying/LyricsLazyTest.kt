package com.volvasight.muvyn.ui.nowplaying

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.volvasight.muvyn.data.DownloadRepository
import com.volvasight.muvyn.data.FakeMusicSource
import com.volvasight.muvyn.data.LyricLine
import com.volvasight.muvyn.data.Lyrics
import com.volvasight.muvyn.data.LyricsSource
import com.volvasight.muvyn.data.StreamResolver
import com.volvasight.muvyn.data.db.AppDatabase
import com.volvasight.muvyn.data.source.Song
import com.volvasight.muvyn.data.testSong
import com.volvasight.muvyn.player.MusicPlayer
import com.volvasight.muvyn.player.PlayerUiState
import com.volvasight.muvyn.player.Trim
import com.volvasight.muvyn.ui.theme.MusicTheme
import java.io.File
import java.util.Collections
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private class FakePlayer(song: Song) : MusicPlayer {
    override val state = MutableStateFlow(PlayerUiState(current = song))
    override val position: StateFlow<Long> = MutableStateFlow(0L)
    fun play(song: Song) { state.value = PlayerUiState(current = song) }
    fun onAir(song: Song, named: String?) { state.value = PlayerUiState(current = song, onAir = named) }
    override fun playList(songs: List<Song>, startIndex: Int, from: String?) {}
    override fun toggle() {}
    override fun pause() {}
    override fun next() {}
    override fun previous() {}
    override fun seekTo(ms: Long) {}
    override fun cycleShuffle() {}
    override fun remove(index: Int, id: String) {}
    override fun insert(index: Int, song: Song, upcoming: List<Int>?) {}
    override fun move(from: Int, to: Int) {}
    override fun cycleRepeat() {}
    override fun skipTo(index: Int) {}
    override fun setTrim(id: String, trim: Trim?, skip: Boolean) {}
    override fun listen(atMs: Long, forMs: Long?) {}
}

/**
 * Lyrics are private until asked for: no site is contacted while songs merely play, opening lyrics looks the
 * current song up and prefetches the ones after it, and a file on this phone is never looked up online.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LyricsLazyTest {
    private lateinit var db: AppDatabase
    private lateinit var dir: File
    private val asked: MutableList<String> = Collections.synchronizedList(mutableListOf())
    private val one = Song("songone1", "Title One", "Artist", 200, null)
    private val two = Song("songtwo2", "Title Two", "Artist", 200, null)

    @Before fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), AppDatabase::class.java)
            .allowMainThreadQueries().build()
        dir = java.nio.file.Files.createTempDirectory("lyricslazy").toFile()
    }

    @After fun tearDown() { Dispatchers.resetMain(); db.close(); dir.deleteRecursively() }

    /** Only LRCLIB has the song (every earlier tier says no); every request's host is counted. */
    private fun viewModel(player: FakePlayer): NowPlayingViewModel {
        val client = OkHttpClient.Builder().addInterceptor { c ->
            asked += c.request().url.host
            val url = c.request().url
            val ok = url.host == "lrclib.net" && url.encodedPath.endsWith("/get")
            // radio has no length, so LRCLIB is asked by search instead of exact
            val search = url.host == "lrclib.net" && url.encodedPath.endsWith("/search")
            val entry = JSONObject().put("duration", 200.0)
                .put("trackName", url.queryParameter("track_name"))
                .put("artistName", url.queryParameter("artist_name"))
                .put("syncedLyrics", "[00:01.00] line of ${url.queryParameter("track_name")}")
                .put("plainLyrics", JSONObject.NULL)
            Response.Builder().request(c.request()).protocol(Protocol.HTTP_1_1).code(if (ok || search) 200 else 404).message("x")
                .body((if (search) org.json.JSONArray().put(entry).toString() else if (ok) entry.toString() else "").toResponseBody()).build()
        }.build()
        val downloads = DownloadRepository(dir, OkHttpClient(), StreamResolver(FakeMusicSource()), db.songs())
        return NowPlayingViewModel(player, downloads, db.songs(), LyricsSource(client))
    }

    private fun awaitLine(vm: NowPlayingViewModel, text: String) = runBlocking {
        withTimeout(10_000) {
            vm.lyrics.first { it is LyricsUi.Ready && (it.lyrics as Lyrics.Timed).lines.first().text == text }
        }
    }

    @Test fun nothingIsLookedUpUntilLyricsAreOpenedThenSongsPrefetchAndLocalFilesNeverDo() {
        val player = FakePlayer(one)
        val vm = viewModel(player)
        // songs playing and changing, lyrics never opened: no site is contacted
        Thread.sleep(400)
        player.play(two)
        Thread.sleep(400)
        assertEquals(emptyList<String>(), synchronized(asked) { asked.toList() })
        assertEquals(LyricsUi.None, vm.lyrics.value)
        // opening lyrics looks the current song up
        vm.onLyricsOpened()
        awaitLine(vm, "line of Title Two")
        assertTrue(asked.isNotEmpty())
        // after that first opening, the next song is prefetched as it starts
        player.play(one)
        awaitLine(vm, "line of Title One")
        // a file on this phone is never broadcast, even now
        val before = asked.size
        player.play(Song("local:42", "Title One", "Artist", 200, null))
        runBlocking { withTimeout(10_000) { vm.lyrics.first { it == LyricsUi.None } } }
        Thread.sleep(400)
        assertEquals(before, asked.size)
    }

    @Test fun posterShownLooksLyricsUpAtOnceFollowsSongsAndNeverAsksTwice() {
        val player = FakePlayer(one)
        val vm = viewModel(player)
        // Poster portrait before any tap: showing it is the ask (Kyra, v0.1.57:
        // no lyrics until she tapped, because only Lyrics mode triggered lookup)
        vm.onPosterShown()
        awaitLine(vm, "line of Title One")
        assertTrue(asked.isNotEmpty())
        // recompositions and re-entering Poster ask nothing again
        val before = asked.size
        vm.onPosterShown()
        vm.onPosterShown()
        Thread.sleep(400)
        assertEquals(before, asked.size)
        // a song change while already in Poster is followed at once
        player.play(two)
        awaitLine(vm, "line of Title Two")
    }

    @Test fun radioLyricsOnlyWhileThePanelIsOpenAndPlain() {
        val station = Song("radio:hits", "Hits FM", "", 0, null, streamUrl = "https://example.com/live.mp3")
        val player = FakePlayer(station)
        val vm = viewModel(player)
        // the station names its song, lyrics were opened before, but the panel is closed:
        // radio songs change on their own, so nothing is broadcast
        vm.onLyricsOpened()
        player.onAir(station, "Artist - Title One")
        Thread.sleep(400)
        assertEquals(emptyList<String>(), synchronized(asked) { asked.toList() })
        assertEquals(LyricsUi.None, vm.lyrics.value)
        // panel open: looked up by the named song, shown plain — a live song is joined in the
        // middle, so timed lines would light at a made-up place
        vm.onLyricsPanel(true)
        runBlocking {
            withTimeout(10_000) {
                vm.lyrics.first { (it as? LyricsUi.Ready)?.lyrics == Lyrics.Plain(listOf("line of Title One"), Lyrics.LRCLIB) }
            }
        }
        // the metadata moves to the next song: the lyrics follow
        player.onAir(station, "Artist – Title Two")
        runBlocking {
            withTimeout(10_000) {
                vm.lyrics.first { (it as? LyricsUi.Ready)?.lyrics == Lyrics.Plain(listOf("line of Title Two"), Lyrics.LRCLIB) }
            }
        }
        // the station stops naming its song: honestly none
        player.onAir(station, null)
        runBlocking { withTimeout(10_000) { vm.lyrics.first { it == LyricsUi.None } } }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LyricsTranslationResetTest {
    @get:Rule val compose = createComposeRule()

    @Test fun aNewSongDoesNotWearThePreviousSongsTranslation() {
        var lyrics by mutableStateOf<Lyrics>(Lyrics.Timed(listOf(LyricLine(0, "hello line"))))
        compose.setContent {
            MusicTheme {
                LyricsLines(
                    PlayerUiState(current = testSong), { 0L }, lyrics, {},
                    translate = true,
                    // the first song translates at once; the second's translation never arrives in this test
                    translateLines = { lines -> if ("hello line" in lines) listOf("halo terjemahan") else { delay(60_000); null } },
                )
            }
        }
        compose.onNodeWithText("halo terjemahan").assertIsDisplayed()
        compose.runOnIdle { lyrics = Lyrics.Timed(listOf(LyricLine(0, "other line"))) }
        compose.onNodeWithText("halo terjemahan").assertDoesNotExist()
        compose.onNodeWithText("other line").assertIsDisplayed()
    }
}
