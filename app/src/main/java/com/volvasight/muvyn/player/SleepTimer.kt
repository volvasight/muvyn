package com.volvasight.muvyn.player

import android.os.SystemClock
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.volvasight.muvyn.data.source.isRadioId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Fades the music out and pauses it after a while or at the end of the song. Lives as long as the app, and the
 * playback service hands it the player, so it keeps going with the screen off or the app closed.
 */
class SleepTimer(private val now: () -> Long = SystemClock::elapsedRealtime) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _state = MutableStateFlow<SleepState>(SleepState.Off)
    val state: StateFlow<SleepState> = _state.asStateFlow()
    private var player: ExoPlayer? = null
    private var job: Job? = null
    /** The sleep fade alone, so a second voice can follow it too. */
    var sleepGain = 1f
        private set
    /** The fade between songs, multiplied with the sleep fade so the two never fight over the volume. */
    var songGain = 1f
        set(v) { field = v; player?.volume = sleepGain * v }

    private val listener = object : Player.Listener {
        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            if (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM && _state.value == SleepState.EndOfSong) off()
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            // moved to a live station with "end of this song" set: a station has no end, so it becomes a timed stop
            if (_state.value == SleepState.EndOfSong && isRadioId(mediaItem?.mediaId)) start(RADIO_END_OF_SONG_MINUTES)
        }
    }

    fun attach(p: ExoPlayer) { player = p; p.addListener(listener) }
    fun detach() { off(); player?.removeListener(listener); player = null }

    fun start(minutes: Int) = run(SleepState.Minutes(minutes, now() + minutes * 60_000L))

    /** On a live station there is no end of the song to stop at, so this becomes a timed stop instead. */
    fun startEndOfSong() =
        if (isRadioId(player?.currentMediaItem?.mediaId)) start(RADIO_END_OF_SONG_MINUTES) else run(SleepState.EndOfSong)

    /** Time left, or null for "end of this song" and off. */
    fun remainingMs(): Long? = (_state.value as? SleepState.Minutes)?.let { it.endsAt - now() }

    fun off() {
        job?.cancel(); job = null
        sleepGain = 1f
        player?.run { volume = songGain; pauseAtEndOfMediaItems = false }
        _state.value = SleepState.Off
    }

    private fun run(s: SleepState) {
        off()
        val p = player ?: return
        _state.value = s
        // the player's own stop at the end of the song; the loop below only fades
        p.pauseAtEndOfMediaItems = s == SleepState.EndOfSong
        job = scope.launch {
            while (true) {
                val left = when (s) {
                    is SleepState.Minutes -> s.endsAt - now()
                    else -> if (p.duration > 0) p.duration - p.currentPosition else Long.MAX_VALUE
                }
                if (s is SleepState.Minutes && left <= 0) { p.pause(); off(); return@launch }
                sleepGain = fadeVolume(left)
                p.volume = sleepGain * songGain
                delay(250)
            }
        }
    }
}

/** What "end of this song" becomes on live radio, which never ends. */
const val RADIO_END_OF_SONG_MINUTES = 30
