package com.volvasight.muvyn.data.source

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async

/** A lossless source in the listener's list: its origin, and how to ask it for a song. */
class Lossless(val origin: String, val find: suspend (Song) -> ResolvedStream?)

/**
 * All [asks] run at once; the order of the list decides. A copy found cancels everything below it, and is the
 * [winner] once nothing above it is still asking. Each ask brings its own time limit.
 */
class OrderedRace(scope: CoroutineScope, asks: List<suspend () -> ResolvedStream?>) {
    private val jobs: List<Deferred<ResolvedStream?>> = asks.map { scope.async { it() } }
    private val _winner = CompletableDeferred<ResolvedStream?>()
    private val _first = CompletableDeferred<ResolvedStream?>()
    /** The highest copy in the list, or null when none had one. */
    val winner: Deferred<ResolvedStream?> = _winner
    /** Whichever copy came first, wherever it is in the list; null when none had one. */
    val first: Deferred<ResolvedStream?> = _first

    init {
        if (jobs.isEmpty()) settle() else jobs.forEach { j -> j.invokeOnCompletion { settle() } }
    }

    private fun answer(j: Deferred<ResolvedStream?>) = if (j.isCompleted && !j.isCancelled) runCatching { j.getCompleted() }.getOrNull() else null

    /** The highest copy found so far, for a caller who can't wait for the [winner]. */
    fun bestSoFar(): ResolvedStream? = jobs.firstNotNullOfOrNull(::answer)

    @Synchronized private fun settle() {
        val top = jobs.indexOfFirst { answer(it) != null }
        if (top >= 0) {
            // settled on every answer, so the first time one exists it is the first to arrive
            _first.complete(answer(jobs[top]))
            jobs.drop(top + 1).forEach { it.cancel() }
            if (jobs.take(top).all { it.isCompleted }) _winner.complete(answer(jobs[top]))
        } else if (jobs.all { it.isCompleted }) { _first.complete(null); _winner.complete(null) }
    }
}
