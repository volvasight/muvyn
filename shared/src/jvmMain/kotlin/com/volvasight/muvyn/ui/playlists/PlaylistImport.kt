package com.volvasight.muvyn.ui.playlists

import com.volvasight.muvyn.data.SpotifyImport
import com.volvasight.muvyn.data.SpotifyPlaylist
import com.volvasight.muvyn.data.SpotifyTrack
import com.volvasight.muvyn.data.YouTubeImport
import com.volvasight.muvyn.data.YouTubePlaylist
import com.volvasight.muvyn.data.db.PlaylistDao
import com.volvasight.muvyn.data.db.SongDao
import com.volvasight.muvyn.data.db.toEntity
import com.volvasight.muvyn.data.source.MusicSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.schabi.newpipe.extractor.exceptions.ContentNotAvailableException

sealed interface ImportState {
    data object Closed : ImportState
    data class Input(val error: String? = null) : ImportState
    data object Opening : ImportState
    /** [recent] newest first; a null `found` is the song being looked up now. */
    data class Running(val name: String, val done: Int, val total: Int, val secondsLeft: Long?, val recent: List<Pair<SpotifyTrack, Boolean?>>) : ImportState
    /** [note]: what a YouTube import left out, if anything. */
    data class Done(val playlistId: Long, val name: String, val added: Int, val total: Int, val missing: List<SpotifyTrack>, val note: String? = null) : ImportState
    data class Failed(val message: String) : ImportState
}

/** A link [ImportViewModel.start] takes: a Spotify or YouTube playlist. */
fun isPlaylistLink(text: String) = YouTubeImport.playlistUrl(text) != null || SpotifyImport.playlistId(text) != null

