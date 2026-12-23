package com.volvasight.muvyn.player

import android.app.PendingIntent
import android.content.Intent
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import android.content.Context
import androidx.media3.common.MediaMetadata
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionError
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionCommands
import androidx.media3.session.SessionResult
import androidx.media3.exoplayer.source.ShuffleOrder
import android.os.Bundle
import android.os.Process
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.volvasight.muvyn.MainActivity
import com.volvasight.muvyn.MusicApp
import com.volvasight.muvyn.data.db.toEntity
import com.volvasight.muvyn.data.source.OkHttpDownloader
import com.volvasight.muvyn.data.source.isPrivateOrLocalHost
import com.volvasight.muvyn.data.source.isRadio
import com.volvasight.muvyn.data.source.isRadioId
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Who is holding the controls. The service is exported, so any app may connect; what it may do differs. */
internal enum class ControllerTier { OWN, TRUSTED, THIRD_PARTY }

/** System controllers media3 already knows by name, for when [MediaSession.ControllerInfo.isTrusted] can't say. */
private val KNOWN_SYSTEM_CONTROLLERS = setOf(
    "android", // the system itself, lock screen included
    "com.android.systemui",
    "com.android.bluetooth",
    "com.google.android.projection.gearhead", // Android Auto
)

/**
 * [trusted] is media3's own word (this app, the system, a holder of MEDIA_CONTENT_CONTROL, or an enabled
 * notification listener — all things the listener or the system granted), plus the notification and Auto
 * controllers the session recognises. The app itself is its uid, or its verified package under another profile.
 * Everything else is a third party, however it introduces itself.
 */
internal fun controllerTier(
    packageName: String,
    uid: Int,
    trusted: Boolean,
    packageVerified: Boolean,
    ownPackage: String,
    ownUid: Int,
): ControllerTier = when {
    uid == ownUid || (packageVerified && packageName == ownPackage) -> ControllerTier.OWN
    trusted || uid == 1000 || packageName in KNOWN_SYSTEM_CONTROLLERS -> ControllerTier.TRUSTED // 1000 is android.uid.system
    else -> ControllerTier.THIRD_PARTY
}

