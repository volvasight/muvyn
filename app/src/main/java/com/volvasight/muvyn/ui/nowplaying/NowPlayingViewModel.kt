package com.volvasight.muvyn.ui.nowplaying

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.volvasight.muvyn.data.DownloadRepository
import com.volvasight.muvyn.data.DownloadState
import com.volvasight.muvyn.data.db.SongDao
import com.volvasight.muvyn.player.MusicPlayer
import com.volvasight.muvyn.player.PlayerUiState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.channelFlow
import com.volvasight.muvyn.data.ChordSheet
import com.volvasight.muvyn.data.Lyrics
import com.volvasight.muvyn.data.source.Song
import com.volvasight.muvyn.data.source.isLocal
import com.volvasight.muvyn.data.source.isRadio
import com.volvasight.muvyn.data.LyricsSource

fun saveUi(songId: String, savedIds: Set<String>, download: DownloadState): SaveUi = when {
    songId in savedIds -> SaveUi.Saved
    download is DownloadState.Downloading -> SaveUi.Saving(download.progress)
    download is DownloadState.Waiting -> SaveUi.Saving(0f)
    download is DownloadState.Failed -> SaveUi.Failed
    else -> SaveUi.Unsaved
}

@OptIn(ExperimentalCoroutinesApi::class)
sealed interface LyricsUi {
    data object None : LyricsUi
    data object Loading : LyricsUi
    data object Failed : LyricsUi
    data class Ready(val lyrics: Lyrics) : LyricsUi
}

/** One lyrics lookup's inputs: the song, the song a live station names, the source pick, and whether lyrics were opened / the panel is open. */
private data class LyricsAsk(val song: Song?, val onAir: String?, val pick: String?, val opened: Boolean, val panel: Boolean)

/** Chords for the song playing now. [Off] until the listener turns the Chord toggle on; nothing is looked up before that. */
sealed interface ChordUi {
    data object Off : ChordUi
    data object Loading : ChordUi
    data class Ready(val sheet: ChordSheet) : ChordUi
    data object NotFound : ChordUi
    data object Failed : ChordUi
}

