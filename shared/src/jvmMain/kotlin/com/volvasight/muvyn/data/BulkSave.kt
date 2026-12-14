@file:JvmName("BulkSaveShared")

package com.volvasight.muvyn.data

import com.volvasight.muvyn.data.db.SongDao
import com.volvasight.muvyn.data.source.Song
import com.volvasight.muvyn.data.source.isLocal
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicInteger

/** About how much room the songs take, in MB, rounded to ten (never under ten). Lossless is about 7.5 MB a minute, normal about 1.2. */
fun estimateMb(songs: List<Song>, lossless: Boolean): Int {
    val minutes = songs.sumOf { it.durationSec } / 60.0
    val mb = minutes * (if (lossless) 7.5 else 1.2)
    return (Math.round(mb / 10.0) * 10).toInt().coerceAtLeast(10)
}

/** [toSave]: songs still to save. [alreadySaved]: how many were saved before. Local files are in neither. */
data class BulkPlan(val toSave: List<Song>, val alreadySaved: Int)

fun plan(songs: List<Song>, savedIds: Set<String>): BulkPlan {
    val (saved, fresh) = songs.filterNot { it.isLocal }.partition { it.id in savedIds }
    return BulkPlan(fresh, saved.size)
}

/** Warn only when Lossless is on and there is something to save. */
fun shouldWarn(lossless: Boolean, toSave: Int): Boolean = lossless && toSave > 0

/** The one message when a bulk save ends. [retry]: the songs "Try again" saves again (empty: no button). */
data class BatchDone(val text: String, val retry: List<Song> = emptyList())

/**
 * Saves (and optionally copies to the Music folder) many songs at once. [save] returns when a save ends,
 * [endState] waits until the song's save (maybe started by someone else) ends and gives how it ended, [exporter] copies one saved song (null = failed).
 */
class BulkSave(
    private val scope: CoroutineScope,
    private val save: suspend (Song, Boolean) -> Unit,
    private val endState: suspend (String) -> DownloadState,
    private val exporter: suspend (Song) -> String?,
) {
    private val _batchDone = MutableSharedFlow<BatchDone>(extraBufferCapacity = 4)
    val batchDone: SharedFlow<BatchDone> = _batchDone
    private val _toCopy = MutableStateFlow<Set<String>>(emptySet())
    /** Ids of songs in a running copy batch that still wait to be saved and copied. */
    val toCopy: StateFlow<Set<String>> = _toCopy
    // one copy at a time: each reads and writes a whole file
    private val copying = Mutex()

    /** Starts at once, in the background. Returns the message to show now. */
    fun start(songs: List<Song>, savedIds: Set<String>, export: Boolean, normalQuality: Boolean): String {
        val p = plan(songs, savedIds)
        val n = p.toSave.size
        val m = p.alreadySaved
        val saved = songs.filter { !it.isLocal && it.id in savedIds }
        val ids = if (export) (p.toSave + saved).map { it.id }.toSet() else emptySet()
        _toCopy.update { it + ids }
        scope.launch {
            val copied = AtomicInteger()
            val notCopied = AtomicInteger()
            suspend fun copy(s: Song) = (if (copying.withLock { exporter(s) } != null) copied else notCopied).incrementAndGet().also { _toCopy.update { set -> set - s.id } }
            val oldCopies = if (export) saved.map { launch { copy(it) } } else emptyList()
            // each song is copied as soon as its own save ends, not after the whole batch
            val ends = p.toSave.map { s -> async { save(s, normalQuality); s to endState(s.id).also { if (export && it == DownloadState.Saved) copy(s) } } }.awaitAll()
            oldCopies.joinAll()
            _toCopy.update { it - ids }
            val failed = ends.filter { it.second is DownloadState.Failed }.map { it.first }
            val savedNow = ends.count { it.second == DownloadState.Saved }
            when {
                failed.isNotEmpty() -> BatchDone("${failed.size} ${noun(failed.size)} didn’t save", failed)
                export && copied.get() > 0 -> BatchDone("${copied.get()} ${noun(copied.get())} copied to your Music folder")
                // not in the mockup: it has no copy-failure case, but a silent failed export would look like it worked
                export && notCopied.get() > 0 -> BatchDone("Couldn't copy ${notCopied.get()} ${noun(notCopied.get())} to your Music folder")
                !export && savedNow > 0 -> BatchDone("$savedNow ${noun(savedNow)} saved")
                else -> null // all cancelled, or nothing to do
            }?.let { _batchDone.emit(it) }
        }
        return when {
            n == 0 -> "$m already saved."
            m == 0 -> "Saving $n ${noun(n)}."
            else -> "Saving $n ${noun(n)}. $m ${if (m == 1) "was" else "were"} already saved."
        }
    }

    private fun noun(n: Int) = if (n == 1) "song" else "songs"
}