/** All a third party gets: play, pause, skip and seek, and enough reading to show the song. No queue, no custom commands. */
@UnstableApi
private fun transportCommands(): Player.Commands = Player.Commands.Builder()
    .add(Player.COMMAND_PLAY_PAUSE)
    .add(Player.COMMAND_PREPARE)
    .add(Player.COMMAND_SEEK_TO_DEFAULT_POSITION)
    .add(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM)
    .add(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
    .add(Player.COMMAND_SEEK_TO_PREVIOUS)
    .add(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
    .add(Player.COMMAND_SEEK_TO_NEXT)
    .add(Player.COMMAND_SEEK_TO_MEDIA_ITEM)
    .add(Player.COMMAND_SEEK_BACK)
    .add(Player.COMMAND_SEEK_FORWARD)
    .add(Player.COMMAND_GET_CURRENT_MEDIA_ITEM)
    .add(Player.COMMAND_GET_METADATA)
    .build()

@UnstableApi
class PlaybackService : MediaSessionService() {
    private var session: MediaSession? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var appendedFor: String? = null
    private var levelFor: String? = null
    private val failures = FailureTracker()
    private val retries = OneRetryPerSong()
    private val radioReconnect = RadioReconnect()
    /** When a live station was paused, so a long pause resumes at the live edge, not the stale moment. */
    private var radioPausedAt = 0L
    private val plays = PlayCounter()
    private val listens = ListenTracker()
    /** The next move on is the service stepping past a song that failed, not the listener skipping it. */
    private var movedByFailure = false
    /** The song is being swapped for itself with a new trim, not moved on from. */
    private var replacingSong = false
    /** The song now playing began by running on from the one before, so it fades in. */
    private var fadeIn = false
    /** Smart shuffle is on: one similar song after every three of yours. Turned on only by the Now playing button. */
    private var smart = false
    private var filling = false
    /** Overlapping songs on the beat; null while that setting is off. */
    private var join: BeatJoin? = null
    private val wakeTick = Channel<Unit>(Channel.CONFLATED)
    private var tailEqualizer: EqualizerProcessor? = null
    private var tailLoudness: LoudnessProcessor? = null
    private var tailSpatial: SpatialProcessor? = null
    private var tailTune: FineTuneProcessor? = null
    private var tailStyle: SoundStyleProcessor? = null
    private var mainSweep: SweepProcessor? = null
    private var tailSweep: SweepProcessor? = null

    override fun onCreate() {
        super.onCreate()
        val c = (application as MusicApp).container
        val http = OkHttpDataSource.Factory(c.client).setUserAgent(OkHttpDownloader.USER_AGENT)
        // songs not saved: kept in the song cache under their id, fetched from YouTube only when not there
        val cached = CacheDataSource.Factory().setCache(c.songCache)
            .setUpstreamDataSourceFactory(ResolvingDataSource.Factory(DefaultDataSource.Factory(this, http), SongDataSourceResolver(c.resolver, c.db.songs(), c::streamLow, c.songCache, { c.upgrader.knownBetter(it) }, { c.upgrader.forgetBetter(it) })))
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
        // saved songs play from their file and skip the cache, so they aren't stored twice; file:// goes to the file
        // reader, the music:// id of any other song goes to the cache
        val dataSource = ResolvingDataSource.Factory(DefaultDataSource.Factory(this, cached), SavedFileResolver(c.db.songs(), c::streamLow))
        // DASH items only ever come from an add-on, and the player re-reads the playlist itself, so its parts are
        // held to the add-on limits here too, as far as they can be without knowing which add-on: https to a public
        // host, or plain http to a home-network host (that add-on's own), never https into the home network, never
        // a downgrade, never plain http out to the internet. The playlist's parts were already checked against the
        // add-on when it was found (see parseDash); this catches a playlist or redirect that changed since.
        val dashClient = c.client.newBuilder().followSslRedirects(false).addNetworkInterceptor { chain ->
            val url = chain.request().url
            val local = isPrivateOrLocalHost(url.host)
            if ((url.scheme == "https" && local) || (url.scheme == "http" && !local)) {
                throw IOException("DASH link not allowed: ${url.scheme}://${url.host}")
            }
            chain.proceed(chain.request())
        }.build()
        val dashHttp = OkHttpDataSource.Factory(dashClient).setUserAgent(OkHttpDownloader.USER_AGENT)
        val sources = songSources(dataSource, DefaultDataSource.Factory(this, dashHttp))
        val equalizer = EqualizerProcessor()
        val loudness = LoudnessProcessor(c.spectrum)
        val spatial = SpatialProcessor()
        val tune = FineTuneProcessor()
        val style = SoundStyleProcessor()
        val sweep = SweepProcessor().also { mainSweep = it }
        val levels = LoudnessMemory(getSharedPreferences("loudness", MODE_PRIVATE))
        val renderers = object : DefaultRenderersFactory(this) {
            override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean): AudioSink =
                DefaultAudioSink.Builder(context).setEnableFloatOutput(enableFloatOutput)
                    .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams).setAudioProcessorChain(SilenceChain(soundChain(equalizer, loudness, spatial, sweep, tune, style)) { c.settings.silenceDb.value to c.settings.silenceCut.value }).build()
        }
        val player = ExoPlayer.Builder(this, renderers)
            .setMediaSourceFactory(sources)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(), true)
            .setHandleAudioBecomingNoisy(true)
            // start after 0.75 s of music instead of 2.5 s, and after 2 s (not 5) when it ran dry mid-song
            .setLoadControl(androidx.media3.exoplayer.DefaultLoadControl.Builder().setBufferDurationsMs(50_000, 50_000, 750, 2_000)
                // the size limit (12.5 MB for audio) is only ~20 s of Hi-Res FLAC; keep 50 s ahead whatever the size
                .setPrioritizeTimeOverSizeThresholds(true).build())
            .build()
        player.preloadConfiguration = ExoPlayer.PreloadConfiguration(10_000_000L)
        // Full voice listening: the phone's speech service asks for audio focus at
        // every recognizer restart, and with focus handling on the music paused or
        // ducked each time, as if someone kept calling (Kyra's phone, v0.1.55).
        // While the session runs the player ignores focus loss; the moment it ends
        // normal focus handling returns, so calls and other apps take over as always.
        scope.launch {
            com.volvasight.muvyn.ui.voice.FullVoiceSession.on.collect { listening ->
                player.setAudioAttributes(
                    AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(),
                    com.volvasight.muvyn.ui.voice.playerHandlesAudioFocus(listening),
                )
            }
        }
        c.sleepTimer.attach(player)
        c.audioTap.attach(player)
        c.audioTap.gainDb = { if (loudness.enabled) loudness.leveler.currentGainDb else null }
        scope.launch { c.settings.sameLoudness.collect { loudness.enabled = it; tailLoudness?.enabled = it } }
        scope.launch { c.settings.skipSilence.collect { player.skipSilenceEnabled = it } }
        scope.launch {
            // the sound style is a layer over the listener's own speed and pitch, never a replacement for them
            kotlinx.coroutines.flow.combine(c.settings.speed, c.settings.pitch, c.settings.soundStyle) { s, p, st -> Triple(s, p, st) }.collect { (s, p, st) ->
                player.playbackParameters = androidx.media3.common.PlaybackParameters(st.effectiveSpeed(s), st.effectivePitch(p))
            }
        }

        scope.launch {
            kotlinx.coroutines.flow.combine(c.settings.eqOn, c.settings.eqLevels, c.settings.eqShape, c.settings.compare) { on, l, shape, cmp -> (if (on && !cmp) l else null) to shape }
                .collect { (l, shape) -> equalizer.set(l, shape); tailEqualizer?.set(l, shape) }
        }
        scope.launch {
            kotlinx.coroutines.flow.combine(c.settings.mono, c.settings.spatial) { m, sp -> m to sp }.collect { (m, sp) -> spatial.set(m, sp); tailSpatial?.set(m, sp) }
        }
        scope.launch { kotlinx.coroutines.flow.combine(c.settings.tune, c.settings.compare) { t, cmp -> if (cmp) com.volvasight.muvyn.player.FineTuneSetting() else t }.collect { tune.set(it); tailTune?.set(it) } }
        scope.launch { c.settings.soundStyle.collect { style.set(it); tailStyle?.set(it) } }
        // not immediate: a wake must run after the listener that sent it has finished, never inside it
        scope.launch(Dispatchers.Main) {
            // ponytail: polls the position 20 times a second while a fade is set and music plays; a timer per song end if battery shows it
            while (true) {
                val fadeMs = c.settings.fadeSeconds.value * 1000L
                val matching = fadeMs > 0
                if (matching && join == null) join = newJoin(player, dataSource, sources, equalizer, loudness, levels)
                // null with the setting off, and whenever no join is under way: the fade below goes on as always
                val joined = join?.tick(matching)
                if (!matching && join?.idle == true) { join?.release(); join = null }
                val g = joined ?: if (fadeMs > 0) fadeGain(player.currentPosition, player.duration, fadeMs, fadeIn) else 1f
                if (g != c.sleepTimer.songGain) c.sleepTimer.songGain = g
                c.upgrader.bufferedAheadMs = if (player.isPlaying) player.totalBufferedDuration else Long.MAX_VALUE
                withTimeoutOrNull(if ((fadeMs > 0 && player.isPlaying) || join?.quick == true) 50L else 500L) { wakeTick.receive() }
            }
        }

        // a lossless (or JioSaavn) song that can't keep up: a stall is logged, and when sound doesn't come for 8 s at the
        // start, or stalls for 4 s, or stalls twice within 30 s, the song goes on from YouTube at the same moment while the
        // better copy keeps downloading for the next play
        player.addListener(object : Player.Listener {
            private var started = false
            private val stalls = ArrayDeque<Long>()
            private var watch: kotlinx.coroutines.Job? = null
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) { started = false; stalls.clear(); watch?.cancel() }
            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_READY) { started = true; watch?.cancel() }
                else if (state == Player.STATE_BUFFERING && player.playWhenReady) {
                    val id = player.currentMediaItem?.mediaId ?: return
                    if (started) {
                        android.util.Log.w("Stall", "song=$id origin=${c.songOrigin(id)} kbps=${c.streamKbps(id, player.duration.coerceAtLeast(0))} ahead=${(player.bufferedPosition - player.currentPosition) / 1000.0}s total=${player.totalBufferedDuration / 1000.0}s at=${player.currentPosition / 1000.0}s")
                        val now = System.currentTimeMillis()
                        stalls.addLast(now); while (stalls.isNotEmpty() && now - stalls.first() > 30_000) stalls.removeFirst()
                        if (stalls.size >= 2 && slowOrigin(player, id)) { fallBackToOpus(player); return }
                    }
                    watch?.cancel()
                    watch = scope.launch(Dispatchers.Main) {
                        // counted from when the link is known to be a lossless one: the lookup before it isn't the server's slowness
                        var seen = 0L
                        while (player.playbackState == Player.STATE_BUFFERING && player.currentMediaItem?.mediaId == id) {
                            if (slowOrigin(player, id)) {
                                if (seen == 0L) seen = System.currentTimeMillis()
                                else if (System.currentTimeMillis() - seen >= if (started) 4_000 else 8_000) { fallBackToOpus(player); return@launch }
                            }
                            delay(500)
                        }
                    }
                }
            }
        })
        player.addListener(object : Player.Listener {
            override fun onShuffleModeEnabledChanged(on: Boolean) {
                if (on) spreadOrder(player) else { smart = false; dropSuggestions(player) }
            }

            // repeat turned off (or to all) while the last songs play: fill the queue now, not at the next song
            override fun onRepeatModeChanged(repeatMode: Int) = appendSimilarIfNeeded(player)

            override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
                // a jump within the song or a skip with Next: no fade-in, the sound comes straight in
                if (reason == Player.DISCONTINUITY_REASON_SEEK) fadeIn = false
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                radioPausedAt = 0 // a new item starts where it should; the long-pause jump is for resuming the same station
                // only when one song runs into the next (or repeats); Next and picking a song stay instant
                fadeIn = reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO || reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT
                // also fires when repeat-one starts the song again, which is a new play
                // a live station is never a listen: no play count, no history, no stats, no level memory
                val songId = mediaItem?.mediaId?.takeUnless(::isRadioId)
                plays.restart(songId)
                // through a join the old song is still what's heard, on the tail voice, and the tick follows it; a new trim is the same listen
                if (join?.handingOver != true && !replacingSong) c.listenLog.write(listens.moved(songId, movedByListener(reason, movedByFailure)))
                movedByFailure = false
                // keep the level measured for the song that just ended, start the new one at its remembered level
                levelFor?.let { id -> loudness.lastMeasuredDb?.let { levels.put(id, it) } }
                levelFor = songId
                loudness.startSong(levelFor?.let(levels::get))
                mediaItem?.toSong()?.takeUnless { it.isRadio }?.let { song -> scope.launch(Dispatchers.Default) { c.historyRecorder.onPlayed(song) } }
                // a better copy of an earlier song is swapped in now, unless it is the song heard or the one coming next
                c.upgrader.upgradeWhenFree(setOfNotNull(mediaItem?.mediaId, player.takeIf { it.hasNextMediaItem() }?.getMediaItemAt(player.nextMediaItemIndex)?.mediaId))
                // warm the stream URLs of the next few songs, so skipping (even twice) is instant: a lossless lookup takes seconds
                var ahead = player.currentMediaItemIndex
                for (n in 1..PREFETCH_AHEAD) {
                    ahead = player.currentTimeline.getNextWindowIndex(ahead, player.repeatMode, player.shuffleModeEnabled)
                    if (ahead == C.INDEX_UNSET) break
                    val song = player.getMediaItemAt(ahead).toSong()
                    if (!song.isRadio) scope.launch(Dispatchers.Default) { c.resolver.prefetch(song, c.streamLow()) }
                }
                if (player.hasNextMediaItem()) smartTrim(player, player.getMediaItemAt(player.nextMediaItemIndex).toSong().id)
                songId?.let { smartTrim(player, it) }
                appendSimilarIfNeeded(player)
                fillSuggestions(player)
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (!isRadioId(player.currentMediaItem?.mediaId)) return
                if (!playWhenReady) radioPausedAt = android.os.SystemClock.elapsedRealtime()
                else if (radioPausedAt > 0 && shouldJumpToLive(android.os.SystemClock.elapsedRealtime() - radioPausedAt)) {
                    // back after a long pause: reload at the live edge, not minutes-old buffered radio
                    // (a plain seek in a progressive stream only reaches the stale buffer)
                    radioPausedAt = 0
                    player.stop()
                    player.prepare()
                }
            }

            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_READY) {
                    failures.onSuccess()
                    radioReconnect.reset()
                    player.currentMediaItem?.mediaId?.let(retries::reset)
                }
                // the queue ran out with no song change to trigger it: nothing is playing or next, so the finished copies go in now
                else if (state == Player.STATE_ENDED) c.upgrader.upgradeWhenFree(emptySet())
            }

            override fun onPlayerError(error: PlaybackException) {
                val id = player.currentMediaItem?.mediaId.orEmpty()
                // the cause chain says whether YouTube, the network or the file failed: what a bug report needs
                com.volvasight.muvyn.data.Log.w("player", "song=$id ${error.errorCodeName}: " + generateSequence<Throwable>(error) { it.cause }.joinToString(" <- ") { "${it.javaClass.simpleName}: ${it.message}" })
                // the copy is a DASH playlist: the song plays it through the DASH player from here on
                generateSequence<Throwable>(error) { it.cause }.filterIsInstance<DashCopyException>().firstOrNull()?.let { dash ->
                    swapSong(player, dash.songId) { it.buildUpon().setUri(dash.url).setMimeType(androidx.media3.common.MimeTypes.APPLICATION_MPD).build() }
                    return
                }
                // the player stopped all the same, so carry on; the bytes are gone, so the next song loads clean
                if (sourceChangedOnOtherSong(error, id)) {
                    player.prepare()
                    return
                }
                c.resolver.invalidate(id)
                // a live station that dropped: reconnect at the live edge a few times before giving up on it
                if (isRadioId(id) && player.playWhenReady && radioReconnectable(error.errorCode, generateSequence<Throwable>(error) { it.cause })) {
                    radioReconnect.nextPauseMs()?.let { pause ->
                        scope.launch {
                            delay(pause)
                            if (player.currentMediaItem?.mediaId == id && player.playWhenReady) {
                                player.seekToDefaultPosition()
                                player.prepare()
                            }
                        }
                        return
                    }
                }
                // the file behind the song is gone (a phone file deleted): no retry of the same address, move on below
                val missing = missingFileError(error)
                // the bytes kept for this song are cut short or mixed: forget them and the note of where they came from, and load it again once
                if (!missing && savedCopyBroken(error) && retries.allow(id)) {
                    for (key in listOf(id, id + LOW_SUFFIX, id + OPUS_SUFFIX, id + OPUS_SUFFIX + LOW_SUFFIX)) {
                        c.songCache.removeResource(key)
                        c.songCache.applyContentMetadataMutations(
                            key, androidx.media3.datasource.cache.ContentMetadataMutations().remove(SONG_SOURCE_KEY).remove(androidx.media3.datasource.cache.ContentMetadata.KEY_CONTENT_LENGTH),
                        )
                    }
                    player.prepare()
                    return
                }
                // a link the server refuses (expired, or the phone switched networks): try a fresh one once before giving up on the song
                val refused = generateSequence(error.cause) { it.cause }.any { it is HttpDataSource.InvalidResponseCodeException || it is SourceChangedException }
                // prepare only: the player keeps wanting to play or not, so a Pause tapped while the song loaded still holds
                if (refused && retries.allow(id)) {
                    // a DASH playlist's link ran out: the song is looked up again, which gives a fresh one
                    if (player.currentMediaItem?.isDash == true) { swapSong(player, id) { it.toSong().toMediaItem(it.trim) }; return }
                    player.prepare()
                    return
                }
                // a song that cannot load (blocked, removed, offline and unsaved) must not stall the queue
                val gone = generateSequence(error.cause) { it.cause }.any { it is com.volvasight.muvyn.data.source.NoAudioException }
                player.currentMediaItem?.mediaMetadata?.title?.toString()?.let { if (gone) c.events.gone.tryEmit(it) else c.events.failed.tryEmit(it) }
                if (failures.onFailure(player.mediaItemCount) && player.hasNextMediaItem()) {
                    movedByFailure = true
                    player.seekToNextMediaItem()
                    player.prepare()
                }
            }
        })
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        // notification and lock-screen cover: fetched like the app's own covers (same large size, same 50 MB cover cache),
        // so a cover already on screen shows at once, even offline. The player's own fetcher timed out and showed the app icon.
        val coverSource = ResolvingDataSource.Factory(DefaultDataSource.Factory(this, OkHttpDataSource.Factory(c.imageClient))) { spec ->
            if (spec.uri.scheme == "https") spec.withUri(android.net.Uri.parse(com.volvasight.muvyn.data.source.artAt(spec.uri.toString(), large = true))) else spec
        }
        val covers = androidx.media3.session.CacheBitmapLoader(
            androidx.media3.datasource.DataSourceBitmapLoader.Builder(this).setDataSourceFactory(coverSource).setMaximumOutputDimension(720).build(),
        )
        session = MediaSession.Builder(this, player).setSessionActivity(open).setBitmapLoader(covers)
            .setCallback(object : MediaSession.Callback {
                override fun onConnect(s: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult {
                    val builder = MediaSession.ConnectionResult.AcceptedResultBuilder(s)
                    when (tierOf(s, controller)) {
                        // the app itself: everything, its two custom commands included
                        ControllerTier.OWN -> builder.setAvailableSessionCommands(
                            MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS.buildUpon()
                                .add(SessionCommand(SMART_SHUFFLE, Bundle.EMPTY)).add(SessionCommand(SET_UPCOMING, Bundle.EMPTY)).build(),
                        )
                        // notification, lock screen, Auto, Bluetooth, headset: the usual player commands, but the
                        // app's custom commands are the app's own business
                        ControllerTier.TRUSTED -> builder.setAvailableSessionCommands(MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS)
                        // anyone else who found the exported service: transport only, no queue, no custom commands
                        ControllerTier.THIRD_PARTY -> builder
                            .setAvailableSessionCommands(SessionCommands.Builder().build())
                            .setAvailablePlayerCommands(transportCommands())
                    }
                    return builder.build()
                }

                // items from outside the app are rebuilt clean or refused: only music://song/<id> is taken, never an
                // address of the other app's choosing (see externalSongId). The app's own items pass as they are.
                override fun onAddMediaItems(s: MediaSession, controller: MediaSession.ControllerInfo, mediaItems: MutableList<MediaItem>): ListenableFuture<MutableList<MediaItem>> =
                    if (tierOf(s, controller) == ControllerTier.OWN) Futures.immediateFuture(mediaItems)
                    else cleanExternalItems(mediaItems)?.let { Futures.immediateFuture(it.toMutableList()) }
                        ?: Futures.immediateFailedFuture(IllegalArgumentException("only music://song/<id> items are accepted"))

                override fun onSetMediaItems(s: MediaSession, controller: MediaSession.ControllerInfo, mediaItems: MutableList<MediaItem>, startIndex: Int, startPositionMs: Long): ListenableFuture<MediaSession.MediaItemsWithStartPosition> =
                    if (tierOf(s, controller) == ControllerTier.OWN) Futures.immediateFuture(MediaSession.MediaItemsWithStartPosition(mediaItems, startIndex, startPositionMs))
                    else cleanExternalItems(mediaItems)?.let { Futures.immediateFuture(MediaSession.MediaItemsWithStartPosition(it, startIndex, startPositionMs)) }
                        ?: Futures.immediateFailedFuture(IllegalArgumentException("only music://song/<id> items are accepted"))

                override fun onCustomCommand(s: MediaSession, controller: MediaSession.ControllerInfo, command: SessionCommand, args: Bundle): ListenableFuture<SessionResult> {
                    if (tierOf(s, controller) != ControllerTier.OWN) {
                        return Futures.immediateFuture(SessionResult(SessionError.ERROR_PERMISSION_DENIED))
                    }
                    when (command.customAction) {
                        SMART_SHUFFLE -> {
                            smart = true
                            // already shuffled (the button steps through Shuffle first): only the suggestions are new
                            if (player.shuffleModeEnabled) fillSuggestions(player) else player.shuffleModeEnabled = true
                        }
                        // a drag (or an Undo) in Queue with shuffle on: the list stays as it is, the play order changes
                        SET_UPCOMING -> if (player.shuffleModeEnabled) {
                            val up = args.getIntArray(UPCOMING)?.toList().orEmpty()
                            withUpcoming(player.order(), player.currentMediaItemIndex, up)?.let {
                                player.setShuffleOrder(ShuffleOrder.DefaultShuffleOrder(it.toIntArray(), kotlin.random.Random.nextLong()))
                            }
                        }
                        else -> return super.onCustomCommand(s, controller, command, args)
                    }
                    return com.google.common.util.concurrent.Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                }

                // Play from the widget (or a headset) while the app was closed: pick up the last queue where it stopped.
                // A third party doesn't get to start the last queue on its own.
                override fun onPlaybackResumption(s: MediaSession, controller: MediaSession.ControllerInfo): ListenableFuture<MediaSession.MediaItemsWithStartPosition> =
                    if (tierOf(s, controller) == ControllerTier.THIRD_PARTY) Futures.immediateFailedFuture(SecurityException("not allowed"))
                    else runCatching { java.io.File(filesDir, "last_queue.json").readText() }.getOrNull()?.let(LastQueue::decode)?.let { last ->
                        player.shuffleModeEnabled = last.shuffle
                        player.repeatMode = last.repeatMode
                        com.google.common.util.concurrent.Futures.immediateFuture(
                            // a live station starts at the live edge, never at the position it stopped at last time
                            MediaSession.MediaItemsWithStartPosition(
                                last.songs.map { it.toMediaItem() }, last.index,
                                if (isRadioId(last.songs.getOrNull(last.index)?.id)) 0L else last.positionMs,
                            ),
                        )
                    } ?: com.google.common.util.concurrent.Futures.immediateFailedFuture(UnsupportedOperationException("nothing played yet"))
            })
            .build()
        // the home screen widget follows the song, play/pause and the chosen colours
        var coverFor: String? = null
        player.addListener(object : Player.Listener {
            override fun onEvents(p: Player, events: Player.Events) {
                if (!events.containsAny(
                        Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_IS_PLAYING_CHANGED, Player.EVENT_MEDIA_METADATA_CHANGED,
                        Player.EVENT_PLAY_WHEN_READY_CHANGED, Player.EVENT_PLAYBACK_STATE_CHANGED, Player.EVENT_TIMELINE_CHANGED,
                    )
                ) return
                val item = p.currentMediaItem ?: run {
                    coverFor = null
                    Widget.show(this@PlaybackService, null, "", "", false) // queue emptied: no stale song left on the widget
                    return
                }
                val m = p.mediaMetadata
                Widget.show(this@PlaybackService, item.mediaId, m.title?.toString().orEmpty(), m.artist?.toString().orEmpty(), p.isPlaying)
                if (coverFor == item.mediaId) return
                coverFor = item.mediaId
                covers.loadBitmapFromMetadata(m)?.let { f ->
                    f.addListener({
                        val b = runCatching { f.get() }.getOrNull() ?: return@addListener
                        if (p.currentMediaItem?.mediaId == item.mediaId) Widget.show(this@PlaybackService, item.mediaId, m.title?.toString().orEmpty(), m.artist?.toString().orEmpty(), p.isPlaying, b)
                    }, androidx.core.content.ContextCompat.getMainExecutor(this@PlaybackService))
                }
            }
        })
        scope.launch {
            kotlinx.coroutines.flow.combine(c.settings.theme, c.settings.accent, c.settings.accentColor, c.settings.pureBlack) { _, _, _, _ -> }
                .collect { Widget.draw(this@PlaybackService) }
        }
        scope.launch {
            var last = android.os.SystemClock.elapsedRealtime()
            while (true) {
                delay(1_000)
                val id = player.currentMediaItem?.mediaId?.takeUnless(::isRadioId)
                if (plays.tick(id, player.isPlaying, 1_000) && id != null) {
                    launch(Dispatchers.IO) { c.db.plays().count(id, System.currentTimeMillis()) }
                    player.currentMediaItem?.toSong()?.let { song -> launch(Dispatchers.IO) { c.upgrader.onHeard(song) } }
                }
                val at = android.os.SystemClock.elapsedRealtime()
                c.listenLog.write(listens.tick(join?.tailSong ?: id, player.isPlaying || join?.tailHeard == true, at - last))
                last = at
            }
        }
    }

    /** Built only when the setting is on, so with it off nothing of this exists. */
    private fun newJoin(player: ExoPlayer, dataSource: androidx.media3.datasource.DataSource.Factory, sources: androidx.media3.exoplayer.source.MediaSource.Factory, equalizer: EqualizerProcessor, loudness: LoudnessProcessor, levels: LoudnessMemory): BeatJoin {
        val c = (application as MusicApp).container
        val quiet = Dispatchers.IO.limitedParallelism(1)
        return BeatJoin(
            player,
            newTail = { item, at ->
                // its own sound chain, as a chain can't serve two players. It holds the level the song is at now and remembers nothing.
                val eq = EqualizerProcessor().apply { set(if (c.settings.eqOn.value && !c.settings.compare.value) c.settings.eqLevels.value else null, c.settings.eqShape.value) }
                val level = LoudnessProcessor().apply { enabled = c.settings.sameLoudness.value; leveler.hold(loudness.gainDb) }
                val spatial = SpatialProcessor().apply { set(c.settings.mono.value, c.settings.spatial.value) }
                val tune = FineTuneProcessor().apply { set(if (c.settings.compare.value) com.volvasight.muvyn.player.FineTuneSetting() else c.settings.tune.value) }
                val style = SoundStyleProcessor().apply { set(c.settings.soundStyle.value) }
                tailEqualizer = eq; tailLoudness = level; tailSpatial = spatial; tailTune = tune; tailStyle = style
                val sweep = SweepProcessor().also { tailSweep = it }
                val renderers = object : DefaultRenderersFactory(this@PlaybackService) {
                    override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean): AudioSink =
                        DefaultAudioSink.Builder(context).setEnableFloatOutput(enableFloatOutput)
                            .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams).setAudioProcessorChain(SilenceChain(soundChain(eq, level, spatial, sweep, tune, style)) { c.settings.silenceDb.value to c.settings.silenceCut.value }).build()
                }
                ExoPlayer.Builder(this, renderers)
                    .setMediaSourceFactory(sources)
                    // no audio focus and no session: to the system and the user there's one player
                    .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(), false)
                    .setLoadControl(androidx.media3.exoplayer.DefaultLoadControl.Builder().setBufferDurationsMs(5_000, 20_000, 250, 1_000).build())
                    .build().apply {
                        skipSilenceEnabled = player.skipSilenceEnabled
                        playbackParameters = player.playbackParameters
                        volume = 0f
                        setMediaItem(item, at)
                        prepare()
                    }
            },
            look = { item, from, to ->
                val uri = item.localConfiguration?.uri
                // a DASH playlist isn't a file the beat reader can open: no join on the beat for that song
                if (uri == null || item.isDash) null else kotlinx.coroutines.withContext(quiet) {
                    // never in the way of the song playing; this thread is shared, so it's put back after
                    val was = android.os.Process.getThreadPriority(android.os.Process.myTid())
                    android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
                    try {
                        // short enough that both songs can be read in the time before the join
                        kotlinx.coroutines.withTimeoutOrNull(15_000) { decodeStretch(dataSource, uri, item.mediaId, from, to) }
                            ?.let { d -> analyseBeats(d.mono, d.count, d.startMs)?.copy(whole = d.reachedEnd) }
                    } finally { android.os.Process.setThreadPriority(was) }
                }
            },
            scope = scope,
            fadeMs = { c.settings.fadeSeconds.value * 1000L },
            // skipping silence moves the music against the clock, so beats can't stay lined up; on data saver, nothing extra is read
            beatsAllowed = { !player.skipSilenceEnabled && !c.streamLow() },
            stopsAfterSong = { player.pauseAtEndOfMediaItems },
            sleepGain = { c.sleepTimer.sleepGain },
            wanted = { val st = c.settings.soundStyle.value; androidx.media3.common.PlaybackParameters(st.effectiveSpeed(c.settings.speed.value), st.effectivePitch(c.settings.pitch.value)) },
            wake = { wakeTick.trySend(Unit) },
            style = { TransitionStyle.of(c.settings.transition.value) },
            filter = { onTail, mode, hz -> (if (onTail) tailSweep else mainSweep)?.set(mode, hz) },
            // the song playing now is still being measured; the next one is only known from an earlier play
            matchDb = { outId, inId -> Leveler.matchDb(levels.get(outId) ?: loudness.lastMeasuredDb, levels.get(inId), c.settings.sameLoudness.value) },
        )
    }

    private fun appendSimilarIfNeeded(player: ExoPlayer, again: Boolean = false) {
        val size = player.mediaItemCount
        if (size == 0) return
        val lastId = player.getMediaItemAt(size - 1).mediaId
        if (isRadioId(lastId)) return
        if (!shouldAppend(player.currentMediaItemIndex, size, player.repeatMode, appendedFor, lastId)) return
        appendedFor = lastId
        // the seed and the queue it belongs to, taken now: the lookup takes a while, and its answer must
        // only ever land on this queue, never on whatever the listener picked meanwhile
        val seed = player.getMediaItemAt(size - 1).toSong()
        val queueIds = (0 until size).map { player.getMediaItemAt(it).mediaId }
        val c = (application as MusicApp).container
        scope.launch {
            val similar = relatedWithRetry { c.source.related(seed) }
            if (similar == null) {
                // every try failed: forget the mark, so the next song change or repeat change asks again
                if (appendedFor == lastId) appendedFor = null
                return@launch
            }
            val nowIds = (0 until player.mediaItemCount).map { player.getMediaItemAt(it).mediaId }
            if (nowIds != queueIds) {
                if (appendedFor == lastId) appendedFor = null
                if (!again) appendSimilarIfNeeded(player, again = true) // the new queue's own tail may want its similar songs
                return@launch
            }
            val queued = queueIds.toSet()
            val fresh = similar.filter { it.id !in queued }.distinctBy { it.id }.take(20)
            fresh.forEach { c.db.songs().upsert(it.toEntity()) }
            player.addMediaItems(fresh.map { it.toMediaItem() })
        }
    }

    /** The song's link comes from the lossless server or JioSaavn, and not already from the fallback. */
    private fun slowOrigin(player: ExoPlayer, id: String): Boolean {
        val c = (application as MusicApp).container
        val o = c.resolver.knownOrigin(id) ?: return false
        return o != "youtube" && player.currentMediaItem?.localConfiguration?.customCacheKey?.endsWith(OPUS_SUFFIX) != true
    }

    /** The playing song goes on from YouTube at the same moment; the better copy it was on carries on downloading. */
    private fun fallBackToOpus(player: ExoPlayer) {
        val c = (application as MusicApp).container
        val i = player.currentMediaItemIndex
        val item = player.currentMediaItem ?: return
        val song = item.toSong()
        scope.launch {
            // the better copy's link, before the fallback replaces what the resolver holds for the song
            val better = withContext(Dispatchers.Default) { runCatching { c.resolver.get(song, c.streamLow()) }.getOrNull() }
            if (player.currentMediaItemIndex != i || player.currentMediaItem?.mediaId != song.id) return@launch
            if (better != null && better.origin != "youtube") { c.upgrader.offer(song, better); c.upgrader.download(song) }
            val at = player.currentPosition
            replacingSong = true
            player.replaceMediaItem(i, song.toMediaItem(item.trim ?: trimOf(song.id), opus = true))
            replacingSong = false
            player.seekTo(i, at.coerceAtLeast(0))
        }
    }

    /**
     * Smart trim: asks the shared list about song [id] (once, then kept on the phone) and gives each of its places in the
     * queue the trim it should play with now. The song isn't held back while asking; if the answer comes after it
     * started, it goes on from the same moment, or from the new start if that moment is in the skipped talking.
     */
    private fun smartTrim(player: ExoPlayer, id: String) {
        if (isRadioId(id)) return
        val c = (application as MusicApp).container
        val song = (0 until player.mediaItemCount).map(player::getMediaItemAt).firstOrNull { it.mediaId == id }?.toSong() ?: return
        scope.launch {
            if (c.settings.smartTrim.value) c.smartTrims.lookUp(song)
            val trim = trimOf(id)
            // replacing moves a song to a random place in the shuffle order; put the order back after
            val order = if (player.shuffleModeEnabled) player.order() else null
            var changed = false
            for (i in 0 until player.mediaItemCount) {
                val item = player.getMediaItemAt(i)
                if (item.mediaId != id || item.trim == trim) continue
                changed = true
                val current = i == player.currentMediaItemIndex
                val at = player.currentPosition + (item.trim?.startMs ?: 0)
                replacingSong = current
                player.replaceMediaItem(i, item.toSong().toMediaItem(trim))
                replacingSong = false
                if (current) player.seekTo(i, (at - (trim?.startMs ?: 0)).coerceAtLeast(0))
            }
            if (changed && order != null && order.size == player.mediaItemCount) {
                player.setShuffleOrder(ShuffleOrder.DefaultShuffleOrder(order.toIntArray(), kotlin.random.Random.nextLong()))
            }
        }
    }

    /**
     * Every place of song [id] in the queue gets the item [to] makes of it, the one playing going on from the same moment
     * and the shuffle order kept; then the player starts again.
     */
    private fun swapSong(player: ExoPlayer, id: String, to: (MediaItem) -> MediaItem) {
        val order = if (player.shuffleModeEnabled) player.order() else null
        val at = player.currentPosition
        for (i in 0 until player.mediaItemCount) {
            val item = player.getMediaItemAt(i)
            if (item.mediaId != id) continue
            val current = i == player.currentMediaItemIndex
            replacingSong = current
            player.replaceMediaItem(i, to(item))
            replacingSong = false
            if (current) player.seekTo(i, at)
        }
        if (order != null && order.size == player.mediaItemCount) player.setShuffleOrder(ShuffleOrder.DefaultShuffleOrder(order.toIntArray(), kotlin.random.Random.nextLong()))
        player.prepare()
    }

    /** Queue positions in the order they will play, from [from] on, or the whole order. */
    private fun ExoPlayer.order(from: Int? = null): List<Int> {
        val t = currentTimeline
        val out = mutableListOf<Int>()
        if (t.isEmpty) return out
        var i = from ?: t.getFirstWindowIndex(shuffleModeEnabled)
        while (i != C.INDEX_UNSET && out.size < t.windowCount) { out += i; i = t.getNextWindowIndex(i, Player.REPEAT_MODE_OFF, shuffleModeEnabled) }
        return out
    }

    /** Shuffle just turned on: the song playing stays first, the rest follow in the spread-out order (see [spreadShuffle]). */
    private fun spreadOrder(player: ExoPlayer) {
        val c = (application as MusicApp).container
        scope.launch {
            val recent = runCatching { c.recentlyPlayed() }.getOrDefault(emptySet())
            val n = player.mediaItemCount
            if (!player.shuffleModeEnabled || n < 2) return@launch
            val cur = player.currentMediaItemIndex
            val rest = spreadShuffle(
                (0 until n).filter { it != cur }, { player.getMediaItemAt(it).mediaMetadata.artist?.toString().orEmpty() },
                { player.getMediaItemAt(it).mediaId in recent }, kotlin.random.Random.Default,
            )
            player.setShuffleOrder(ShuffleOrder.DefaultShuffleOrder((listOf(cur) + rest).toIntArray(), kotlin.random.Random.nextLong()))
            fillSuggestions(player)
        }
    }

    /**
     * Smart shuffle: after the last suggestion still to come, one similar song after every three of yours. Runs when it
     * is turned on and again when the suggestions ahead run low, so the mix keeps going through a long list.
     * Offline or nothing found: it just plays on like plain Shuffle.
     */
    private fun fillSuggestions(player: ExoPlayer) {
        if (!smart || filling || !player.shuffleModeEnabled || player.mediaItemCount == 0 || isRadioId(player.currentMediaItem?.mediaId)) return
        val ahead = player.order(player.currentMediaItemIndex).drop(1)
        val lastTip = ahead.indexOfLast { player.getMediaItemAt(it).isSuggested }
        if (lastTip >= 8 || ahead.size - lastTip - 1 < 3) return
        filling = true
        val seeds = (listOf(player.currentMediaItemIndex) + ahead.drop(lastTip + 1).take(2)).map { player.getMediaItemAt(it).toSong() }
        // the queue these seeds belong to: suggestions for it must not land on a queue picked meanwhile
        val queueIds = (0 until player.mediaItemCount).map { player.getMediaItemAt(it).mediaId }
        val c = (application as MusicApp).container
        scope.launch {
            try {
                val found = seeds.flatMap { s -> relatedWithRetry { c.source.related(s) }.orEmpty() }
                if (!smart || !player.shuffleModeEnabled) return@launch
                if ((0 until player.mediaItemCount).map { player.getMediaItemAt(it).mediaId } != queueIds) return@launch
                // read again after the wait: the queue may have moved on
                val order = player.order()
                val next = player.order(player.currentMediaItemIndex).drop(1)
                val stretch = next.drop(next.indexOfLast { player.getMediaItemAt(it).isSuggested } + 1)
                val queued = (0 until player.mediaItemCount).map { player.getMediaItemAt(it).mediaId }.toSet()
                val no = c.notSuggested()
                val tips = found.distinctBy { it.id }.filter { it.id !in queued && it.id !in no }.shuffled().take(stretch.size / 3)
                if (tips.isEmpty()) return@launch
                val start = player.mediaItemCount
                player.addMediaItems(tips.map { it.copy(suggested = true).toMediaItem() })
                val mixed = order.dropLast(stretch.size) + interleave(stretch, tips.indices.map { start + it })
                player.setShuffleOrder(ShuffleOrder.DefaultShuffleOrder(mixed.toIntArray(), kotlin.random.Random.nextLong()))
            } finally { filling = false }
        }
    }

    /** Shuffle off: suggestions leave the queue, except the one playing now, which finishes. */
    private fun dropSuggestions(player: ExoPlayer) {
        // ponytail: also drops suggestions already heard, so Previous can't go back to them; keep a heard set if that matters
        for (i in player.mediaItemCount - 1 downTo 0) {
            if (i != player.currentMediaItemIndex && player.getMediaItemAt(i).isSuggested) player.removeMediaItem(i)
        }
    }

    private fun tierOf(s: MediaSession, controller: MediaSession.ControllerInfo): ControllerTier = controllerTier(
        packageName = controller.packageName,
        uid = controller.uid,
        trusted = controller.isTrusted || s.isMediaNotificationController(controller) ||
            s.isAutoCompanionController(controller) || s.isAutomotiveController(controller),
        packageVerified = controller.isPackageNameVerified,
        ownPackage = packageName,
        ownUid = Process.myUid(),
    )

    /**
     * [items] from another app, rebuilt as the app's own placeholder items (title and artist kept, everything else
     * the other app attached dropped), or null when any of them isn't a plain `music://song/<id>`.
     */
    private fun cleanExternalItems(items: List<MediaItem>): List<MediaItem>? {
        val out = ArrayList<MediaItem>(items.size)
        for (item in items) {
            val id = externalSongId(item.mediaId, item.localConfiguration?.uri?.toString()) ?: return null
            val title = item.mediaMetadata.title?.toString().orEmpty()
            val artist = item.mediaMetadata.artist?.toString().orEmpty()
            out += MediaItem.Builder()
                .setMediaId(id)
                .setUri(android.net.Uri.Builder().scheme("music").authority("song").appendPath(id)
                    .appendQueryParameter("t", title).appendQueryParameter("a", artist).build())
                .setCustomCacheKey(id)
                .setMediaMetadata(MediaMetadata.Builder().setTitle(title).setArtist(artist).build())
                .build()
        }
        return out
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo) = session

    companion object {
        private const val PREFETCH_AHEAD = 3
        /** Sent by the Now playing button to turn on Smart shuffle. */
        const val SMART_SHUFFLE = "com.volvasight.muvyn.SMART_SHUFFLE"
        /** Sets what plays after the current song while shuffle is on; [UPCOMING] holds the queue positions in order. */
        const val SET_UPCOMING = "com.volvasight.muvyn.SET_UPCOMING"
        const val UPCOMING = "upcoming"
    }

    override fun onDestroy() {
        Widget.setPlaying(this, false) // the service is gone: the widget must not keep showing a pause button
        (application as MusicApp).container.listenLog.write(listens.moved(null, byListener = false))
        scope.cancel()
        join?.release()
        (application as MusicApp).container.sleepTimer.detach()
        session?.run { player.release(); release() }
        session = null
        super.onDestroy()
    }
}
