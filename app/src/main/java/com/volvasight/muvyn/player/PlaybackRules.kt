package com.volvasight.muvyn.player

import androidx.media3.common.Player

/** A rejected stream link (expired, or the phone changed network) is retried with a fresh link once per song. */
class OneRetryPerSong {
    private val tried = HashSet<String>()
    fun allow(songId: String): Boolean = tried.add(songId)
    fun reset(songId: String) { tried.remove(songId) }
}

/** After an error stops playback the player is idle and ignores play() until it is prepared again. */
fun needsPrepare(playbackState: Int): Boolean = playbackState == Player.STATE_IDLE

/**
 * A live station that drops (network gone, server cut the stream) is reconnected a few times with a growing
 * pause, then left failed like any song: never a reconnect loop against a dead station. A station that plays
 * again ([reset]) earns a fresh set.
 */
class RadioReconnect {
    private var tries = 0
    /** The pause before the next reconnect, or null when this drop has had its tries. */
    fun nextPauseMs(): Long? = PAUSES.getOrNull(tries++)
    fun reset() { tries = 0 }
    private companion object { val PAUSES = listOf(2_000L, 5_000L, 10_000L) }
}

/** A radio error worth reconnecting for: the connection, not a station address the server refuses for good. */
fun radioReconnectable(errorCode: Int, causes: Sequence<Throwable>): Boolean =
    errorCode == androidx.media3.common.PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ||
        errorCode == androidx.media3.common.PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT ||
        causes.any { it is java.net.UnknownHostException || it is java.net.SocketException || it is java.net.SocketTimeoutException }

/** Paused this long, a live station resumes at the live edge instead of the stale buffered moment it stopped at. */
fun shouldJumpToLive(pausedMs: Long): Boolean = pausedMs >= 60_000L

/** Songs the player could not load, so the screen can tell the person why the music skipped. */
class PlaybackEvents {
    val failed = kotlinx.coroutines.flow.MutableSharedFlow<String>(extraBufferCapacity = 4)
    /** Songs YouTube has no copy of any more (removed, blocked): the connection is not the problem. */
    val gone = kotlinx.coroutines.flow.MutableSharedFlow<String>(extraBufferCapacity = 4)
}