class NowPlayingViewModel(
    val player: MusicPlayer,
    private val downloads: DownloadRepository,
    songs: SongDao,
    private val lyricsSource: LyricsSource? = null,
    private val notes: com.volvasight.muvyn.data.db.SongNoteDao? = null,
    private val now: () -> Long = System::currentTimeMillis,
    /** The lyrics source picked per song id (Settings.lyricsPick). */
    private val picks: StateFlow<Map<String, String>> = MutableStateFlow(emptyMap()),
    /**
     * Finds a chord sheet by title and artist ([com.volvasight.muvyn.data.ChordSource.find] in the app), at the
     * picked provider (a [com.volvasight.muvyn.data.ChordProvider] name; null is the automatic rotation); null
     * when chords aren't wired up (tests, previews), which reads as "not found" rather than an error. Only ever
     * called after the listener turns the Chord toggle on — see [onChordsToggled].
     */
    private val chordFinder: (suspend (title: String, artist: String, provider: String?) -> ChordSheet?)? = null,
    /** The chord provider picked in the chord panel (Settings.chordProvider); changing it looks the song up again. */
    private val chordProvider: StateFlow<String?> = MutableStateFlow(null),
) : ViewModel() {
    val state: StateFlow<PlayerUiState> = player.state

    private val savedIds = songs.observeSaved().map { l -> l.map { it.id }.toSet() }

    val save: StateFlow<SaveUi> = combine(
        player.state.map { it.current?.id }.distinctUntilChanged().flatMapLatest { id -> if (id == null) flowOf(DownloadState.Idle) else downloads.state(id) },
        savedIds, player.state.map { it.current?.id }.distinctUntilChanged(),
    ) { dl, saved, id -> if (id == null) SaveUi.Unsaved else saveUi(id, saved, dl) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, SaveUi.Unsaved)

    private val lyricsRetry = MutableStateFlow(0)

    /**
     * Whether the listener has opened lyrics at least once since this screen's view model was made. Until then no
     * song is looked up online at all — the peek under the title just says "Lyrics" — so merely playing a song never
     * broadcasts it to the lyrics sites (or, once lyrics arrive, to the translator). After the first opening, the
     * song playing now is prefetched as songs change, so the peek line and the next opening are instant; that is the
     * one deliberate exception, and it only ever covers the current song.
     */
    private val lyricsOpened = MutableStateFlow(false)

    /**
     * Lyrics mode was opened: look the current song up (and, from now on, prefetch each song as it starts).
     * Opening it again asks again too — a remembered miss only lasts a little while in the source, so a
     * song that had no lyrics (or a lookup that failed) is retried on reopen instead of never.
     * [again] is false when the caller is about to ask every source itself (the source sheet).
     */
    fun onLyricsOpened(again: Boolean = true) {
        if (lyricsOpened.value) { if (again) lyricsRetry.value++ } else lyricsOpened.value = true
    }

    /**
     * The Poster layout is showing: its whole lower half is lyrics, so showing it
     * is asking for them exactly as opening the lyrics panel is — look the current
     * song up at once, and follow song changes from then on (the flow above).
     * Idempotent on purpose: recompositions and re-entering Poster must not ask
     * again (the source cache would answer, but the ask itself is waste), unlike
     * [onLyricsOpened] where reopening the panel deliberately retries a miss.
     * Kyra, v0.1.57: Poster portrait showed no lyrics until she tapped, because
     * only the Lyrics mode ever called [onLyricsOpened] and Poster is a layout
     * inside Cover mode, not a mode of its own.
     */
    fun onPosterShown() {
        if (!lyricsOpened.value) lyricsOpened.value = true
    }

    /**
     * Whether the lyrics panel itself is open right now. A live station's song is looked up only
     * while it is: radio songs change on their own, and merely leaving the station playing must not
     * broadcast each one to the lyrics sites the way the prefetch after a first opening does for
     * songs the listener picked.
     */
    private val lyricsPanel = MutableStateFlow(false)

    fun onLyricsPanel(open: Boolean) { lyricsPanel.value = open }

    private val pickNow = combine(player.state.map { it.current?.id }.distinctUntilChanged(), picks) { id, all -> id?.let(all::get) }.distinctUntilChanged()
    private var lyricsFor: String? = null

    /**
     * Lyrics for the song playing now: nothing is looked up until lyrics are first opened ([onLyricsOpened]);
     * after that, looked up again when the song changes, after Try again, or when its source pick changes.
     * A file on this phone only reads its own embedded lyrics. A live station is looked up by the song
     * its metadata names ([com.volvasight.muvyn.data.radioSong]), only while the panel is open, and
     * shown plain: the listener tuned in somewhere inside the song, so timed lines would light at a
     * made-up place — scrolling by hand is the honest sync. A station that names no song gets none.
     */
    val lyrics: StateFlow<LyricsUi> = combine(
        player.state.map { it.current to it.onAir }.distinctUntilChanged { a, b -> a.first?.id == b.first?.id && a.second == b.second },
        lyricsRetry, pickNow, lyricsOpened, lyricsPanel,
    ) { (song, onAir), _, pick, opened, panel -> LyricsAsk(song, onAir, pick, opened, panel) }
        .flatMapLatest { (song, onAir, pick, opened, panel) ->
            channelFlow {
                val src = lyricsSource
                val radio = song?.takeIf { it.isRadio }?.let { com.volvasight.muvyn.data.radioSong(onAir) }
                val look = when {
                    song == null || src == null || !opened -> null
                    radio != null -> if (panel) Song("radio-lyrics:${radio.second.lowercase()}|${radio.first.lowercase()}", radio.first, radio.second, 0, null) else null
                    song.isRadio -> null // the station names no song: nothing honest to look up
                    else -> song
                }
                if (src == null || look == null) { lyricsFor = null; send(LyricsUi.None); return@channelFlow }
                // switching source on the same song keeps the old lyrics up until the new ones are there
                if (look.id != lyricsFor) send(LyricsUi.Loading)
                lyricsFor = look.id
                fun ready(found: Lyrics): LyricsUi =
                    LyricsUi.Ready(if (radio != null && found is Lyrics.Timed) Lyrics.Plain(found.lines.map { l -> l.text }, found.from) else found)
                // the first lyrics found show at once; word-sync priority keeps asking in the
                // background and a better answer replaces them when it lands — no more song
                // playing under "looking for lyrics…" (Kyra, 2026-12-21)
                var shownEarly = false
                send(try {
                    src.get(look, if (radio != null) null else pick) { found ->
                        shownEarly = true
                        trySend(ready(found))
                    }?.let(::ready) ?: if (shownEarly) return@channelFlow else LyricsUi.None
                } catch (e: CancellationException) { throw e } catch (e: Exception) {
                    android.util.Log.w("Lyrics", "couldn't load lyrics", e)
                    if (shownEarly) return@channelFlow else LyricsUi.Failed
                })
            }
        }
        .stateIn(viewModelScope, SharingStarted.Eagerly, LyricsUi.None)

    /** One lyrics source in the Lyrics source sheet: [lyrics] is what it has for the song, null when nothing; [checking] until it answers. */
    data class SourceRow(val name: String, val lyrics: Lyrics?, val checking: Boolean)

    private val _sources = MutableStateFlow<List<SourceRow>>(emptyList())
    /** What each lyrics source has for the song playing now, filling in as they answer. Filled by [checkSources]. */
    val sources: StateFlow<List<SourceRow>> = _sources
    private var checking: Job? = null

    /**
     * Asks every source in use for the song playing now, all at once; the sheet fills in as each answers. This is
     * the one deliberate broadcast, and only because the listener opened the source sheet to compare them.
     */
    fun checkSources() {
        onLyricsOpened(again = false) // the source sheet is only reached from inside lyrics, so this counts as opening them
        val song = player.state.value.current?.takeUnless { it.isRadio } ?: return
        val src = lyricsSource ?: return
        checking?.cancel()
        // a file on this phone has the one source: the lyrics embedded in it
        val names = if (song.isLocal) listOf(Lyrics.EMBEDDED) else src.enabledSources()
        _sources.value = names.map { SourceRow(it, null, true) }
        checking = viewModelScope.launch {
            names.forEach { name ->
                launch {
                    val found = try { src.from(song, name) } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
                    _sources.update { rows -> rows.map { if (it.name == name) SourceRow(name, found, false) else it } }
                }
            }
        }
    }

    /** Try again, from lyrics mode or the peek: an explicit ask, so it also counts as opening lyrics. */
    fun retryLyrics() { onLyricsOpened(again = false); lyricsRetry.value++ }

    private val _chords = MutableStateFlow<ChordUi>(ChordUi.Off)
    /** Chords for the song playing now; [ChordUi.Off] while the Chord toggle is off. */
    val chords: StateFlow<ChordUi> = _chords
    private var chordsOn = false
    private var chordJob: Job? = null
    /** The song and provider the current [chords] state (or the lookup in flight) belongs to. */
    private var chordForKey: String? = null
    /** Sheets found this session, by song id and provider, so toggling off/on or returning to a song doesn't ask twice. */
    private val chordCache = mutableMapOf<String, ChordSheet>()

    init {
        // While the toggle is on, each new song is looked up as it starts: turning it on was the listener's
        // explicit ask, and it stays asked until they turn it off. While it is off, songs are never looked up.
        viewModelScope.launch {
            player.state.map { it.current }.distinctUntilChanged { a, b -> a?.id == b?.id }
                .collect { song -> if (chordsOn) loadChords(song) }
        }
        // Picking another provider in the chord panel asks that provider for the song playing now, at once;
        // the first value is just where the pick already stood, not a change.
        var providerSeen = chordProvider.value
        viewModelScope.launch {
            chordProvider.collect { provider ->
                if (provider != providerSeen) {
                    providerSeen = provider
                    if (chordsOn) loadChords(player.state.value.current, force = true)
                }
            }
        }
    }

    /**
     * The Chord toggle in the lyrics panel. Turning it on looks the song playing now up (and, until it is turned
     * off, each song after it); turning it off stops any lookup in flight and goes back to synced lyrics.
     * Safe to call again with the same value — the screen re-says it after turning the phone or reopening the
     * player, and a sheet already found for this song is not fetched again.
     */
    fun onChordsToggled(on: Boolean) {
        if (on == chordsOn) { if (on) loadChords(player.state.value.current); return }
        chordsOn = on
        if (on) loadChords(player.state.value.current)
        else { chordJob?.cancel(); chordJob = null; chordForKey = null; _chords.value = ChordUi.Off }
    }

    /** Try again after [ChordUi.NotFound] or [ChordUi.Failed]: an explicit ask, so it asks the sites again. */
    fun retryChords() { if (chordsOn) loadChords(player.state.value.current, force = true) }

    private fun loadChords(song: Song?, force: Boolean = false) {
        if (song == null) { chordJob?.cancel(); chordForKey = null; _chords.value = ChordUi.NotFound; return }
        val provider = chordProvider.value
        val key = song.id + "|" + (provider ?: "auto")
        // already showing (or fetching) this song's chords from this provider: nothing to do unless asked again
        if (!force && chordForKey == key && _chords.value != ChordUi.Off) return
        chordJob?.cancel()
        chordForKey = key
        // a live station's title is the station, not a song: never looked up
        if (song.isRadio) { _chords.value = ChordUi.NotFound; return }
        // A file on this phone IS looked up, unlike lyrics: the toggle is an explicit ask for this song's
        // chords, the same reasoning as checkSources. Nothing is sent before the toggle is turned on.
        val cached = chordCache[key]
        if (cached != null && !force) { _chords.value = ChordUi.Ready(cached); return }
        val find = chordFinder
        if (find == null) { _chords.value = ChordUi.NotFound; return }
        _chords.value = ChordUi.Loading
        chordJob = viewModelScope.launch {
            var failed = false
            val sheet = try { find(song.title, song.artist, provider) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { android.util.Log.w("Chords", "couldn't load chords", e); failed = true; null }
            // the toggle went off, the song moved on, or another provider was picked while looking: stale
            if (!chordsOn || chordForKey != key || player.state.value.current?.id != song.id) return@launch
            _chords.value = when {
                failed -> ChordUi.Failed
                sheet != null -> { chordCache[key] = sheet; ChordUi.Ready(sheet) }
                else -> { chordCache.remove(key); ChordUi.NotFound }
            }
        }
    }

    /** The listener's note on the song playing now, or null. */
    val note: StateFlow<String?> = player.state.map { it.current?.id }.distinctUntilChanged()
        .flatMapLatest { id -> if (id == null || notes == null) flowOf(null) else notes.observe(id) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** Saves [raw] as [songId]'s note, cleaned ([com.volvasight.muvyn.data.cleanNote]); empty deletes it. */
    fun setNote(songId: String, raw: String) {
        val dao = notes ?: return
        val text = com.volvasight.muvyn.data.cleanNote(raw)
        viewModelScope.launch { if (text.isEmpty()) dao.delete(songId) else dao.put(com.volvasight.muvyn.data.db.SongNoteEntity(songId, text, now())) }
    }

    /** Tapping only starts or retries a save. Removing a saved song lives in the Saved list menu. */
    fun onSave() {
        val song = player.state.value.current ?: return
        if (save.value is SaveUi.Unsaved || save.value is SaveUi.Failed) viewModelScope.launch { downloads.save(song) }
    }
}
