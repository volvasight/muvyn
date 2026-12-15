package com.volvasight.muvyn.player

import androidx.media3.common.Player

/**
 * True when the queue is nearly finished and similar songs should be added for [lastId] (once per tail).
 * Repeat all on a single song still gets them: that song alone is a mix to grow (Keep listening), then the mix repeats.
 */
fun shouldAppend(index: Int, size: Int, repeatMode: Int, alreadyFor: String?, lastId: String): Boolean =
    size > 0 && (repeatMode == Player.REPEAT_MODE_OFF || (repeatMode == Player.REPEAT_MODE_ALL && size == 1)) &&
        index >= size - 2 && alreadyFor != lastId

/**
 * [block] (a related-songs lookup) tried up to [attempts] times with a pause between, so one dropped request
 * doesn't leave the queue to run dry; null when every try failed. Bounded: the caller decides what a null means,
 * and nothing here loops on its own.
 */
suspend fun <T> relatedWithRetry(attempts: Int = 2, pauseMs: Long = 1_000L, block: suspend () -> T): T? {
    repeat(attempts.coerceAtLeast(1)) { tryNo ->
        try {
            return block()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            if (tryNo + 1 < attempts) kotlinx.coroutines.delay(pauseMs)
        }
    }
    return null
}
