package com.volvasight.muvyn.ui.playlists

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.volvasight.muvyn.data.SpotifyPlaylist
import com.volvasight.muvyn.data.SpotifyTrack
import com.volvasight.muvyn.data.YouTubeImport
import com.volvasight.muvyn.data.YouTubePlaylist
import com.volvasight.muvyn.data.db.PlaylistDao
import com.volvasight.muvyn.data.db.SongDao
import com.volvasight.muvyn.data.source.MusicSource
import com.volvasight.muvyn.data.source.Song
import kotlinx.coroutines.flow.StateFlow

/** The phone's handle on [PlaylistImport], which holds the work and is shared with the desktop app. */
class ImportViewModel(
    fetch: suspend (String) -> SpotifyPlaylist,
    source: MusicSource,
    playlists: PlaylistDao,
    songs: SongDao,
    fetchYouTube: suspend (String) -> YouTubePlaylist = YouTubeImport::fetch,
    localSongs: suspend () -> List<Song> = { emptyList() },
    youtubeSong: suspend (String) -> Song? = YouTubeImport::song,
) : ViewModel() {
    private val core = PlaylistImport(viewModelScope, fetch, source, playlists, songs, fetchYouTube, localSongs, youtubeSong)
    val state: StateFlow<ImportState> get() = core.state
    val leftover: StateFlow<ImportState.Done?> get() = core.leftover
    fun open() = core.open()
    fun close() = core.close()
    fun searchFor(track: SpotifyTrack) = core.searchFor(track)
    fun review() = core.review()
    fun cancel() = core.cancel()
    fun retry() = core.retry()
    fun start(link: String) = core.start(link)
    fun startFile(fileName: String, text: String) = core.startFile(fileName, text)
}
