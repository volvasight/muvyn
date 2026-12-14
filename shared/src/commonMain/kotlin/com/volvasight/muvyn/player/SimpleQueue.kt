package com.volvasight.muvyn.player

import com.volvasight.muvyn.data.source.Song
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** A small play queue for the iPhone app. Android and desktop keep their own queues. Not thread-safe: call from the main thread. */
class SimpleQueue(private val related: suspend (Song) -> List<Song>) {
    private val _songs = MutableStateFlow<List<Song>>(emptyList())
    private val _index = MutableStateFlow(0)
    val songs: StateFlow<List<Song>> = _songs
    val index: StateFlow<Int> = _index
    val current: Song? get() = _songs.value.getOrNull(_index.value)

    fun playNow(song: Song, list: List<Song> = listOf(song)) {
        val at = list.indexOfFirst { it.id == song.id }
        if (at >= 0) {
            _songs.value = list
            _index.value = at
        } else {
            _songs.value = listOf(song) + list
            _index.value = 0
        }
    }

    fun playNext(song: Song) {
        if (_songs.value.isEmpty()) return playNow(song)
        _songs.value = _songs.value.toMutableList().apply { add(_index.value + 1, song) }
    }

    fun add(song: Song) {
        if (_songs.value.isEmpty()) return playNow(song)
        _songs.value += song
    }

    fun remove(at: Int) {
        val list = _songs.value
        if (at !in list.indices) return
        _songs.value = list.toMutableList().apply { removeAt(at) }
        if (at < _index.value) _index.value -= 1
        _index.value = _index.value.coerceIn(0, maxOf(0, _songs.value.size - 1))
    }

    /** Moves to the next song; at the end, fills the queue from `related` (a failure counts as nothing found). */
    suspend fun next(): Song? {
        val last = current ?: return null
        if (_index.value + 1 >= _songs.value.size) {
            val known = _songs.value.map { it.id }.toSet()
            val more = try { related(last) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { emptyList() }
                .filter { it.id !in known }.distinctBy { it.id }
            if (more.isEmpty()) return null
            _songs.value += more
        }
        _index.value += 1
        return current
    }

    fun previous(): Song? {
        if (_index.value > 0) _index.value -= 1
        return current
    }

    fun jumpTo(at: Int): Song? {
        if (at !in _songs.value.indices) return null
        _index.value = at
        return current
    }
}
