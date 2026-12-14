package com.volvasight.muvyn.ui.saved

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.volvasight.muvyn.data.DownloadRepository
import com.volvasight.muvyn.data.LocalMusic
import com.volvasight.muvyn.data.db.HistoryDao
import com.volvasight.muvyn.data.db.SongDao
import com.volvasight.muvyn.data.db.SongEntity
import com.volvasight.muvyn.data.source.Song
import com.volvasight.muvyn.player.SongPlayer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.combine
import com.volvasight.muvyn.data.db.toEntity
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class SavedViewModel(songs: SongDao, val downloads: DownloadRepository, private val player: SongPlayer, private val local: LocalMusic, history: HistoryDao, val restore: com.volvasight.muvyn.data.RestoreQueue? = null) : ViewModel() {
    /** Saved songs, plus the ones whose download is still running, so a tap on Save shows up at once. */
    val saved: StateFlow<List<SongEntity>> = combine(songs.observeSaved(), downloads.pending) { done, pending ->
        val doneIds = done.map { it.id }.toSet()
        pending.filter { it.id !in doneIds }.map { it.toEntity() } + done
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    /** Songs from a backup still without a file. One saved by hand since then no longer counts. */
    val restoreLeft: StateFlow<Int> = combine(restore?.ids ?: MutableStateFlow(emptyList()), saved) { ids, s -> (ids - s.map { it.id }.toSet()).size }
        .stateIn(viewModelScope, SharingStarted.Eagerly, 0)
    /** Music files already on the phone; also feeds search, so read once at start. */
    val phone: StateFlow<List<Song>> = local.songs
    /** Kept here, not in the screen, so it survives going to another tab and back. */
    private val filter = MutableStateFlow(SavedFilter.All)
    /** The list for the picked filter, worked out off the main thread: the phone's list can be thousands of songs. */
    val view: StateFlow<SavedView> = combine(filter, saved, phone, history.observeRecent()) { f, s, p, r -> SavedView(f, filterSaved(f, s, p, r)) }
        .flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.Eagerly, SavedView())
    init { refreshPhone() }

    fun pick(f: SavedFilter) { filter.value = f }

    fun allowed() = local.allowed()
    fun refreshPhone() { viewModelScope.launch { local.refresh() } }
    /** The queue is the list as filtered, in the order shown. */
    fun play(list: List<Song>, index: Int) = player.playList(list, index, view.value.filter.queueName)
    fun shuffle(list: List<Song>) = player.shuffleList(list, view.value.filter.queueName)
    fun save(song: Song) { viewModelScope.launch { downloads.save(song) } }
    fun remove(songId: String) { viewModelScope.launch { downloads.remove(songId) } }
}
