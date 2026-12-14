package com.volvasight.muvyn.ios

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.useContents
import platform.AVFoundation.AVPlayer
import platform.AVFoundation.AVPlayerItem
import platform.AVFoundation.AVPlayerItemDidPlayToEndTimeNotification
import platform.AVFoundation.AVPlayerItemFailedToPlayToEndTimeNotification
import platform.AVFoundation.AVPlayerItemStatusFailed
import platform.AVFoundation.AVPlayerTimeControlStatusPlaying
import platform.AVFoundation.currentTime
import platform.AVFoundation.pause
import platform.AVFoundation.play
import platform.AVFoundation.replaceCurrentItemWithPlayerItem
import platform.AVFoundation.seekToTime
import platform.AVFoundation.timeControlStatus
import platform.CoreMedia.CMTimeGetSeconds
import platform.CoreMedia.CMTimeMakeWithSeconds
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSOperationQueue
import platform.Foundation.NSTimer
import platform.Foundation.NSURL
import platform.UIKit.UIApplication
import platform.UIKit.UIBackgroundTaskInvalid

@OptIn(ExperimentalForeignApi::class)
class AvAudioOut : AudioOut {
    private val player = AVPlayer()
    private var item: AVPlayerItem? = null
    private var failedReported = false
    private var bgTask = UIBackgroundTaskInvalid
    override var onEnded: () -> Unit = {}
    override var onFailed: (String) -> Unit = {}

    init {
        val center = NSNotificationCenter.defaultCenter
        center.addObserverForName(AVPlayerItemDidPlayToEndTimeNotification, null, NSOperationQueue.mainQueue) { n ->
            if (n?.`object` === item) { holdOn(); onEnded() }
        }
        center.addObserverForName(AVPlayerItemFailedToPlayToEndTimeNotification, null, NSOperationQueue.mainQueue) { n ->
            if (n?.`object` === item) fail("Playback stopped")
        }
        // a file that never starts only sets the item's status, so look at it twice a second
        NSTimer.scheduledTimerWithTimeInterval(0.5, true) {
            val i = item
            if (i != null && i.status == AVPlayerItemStatusFailed) fail(i.error?.localizedDescription ?: "Can't play this song")
            if (player.timeControlStatus == AVPlayerTimeControlStatusPlaying) letGo()
        }
    }

    // with the screen locked iOS may suspend the app once the sound stops, so it asks for time to look up the next song
    private fun holdOn() {
        if (bgTask == UIBackgroundTaskInvalid) bgTask = UIApplication.sharedApplication.beginBackgroundTaskWithExpirationHandler { letGo() }
    }

    private fun letGo() {
        if (bgTask == UIBackgroundTaskInvalid) return
        UIApplication.sharedApplication.endBackgroundTask(bgTask)
        bgTask = UIBackgroundTaskInvalid
    }

    private fun fail(msg: String) {
        if (failedReported) return
        failedReported = true
        holdOn()
        onFailed(msg)
    }

    // shortcut: no User-Agent header on the stream; add AVURLAssetHTTPHeaderFieldsKey if YouTube starts refusing plain requests
    override fun load(url: String, startMs: Long) {
        AudioSession.activate()
        failedReported = false
        val i = AVPlayerItem(NSURL.URLWithString(url) ?: throw IllegalArgumentException("Bad link"))
        item = i
        player.replaceCurrentItemWithPlayerItem(i)
        if (startMs > 0) seek(startMs)
    }

    override fun play() { AudioSession.activate(); player.play() }
    override fun pause() { player.pause(); letGo() }
    override fun seek(ms: Long) { player.seekToTime(CMTimeMakeWithSeconds(ms / 1000.0, 1000)) }
    override val positionMs: Long
        get() = (CMTimeGetSeconds(player.currentTime()).takeIf { it.isFinite() } ?: 0.0).let { (it * 1000).toLong() }
}
