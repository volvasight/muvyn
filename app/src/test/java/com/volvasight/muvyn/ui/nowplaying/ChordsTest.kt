package com.volvasight.muvyn.ui.nowplaying

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.volvasight.muvyn.data.ChordLine
import com.volvasight.muvyn.data.ChordLineKind
import com.volvasight.muvyn.data.ChordSegment
import com.volvasight.muvyn.data.ChordSheet
import com.volvasight.muvyn.data.DownloadRepository
import com.volvasight.muvyn.data.EasyChordVersion
import com.volvasight.muvyn.data.FakeMusicSource
import com.volvasight.muvyn.data.LyricLine
import com.volvasight.muvyn.data.Lyrics
import com.volvasight.muvyn.data.StreamResolver
import com.volvasight.muvyn.data.db.AppDatabase
import com.volvasight.muvyn.data.source.Song
import com.volvasight.muvyn.player.MusicPlayer
import com.volvasight.muvyn.player.PlayerUiState
import com.volvasight.muvyn.player.Trim
import com.volvasight.muvyn.ui.theme.MusicTheme
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private class ChordFakePlayer(song: Song) : MusicPlayer {
    override val state = MutableStateFlow(PlayerUiState(current = song))
    override val position: StateFlow<Long> = MutableStateFlow(0L)
    fun play(song: Song) { state.value = PlayerUiState(current = song) }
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

private fun sheetFor(title: String) = ChordSheet(
    sourceName = "TestChords", sourceUrl = "https://example.com/$title", tonality = "Am",
    lines = listOf(
        ChordLine(ChordLineKind.SECTION, listOf(ChordSegment(null, "[Intro]"))),
        ChordLine(ChordLineKind.LYRIC, listOf(ChordSegment("Am", "When the "), ChordSegment("G", "night falls"))),
        ChordLine(ChordLineKind.PLAIN, listOf(ChordSegment(null, "a plain line"))),
    ),
)

/**
 * Chords are private until asked for, like lyrics: nothing is looked up while the toggle is off, turning it on
 * looks the playing song up and follows song changes until it is turned off, and a sheet already found is not
 * fetched again. Radio is never looked up; a file on this phone is, because the toggle is an explicit ask.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ChordsViewModelTest {
    private lateinit var db: AppDatabase
    private lateinit var dir: File
    private val asked = mutableListOf<Pair<String, String>>()
    private var answer: (String, String) -> ChordSheet? = { title, _ -> sheetFor(title) }
    private val one = Song("songone1", "Title One", "Artist", 200, null)
    private val two = Song("songtwo2", "Title Two", "Artist", 200, null)

    @Before fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), AppDatabase::class.java)
            .allowMainThreadQueries().build()
        dir = java.nio.file.Files.createTempDirectory("chords").toFile()
    }

    @After fun tearDown() { Dispatchers.resetMain(); db.close(); dir.deleteRecursively() }

    private val provider = MutableStateFlow<String?>(null)
    private val askedProviders = mutableListOf<String?>()

    private fun viewModel(player: ChordFakePlayer): NowPlayingViewModel {
        val downloads = DownloadRepository(dir, OkHttpClient(), StreamResolver(FakeMusicSource()), db.songs())
        return NowPlayingViewModel(player, downloads, db.songs(), chordFinder = { title, artist, picked ->
            asked += title to artist
            askedProviders += picked
            answer(title, artist)
        }, chordProvider = provider)
    }

    private fun awaitReady(vm: NowPlayingViewModel, title: String) {
        runBlocking {
            withTimeout(10_000) {
                vm.chords.first { it is ChordUi.Ready && it.sheet.sourceUrl.endsWith(title) }
            }
        }
    }

    @Test fun nothingIsLookedUpUntilTheToggleIsOnThenSongsFollowUntilItIsOff() {
        val player = ChordFakePlayer(one)
        val vm = viewModel(player)
        // songs playing and changing with the toggle off: no lookup at all
        player.play(two)
        assertEquals(emptyList<Pair<String, String>>(), asked)
        assertEquals(ChordUi.Off, vm.chords.value)
        // turning it on looks the song playing now up
        vm.onChordsToggled(true)
        awaitReady(vm, "Title Two")
        assertEquals(listOf("Title Two" to "Artist"), asked)
        // while it stays on, the next song is looked up as it starts
        player.play(one)
        awaitReady(vm, "Title One")
        assertEquals(2, asked.size)
        // turning it off goes back to lyrics and stops following songs
        vm.onChordsToggled(false)
        assertEquals(ChordUi.Off, vm.chords.value)
        player.play(two)
        assertEquals(2, asked.size)
        // turning it back on for a song already found shows the kept sheet, no second lookup
        vm.onChordsToggled(true)
        awaitReady(vm, "Title Two")
        assertEquals(2, asked.size)
    }

    @Test fun pickingAnotherProviderAsksThatProviderAgain() {
        val vm = viewModel(ChordFakePlayer(one))
        vm.onChordsToggled(true)
        awaitReady(vm, "Title One")
        assertEquals(listOf<String?>(null), askedProviders)
        // picking a provider looks the song up again at that provider, and back to Automatic asks again
        provider.value = "KOMPILASI_CHORD"
        runBlocking { withTimeout(10_000) { vm.chords.first { it is ChordUi.Ready } } }
        assertEquals(listOf(null, "KOMPILASI_CHORD"), askedProviders)
        provider.value = null
        runBlocking { withTimeout(10_000) { vm.chords.first { it is ChordUi.Ready } } }
        assertEquals(listOf(null, "KOMPILASI_CHORD", null), askedProviders)
        // with the toggle off a provider change looks nothing up
        vm.onChordsToggled(false)
        provider.value = "CHORD_YES"
        assertEquals(3, askedProviders.size)
    }

    @Test fun radioIsNeverLookedUpButALocalFileIs() {
        val player = ChordFakePlayer(Song("radio:9", "Some Station", "", 0, null))
        val vm = viewModel(player)
        vm.onChordsToggled(true)
        assertEquals(ChordUi.NotFound, vm.chords.value)
        assertTrue(asked.isEmpty())
        // a file on this phone is looked up: the toggle is the listener explicitly asking for its chords
        player.play(Song("local:42", "Title One", "Artist", 200, null))
        awaitReady(vm, "Title One")
        assertEquals(listOf("Title One" to "Artist"), asked)
    }

    @Test fun notFoundAndFailedCanBeRetried() {
        val player = ChordFakePlayer(one)
        val vm = viewModel(player)
        answer = { _, _ -> null }
        vm.onChordsToggled(true)
        runBlocking { withTimeout(10_000) { vm.chords.first { it == ChordUi.NotFound } } }
        answer = { _, _ -> throw RuntimeException("offline") }
        vm.retryChords()
        runBlocking { withTimeout(10_000) { vm.chords.first { it == ChordUi.Failed } } }
        answer = { title, _ -> sheetFor(title) }
        vm.retryChords()
        awaitReady(vm, "Title One")
        assertEquals(3, asked.size)
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ChordSheetViewTest {
    @get:Rule val compose = createComposeRule()

    @Test fun theSheetShowsSectionsChordsOverWordsAndPlainLines() {
        compose.setContent {
            MusicTheme {
                ChordSheetView(ChordUi.Ready(sheetFor("Title One")), transpose = 0, title = "Title One", artist = "Artist", onRetry = {})
            }
        }
        compose.onNodeWithText("[Intro]").assertIsDisplayed()
        compose.onNodeWithText("Am").assertIsDisplayed()
        compose.onNodeWithText("G").assertIsDisplayed()
        // each word is its own column under its chord, its trailing space held as a non-breaking space
        compose.onNodeWithText("When\u00A0").assertIsDisplayed()
        compose.onNodeWithText("the\u00A0").assertIsDisplayed()
        compose.onNodeWithText("night\u00A0").assertIsDisplayed()
        compose.onNodeWithText("falls").assertIsDisplayed()
        compose.onNodeWithText("a plain line").assertIsDisplayed()
    }

    @Test fun notFoundOffersTryAgainAndTheToggleReportsItsSwitch() {
        var retries = 0
        var toggled: Boolean? = null
        compose.setContent {
            MusicTheme {
                androidx.compose.foundation.layout.Column {
                    ChordToggle(on = false) { toggled = it }
                    ChordSheetView(ChordUi.NotFound, transpose = 0, title = "Title One", artist = "Artist", onRetry = { retries++ })
                }
            }
        }
        compose.onNodeWithText("No chords found for this song.").assertIsDisplayed()
        compose.onNodeWithText("Search the web").assertIsDisplayed()
        compose.onNodeWithText("Try again").performClick()
        assertEquals(1, retries)
        compose.onNodeWithContentDescription("Chords").performClick()
        assertEquals(true, toggled)
    }

    // with lyrics, the chords ride over the synced lines instead of replacing them: each chord over the word it
    // changes on, transposed along; a line without chords stays the plain synced line
    @Test fun chordsRideOverTheSyncedLinesTransposed() {
        compose.setContent {
            MusicTheme {
                LyricsLines(
                    PlayerUiState(current = Song("songone1", "Title One", "Artist", 200, null)), { 0L },
                    Lyrics.Timed(listOf(LyricLine(0, "When the night falls"), LyricLine(5_000, "second line"))), {},
                    translate = false,
                    chordLines = listOf(
                        listOf(ChordSegment("Am", "When the "), ChordSegment("G", "night falls")),
                        listOf(ChordSegment(null, "second line")),
                    ),
                    chordTranspose = 2,
                )
            }
        }
        compose.onNodeWithText("When\u00A0").assertIsDisplayed()
        compose.onNodeWithText("night\u00A0").assertIsDisplayed()
        // Am and G up two semitones, each over its own word
        compose.onNodeWithText("Bm").assertIsDisplayed()
        compose.onNodeWithText("A").assertIsDisplayed()
        compose.onNodeWithText("Am").assertDoesNotExist()
        compose.onNodeWithText("second line").assertIsDisplayed()
    }

    @Test fun chordsRideOverPlainLinesToo() {
        compose.setContent {
            MusicTheme {
                LyricsLines(
                    PlayerUiState(current = Song("songone1", "Title One", "Artist", 200, null)), { 0L },
                    Lyrics.Plain(listOf("plain words here", "again now")), {},
                    translate = false,
                    chordLines = listOf(
                        listOf(ChordSegment("C", "plain "), ChordSegment("F", "words here")),
                        // an opening chord on its own, then the line's first chord
                        listOf(ChordSegment("G", ""), ChordSegment("Am", "again now")),
                    ),
                )
            }
        }
        compose.onNodeWithText("C").assertIsDisplayed()
        compose.onNodeWithText("F").assertIsDisplayed()
        compose.onNodeWithText("plain\u00A0").assertIsDisplayed()
        compose.onNodeWithText("words\u00A0").assertIsDisplayed()
        compose.onNodeWithText("G").assertIsDisplayed()
        compose.onNodeWithText("Am").assertIsDisplayed()
        compose.onNodeWithText("again\u00A0").assertIsDisplayed()
        compose.onNodeWithText("now").assertIsDisplayed()
    }

    // while the sheet is still being looked up, or none was found, the synced lyrics stay and the status (with
    // try again and a web search) sits in the controls row, where the toggle can always be turned back off
    @Test fun controlsRowShowsTheStatusUntilASheetIsFound() {
        var retries = 0
        var toggled: Boolean? = null
        var chords by mutableStateOf<ChordUi>(ChordUi.Loading)
        compose.setContent {
            MusicTheme {
                ChordControlsRow(chords, transpose = 0, onTranspose = {}, onToggle = { toggled = it }, title = "Title One", artist = "Artist", onRetry = { retries++ })
            }
        }
        compose.onNodeWithText("Looking for chords…").assertIsDisplayed()
        compose.runOnIdle { chords = ChordUi.NotFound }
        compose.onNodeWithText("No chords found").assertIsDisplayed()
        compose.onNodeWithText("Search the web").assertIsDisplayed()
        compose.onNodeWithText("Try again").performClick()
        assertEquals(1, retries)
        compose.onNodeWithContentDescription("Chords").performClick()
        assertEquals(false, toggled)
    }

    // the source pill opens the provider pick: Automatic, or one site alone, reported by its enum name
    @Test fun controlsRowPicksTheChordProvider() {
        var picked: String? = "unset"
        compose.setContent {
            MusicTheme {
                ChordControlsRow(
                    ChordUi.NotFound, transpose = 0, onTranspose = {}, onToggle = {},
                    title = "Title One", artist = "Artist", provider = null, onProvider = { picked = it },
                )
            }
        }
        compose.onNodeWithText("Source: Automatic").performClick()
        compose.onNodeWithText("Chord source").assertIsDisplayed()
        compose.onNodeWithText("KompilasiChord").performScrollTo().performClick()
        assertEquals("KOMPILASI_CHORD", picked)
    }

    @Test fun aSheetThatWillNotMatchSaysSoAndOffersItsSource() {
        compose.setContent { MusicTheme { ChordUnpairedView(sheetFor("Title One")) } }
        compose.onNodeWithText("These chords couldn't be matched to the synced lyrics.").assertIsDisplayed()
        compose.onNodeWithText("Open on TestChords").assertIsDisplayed()
    }

    // the version pill names the easy shapes' capo and the key that sounds, and Mudah/Asli switches between them
    @Test fun controlsRowShowsTheEasyVersionPillAndChoice() {
        var easyChosen: Boolean? = null
        val sheet = ChordSheet(
            "TestChords", "https://example.com/song", "D",
            listOf(ChordLine(ChordLineKind.LYRIC, listOf(ChordSegment("D", "words")))),
        )
        compose.setContent {
            MusicTheme {
                ChordControlsRow(
                    ChordUi.Ready(sheet), transpose = 0, onTranspose = {}, onToggle = {},
                    easy = EasyChordVersion(capo = 2, shapeShift = -2, score = 10, originalScore = 20, easier = true),
                    easySelected = true, onEasySelected = { easyChosen = it },
                )
            }
        }
        compose.onNodeWithText("Versi mudah · Capo 2 · Kunci dasar: D").assertIsDisplayed()
        compose.onNodeWithContentDescription("Versi Asli").performClick()
        assertEquals(false, easyChosen)
    }

    // tapping a chord opens its fingering diagram
    @Test fun tappingAChordShowsItsDiagram() {
        compose.setContent {
            MusicTheme {
                ChordSheetView(ChordUi.Ready(sheetFor("Title One")), transpose = 0, title = "Title One", artist = "Artist", onRetry = {})
            }
        }
        compose.onNodeWithContentDescription("Diagram chord Am").performClick()
        compose.onNodeWithContentDescription("Diagram gitar Am: x02210").assertIsDisplayed()
        compose.onNodeWithText("Tutup").performClick()
        compose.onNodeWithContentDescription("Diagram gitar Am: x02210").assertDoesNotExist()
    }
}
