package id.volvasight.muvyn.ui.playlists

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import id.volvasight.muvyn.data.SpotifyPlaylist
import id.volvasight.muvyn.data.SpotifyTrack
import id.volvasight.muvyn.data.YouTubeImport
import id.volvasight.muvyn.data.YouTubePlaylist
import id.volvasight.muvyn.data.db.PlaylistDao
import id.volvasight.muvyn.data.db.SongDao
import id.volvasight.muvyn.data.source.MusicSource
import kotlinx.coroutines.flow.StateFlow

/** The phone's handle on [PlaylistImport], which holds the work and is shared with the desktop app. */
class ImportViewModel(
    fetch: suspend (String) -> SpotifyPlaylist,
    source: MusicSource,
    playlists: PlaylistDao,
    songs: SongDao,
    fetchYouTube: suspend (String) -> YouTubePlaylist = YouTubeImport::fetch,
) : ViewModel() {
    private val core = PlaylistImport(viewModelScope, fetch, source, playlists, songs, fetchYouTube)
    val state: StateFlow<ImportState> get() = core.state
    val leftover: StateFlow<ImportState.Done?> get() = core.leftover
    fun open() = core.open()
    fun close() = core.close()
    fun searchFor(track: SpotifyTrack) = core.searchFor(track)
    fun review() = core.review()
    fun cancel() = core.cancel()
    fun retry() = core.retry()
    fun start(link: String) = core.start(link)
}
