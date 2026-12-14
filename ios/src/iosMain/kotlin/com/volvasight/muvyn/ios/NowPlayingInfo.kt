package com.volvasight.muvyn.ios

import com.volvasight.muvyn.data.source.Song
import com.volvasight.muvyn.data.source.largeArt
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import platform.Foundation.NSData
import platform.Foundation.NSURL
import platform.Foundation.dataWithContentsOfURL
import platform.MediaPlayer.MPChangePlaybackPositionCommandEvent
import platform.MediaPlayer.MPMediaItemArtwork
import platform.MediaPlayer.MPMediaItemPropertyArtist
import platform.MediaPlayer.MPMediaItemPropertyArtwork
import platform.MediaPlayer.MPMediaItemPropertyPlaybackDuration
import platform.MediaPlayer.MPMediaItemPropertyTitle
import platform.MediaPlayer.MPNowPlayingInfoCenter
import platform.MediaPlayer.MPNowPlayingInfoPropertyElapsedPlaybackTime
import platform.MediaPlayer.MPNowPlayingInfoPropertyPlaybackRate
import platform.MediaPlayer.MPRemoteCommandCenter
import platform.MediaPlayer.MPRemoteCommandHandlerStatusSuccess
import platform.UIKit.UIImage

/** Lock screen, Control Center and headphone buttons: shows what plays and sends their taps to [player]. */
@OptIn(ExperimentalForeignApi::class)
fun bindLockScreen(player: Player, scope: CoroutineScope) {
    val commands = MPRemoteCommandCenter.sharedCommandCenter()
    fun on(playing: Boolean?) = { _: Any? ->
        if (playing == null || player.state.value.playing != playing) player.toggle()
        MPRemoteCommandHandlerStatusSuccess
    }
    commands.playCommand.addTargetWithHandler(on(true))
    commands.pauseCommand.addTargetWithHandler(on(false))
    commands.togglePlayPauseCommand.addTargetWithHandler(on(null))
    commands.nextTrackCommand.addTargetWithHandler { player.next(); MPRemoteCommandHandlerStatusSuccess }
    commands.previousTrackCommand.addTargetWithHandler { player.previous(); MPRemoteCommandHandlerStatusSuccess }
    commands.changePlaybackPositionCommand.addTargetWithHandler { e ->
        (e as? MPChangePlaybackPositionCommandEvent)?.let { player.seekTo((it.positionTime * 1000).toLong()) }
        MPRemoteCommandHandlerStatusSuccess
    }

    var artFor: String? = null
    var art: MPMediaItemArtwork? = null
    scope.launch {
        player.state.collect { s ->
            val song = s.song
            if (song == null) { MPNowPlayingInfoCenter.defaultCenter().nowPlayingInfo = null; return@collect }
            if (artFor != song.id) {
                artFor = song.id
                art = null
                loadArt(song, scope) { if (artFor == song.id) { art = it; publish(player.state.value, art) } }
            }
            publish(s, art)
        }
    }
}

private fun publish(s: PlayState, art: MPMediaItemArtwork?) {
    val song = s.song ?: return
    val info = mutableMapOf<Any?, Any?>(
        MPMediaItemPropertyTitle to song.title,
        MPMediaItemPropertyArtist to song.artist,
        MPMediaItemPropertyPlaybackDuration to s.durationMs / 1000.0,
        MPNowPlayingInfoPropertyElapsedPlaybackTime to s.positionMs / 1000.0,
        MPNowPlayingInfoPropertyPlaybackRate to if (s.playing) 1.0 else 0.0,
    )
    if (art != null) info[MPMediaItemPropertyArtwork] = art
    MPNowPlayingInfoCenter.defaultCenter().nowPlayingInfo = info
}

@OptIn(ExperimentalForeignApi::class)
private fun loadArt(song: Song, scope: CoroutineScope, done: (MPMediaItemArtwork) -> Unit) {
    val url = song.thumbnailUrl ?: return
    scope.launch {
        val data = withContext(Dispatchers.Default) { NSURL.URLWithString(largeArt(url))?.let { NSData.dataWithContentsOfURL(it) } } ?: return@launch
        val image = UIImage(data = data)
        done(MPMediaItemArtwork(boundsSize = image.size, requestHandler = { image }))
    }
}