/** Spotify or YouTube link in, playlist out. Lives as long as [scope], so switching pages does not stop it. */
class PlaylistImport(
    private val scope: CoroutineScope,
    private val fetch: suspend (String) -> SpotifyPlaylist,
    private val source: MusicSource,
    private val playlists: PlaylistDao,
    private val songs: SongDao,
    private val fetchYouTube: suspend (String) -> YouTubePlaylist = YouTubeImport::fetch,
) {
    private val _state = MutableStateFlow<ImportState>(ImportState.Closed)
    val state: StateFlow<ImportState> = _state
    private var job: Job? = null
    private var importing: Long? = null
    // bumped whenever an import is started, closed or cancelled, so a job that finishes late
    // (after its sheet was closed, or a new import began) can neither overwrite the state nor
    // clear the new import's [importing] id
    private var generation = 0
    // the generation [cancel] asked to throw away, even if its playlist is only created after the tap
    private var discardGeneration = -1

    fun open() { if (_state.value == ImportState.Closed) _state.value = ImportState.Input() }

    /** Closing while it runs stops it; the songs found so far stay in the playlist. */
    fun close() {
        generation++
        job?.cancel(); job = null; importing = null
        _state.value = ImportState.Closed; _leftover.value = null
    }

    private val _leftover = MutableStateFlow<ImportState.Done?>(null)
    /** The finished import, minus the songs already sent to Search, so the rest can be searched later. */
    val leftover: StateFlow<ImportState.Done?> = _leftover

    /** Search for one not-found song: the sheet hides, the others stay on the Playlists page (see [review]). */
    fun searchFor(track: SpotifyTrack) {
        val done = _state.value as? ImportState.Done
        close()
        _leftover.value = done?.copy(missing = done.missing - track)?.takeIf { it.missing.isNotEmpty() }
    }

    fun review() { _leftover.value?.let { _state.value = it } }

    /**
     * Stops and removes the playlist the running import was filling, as if it never happened.
     * Only that import: a finished or closed one has already cleared [importing], so cancelling
     * afterwards can never delete an earlier playlist.
     */
    fun cancel() {
        discardGeneration = generation
        generation++
        job?.cancel(); job = null
        val id = importing; importing = null
        _state.value = ImportState.Closed
        if (id != null) scope.launch { withContext(NonCancellable) { playlists.delete(id) } }
    }

    fun retry() { if (job?.isActive != true) _state.value = ImportState.Input() }

    /**
     * Runs one import at a time: a second tap while one is active is ignored, and [ImportState.Opening]
     * is set synchronously so the sheet shows it before the first suspension point.
     */
    private fun launchImport(block: suspend (Int) -> Unit) {
        if (job?.isActive == true) return
        val gen = ++generation
        _state.value = ImportState.Opening
        job = scope.launch {
            try { block(gen) } finally {
                if (job === currentCoroutineContext()[Job]) job = null
                // a stale job must not clear a newer import's playlist id
                if (gen == generation) importing = null
            }
        }
    }

    private fun setState(gen: Int, state: ImportState) { if (gen == generation) _state.value = state }

    fun start(link: String) {
        if (job?.isActive == true) return // double-tap: the running import keeps the sheet
        YouTubeImport.playlistUrl(link)?.let { startYouTube(it); return }
        val id = SpotifyImport.playlistId(link) ?: run { _state.value = ImportState.Input("That isn't a Spotify or YouTube playlist link"); return }
        launchImport { gen ->
            val list = try { fetch(id) } catch (e: CancellationException) { throw e } catch (e: Exception) {
                setState(gen, ImportState.Failed(OPEN_FAILED)); return@launchImport
            }
            if (list.tracks.isEmpty()) { setState(gen, ImportState.Failed(EMPTY)); return@launchImport }
            run(list, gen)
        }
    }

    /** No search: the songs are YouTube's already, so they go straight in, in the playlist's order. */
    private fun startYouTube(url: String) {
        launchImport { gen ->
            val list = try { fetchYouTube(url) } catch (e: CancellationException) { throw e } catch (e: ContentNotAvailableException) {
                setState(gen, ImportState.Failed("That playlist is private or needs sign-in. Only public playlists can be imported.")); return@launchImport
            } catch (e: Exception) {
                setState(gen, ImportState.Failed(OPEN_FAILED)); return@launchImport
            }
            if (list.songs.isEmpty()) { setState(gen, ImportState.Failed(EMPTY)); return@launchImport }
            val playlistId = playlists.create(list.name)
            importing = playlistId
            var filled = false
            try {
                list.songs.forEach { songs.upsert(it.toEntity()); playlists.addSong(playlistId, it.id) }
                filled = true
            } finally {
                // cancelled after the playlist was created but before [cancel] could see its id
                if (!filled && gen == discardGeneration) withContext(NonCancellable) { playlists.delete(playlistId) }
                if (importing == playlistId) importing = null
            }
            val note = listOfNotNull(
                if (list.skipped > 0) "${list.skipped} skipped: unavailable or too long." else null,
                if (list.capped) "Mixes never end, so only the first ${YouTubeImport.MIX_LIMIT} were taken." else null,
            ).joinToString(" ").ifEmpty { null }
            setState(gen, ImportState.Done(playlistId, list.name, list.songs.size, list.songs.size + list.skipped, emptyList(), note))
        }
    }

    private suspend fun run(list: SpotifyPlaylist, gen: Int) {
        val playlistId = playlists.create(list.name)
        importing = playlistId
        val recent = ArrayDeque<Pair<SpotifyTrack, Boolean?>>()
        val missing = mutableListOf<SpotifyTrack>()
        var added = 0
        val started = System.currentTimeMillis()
        var done = 0
        try {
            // 3 YouTube searches at a time: about 3x faster, still a polite rate. Added in Spotify's order.
            list.tracks.chunked(PARALLEL).forEach { group ->
                val left = if (done == 0) null else (System.currentTimeMillis() - started) / done * (list.tracks.size - done) / 1000
                group.forEach { recent.addFirst(it to null) }
                setState(gen, ImportState.Running(list.name, done, list.tracks.size, left, recent.take(5)))
                // ponytail: a failed search counts as not found; offline mid-import gives a long not-found list
                val found = coroutineScope {
                    group.map { track -> async { try { SpotifyImport.match(source, track) } catch (e: CancellationException) { throw e } catch (e: Exception) { null } } }.awaitAll()
                }
                group.zip(found).forEach { (track, song) ->
                    if (song != null) {
                        songs.upsert(song.toEntity()); playlists.addSong(playlistId, song.id); added++
                    } else missing += track
                    recent[recent.indexOfFirst { it.first === track && it.second == null }] = track to (song != null)
                }
                done += group.size
                while (recent.size > 5) recent.removeLast()
            }
        } finally {
            if (added == 0 || gen == discardGeneration) withContext(NonCancellable) { playlists.delete(playlistId) }
            if (importing == playlistId) importing = null
        }
        setState(gen, if (added == 0) ImportState.Failed("None of the songs were found on YouTube. Check you're online, then try again.")
        else ImportState.Done(playlistId, list.name, added, list.tracks.size, missing))
    }

    private companion object {
        const val PARALLEL = 3
        const val OPEN_FAILED = "Couldn't open that playlist. Check it's public and you're online."
        const val EMPTY = "That playlist has no songs."
    }
}
