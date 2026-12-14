package com.volvasight.muvyn.ios

import com.volvasight.muvyn.data.source.MusicSource
import com.volvasight.muvyn.data.source.ResolvedStream
import com.volvasight.muvyn.data.source.Song
import com.volvasight.muvyn.player.SimpleQueue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import platform.Foundation.NSDate
import platform.Foundation.timeIntervalSince1970

data class PlayState(
    val song: Song? = null, val playing: Boolean = false, val positionMs: Long = 0, val durationMs: Long = 0,
    val loading: Boolean = false, val error: String? = null,
)

/** What the player needs from the sound engine; the real one is [AvAudioOut], tests use a fake. */
interface AudioOut {
    fun load(url: String, startMs: Long)
    fun play()
    fun pause()
    fun seek(ms: Long)
    val positionMs: Long
    var onEnded: () -> Unit
    var onFailed: (String) -> Unit
}

/** Plays the queue. Call everything from the main thread (the queue is not thread-safe). */
class Player(
    private val source: MusicSource,
    private val queue: SimpleQueue,
    private val scope: CoroutineScope,
    private val out: AudioOut = AvAudioOut(),
    private val now: () -> Long = { (NSDate().timeIntervalSince1970 * 1000).toLong() },
) {
    private val _state = MutableStateFlow(PlayState())
    val state: StateFlow<PlayState> = _state

    private var stream: ResolvedStream? = null
    private var job: Job? = null
    private var retried = false
    private var failsInARow = 0

    init {
        out.onEnded = { next() }
        out.onFailed = { msg ->
            val song = _state.value.song
            // an expired or dropped link: look it up again once at the same position before giving up on the song
            if (song != null && _state.value.playing && !retried) start(song, out.positionMs, retry = true) else skip(msg)
        }
        scope.launch {
            while (true) {
                delay(500)
                if (_state.value.playing) {
                    val pos = out.positionMs
                    // only sound that really plays ends a run of failures; a link that resolves can still be refused
                    if (pos > 0) failsInARow = 0
                    _state.value = _state.value.copy(positionMs = pos)
                }
            }
        }
    }

    fun play(song: Song, list: List<Song>) {
        queue.playNow(song, list)
        failsInARow = 0
        start(song, 0)
    }

    fun toggle() {
        val s = _state.value
        val song = s.song ?: return
        if (s.loading) return
        if (s.playing) {
            _state.value = s.copy(positionMs = out.positionMs, playing = false)
            out.pause()
            return
        }
        val link = stream
        if (link == null || (link.expiresAtMs > 0 && link.expiresAtMs < now())) {
            start(song, if (link == null) s.positionMs else out.positionMs)
        } else {
            out.play()
            _state.value = s.copy(playing = true, error = null)
        }
    }

    fun next() {
        failsInARow = 0
        skip(null)
    }

    fun previous() {
        if (out.positionMs > 3000) return seekTo(0)
        queue.previous()?.let { failsInARow = 0; start(it, 0) }
    }

    fun jumpTo(at: Int) {
        queue.jumpTo(at)?.let { failsInARow = 0; start(it, 0) }
    }

    fun seekTo(ms: Long) {
        out.seek(ms)
        _state.value = _state.value.copy(positionMs = ms)
    }

    private fun skip(reason: String?) {
        job?.cancel()
        job = scope.launch {
            val n = queue.next()
            if (n == null || ++failsInARow > 5) {
                _state.value = _state.value.copy(playing = false, loading = false, error = reason ?: "Nothing more to play")
            } else start(n, 0)
        }
    }

    private fun start(song: Song, startMs: Long, retry: Boolean = false) {
        job?.cancel()
        retried = retry
        stream = null
        _state.value = PlayState(song, playing = false, positionMs = startMs, durationMs = song.durationSec * 1000, loading = true)
        job = scope.launch {
            try {
                val link = source.resolve(song)
                stream = link
                out.load(link.url, startMs)
                out.play()
                _state.value = _state.value.copy(playing = true, loading = false)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // a source that turns the cancel of a replaced lookup into an error must not skip the song tapped since
                if (!isActive) return@launch
                skip(e.message ?: "Can't play this song")
            }
        }
    }
}
