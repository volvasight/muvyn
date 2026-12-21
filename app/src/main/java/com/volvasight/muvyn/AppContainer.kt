package com.volvasight.muvyn

import com.volvasight.muvyn.data.asPrefs

import android.content.Context
import com.volvasight.muvyn.data.DownloadRepository
import com.volvasight.muvyn.data.HistoryRecorder
import com.volvasight.muvyn.data.RecentSearches
import com.volvasight.muvyn.data.Settings
import com.volvasight.muvyn.data.StreamResolver
import com.volvasight.muvyn.data.db.AppDatabase
import com.volvasight.muvyn.data.db.create
import com.volvasight.muvyn.data.source.MusicSource
import com.volvasight.muvyn.data.source.NewPipeSource
import com.volvasight.muvyn.data.source.Song
import com.volvasight.muvyn.player.PlaybackEvents
import com.volvasight.muvyn.player.PlayerController
import com.volvasight.muvyn.player.SONG_SOURCE_KEY
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient

/** The one place the app's long-lived pieces are created. */
class AppContainer(private val context: Context) {
    val filesDir: java.io.File get() = context.filesDir
    /** Warnings and crashes kept on this phone; never sent anywhere. */
    val errorLog = com.volvasight.muvyn.data.ErrorLog(java.io.File(context.filesDir, "error_log.txt"))
    /**
     * Drops a connection after 10 s unused: the phone's network silently cuts idle ones (measured: well under a
     * minute), and reusing a dead one costs a 10 s timeout per try, so a song took 20 s to start after a pause.
     */
    val client: OkHttpClient = OkHttpClient.Builder().connectionPool(okhttp3.ConnectionPool(5, 10, java.util.concurrent.TimeUnit.SECONDS)).build()
    /** Covers only: keeps up to 50 MB on disk, so a cover seen once loads instantly next time, even offline. */
    val imageClient: OkHttpClient = client.newBuilder().cache(okhttp3.Cache(java.io.File(context.cacheDir, "covers"), 50L * 1024 * 1024)).build()
    /** Songs played but not saved: up to the size chosen in Settings (1 GB at first), least recently played go first. Replays start at once and use no data. */
    @get:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    val songCache by lazy {
        androidx.media3.datasource.cache.SimpleCache(
            java.io.File(context.cacheDir, "songs"),
            settings.cacheMb.value.let { mb ->
                if (mb == 0) androidx.media3.datasource.cache.NoOpCacheEvictor() else androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor(mb * 1024L * 1024)
            },
            androidx.media3.database.StandaloneDatabaseProvider(context),
        )
    }
    val db: AppDatabase = AppDatabase.create(context)
    /** Each song's own start and end. Every queue the app or the service builds plays the trimmed part (see toMediaItem). */
    val trims = com.volvasight.muvyn.player.Trims(context.getSharedPreferences("trims", Context.MODE_PRIVATE))
    /** Talking skipped at the start and end of music videos, when the user's own trim doesn't say otherwise. */
    val smartTrims = com.volvasight.muvyn.player.SmartTrims(context.getSharedPreferences("smart_trims", Context.MODE_PRIVATE), client)
    /** The lossless server's check, run hidden by LosslessCheckHost while the app is on screen. */
    val losslessCheck = com.volvasight.muvyn.player.LosslessCheck()
    // its own file: "app" goes into backups, and a pass must not
    val playbackSession = com.volvasight.muvyn.data.source.PlaybackSession(
        client, context.getSharedPreferences("lossless_session", Context.MODE_PRIVATE).asPrefs(), losslessCheck::token,
    )
    /** HiFi, Monochrome and the listener's add-ons, in their order. Lazy: settings are made further down. */
    val addOns by lazy {
        com.volvasight.muvyn.data.source.AddOns(
            client, settings, com.volvasight.muvyn.data.source.MonochromeSource(client, log = { android.util.Log.i("lossless", it) }, session = playbackSession)::find,
            hifi = com.volvasight.muvyn.data.source.HifiSource(client, log = { android.util.Log.i("hifi", it) })::find,
            metered = { connectivity.isActiveNetworkMetered }, log = { android.util.Log.i("addons", it) },
        )
    }
    private val choosing = com.volvasight.muvyn.data.source.ChoosingSource(
        NewPipeSource(), com.volvasight.muvyn.data.source.JioSaavnSource(client)::find, { settings.jioSaavn.value },
        { addOns.inOrder() },
        losslessReady = { if (settings.monochrome.value) playbackSession.get() },
        headStartMs = { if (settings.losslessHeadStart.value) 2_000L else 0L },
        // InnerTube, for artist pages only (one browse call); search and playback stay on NewPipe as before,
        // and an artist the browse can't answer falls back to the NewPipe page
        artistBrowse = com.volvasight.muvyn.data.source.youtube.YouTubeSource(
            io.ktor.client.HttpClient(io.ktor.client.engine.okhttp.OkHttp) { engine { preconfigured = client } },
        ),
    )
    val source: MusicSource = choosing
    private val apiUserAgent = "MUVYN/${BuildConfig.VERSION_NAME} (https://github.com/volvasight/muvyn)"
    val musicBrainz = com.volvasight.muvyn.data.muvynwrapped.MusicBrainz(client, userAgent = apiUserAgent)
    val resolver = StreamResolver(source)
    /** Swaps a song's stored copy for a better one found after it started, between plays; on mobile data only when the Lossless page allows it. */
    @get:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    val upgrader by lazy {
        com.volvasight.muvyn.player.QualityUpgrader(
            songCache, choosing, resolver, context.getSharedPreferences("better_copy", Context.MODE_PRIVATE),
            mayUseData = { !connectivity.isActiveNetworkMetered || settings.upgradeOnMobileData.value }, isSaved = { db.songs().get(it)?.filePath != null },
            http = androidx.media3.datasource.okhttp.OkHttpDataSource.Factory(client).setUserAgent(com.volvasight.muvyn.data.source.OkHttpDownloader.USER_AGENT),
            client = client,
            dir = java.io.File(context.cacheDir, "upgrades"),
        )
    }
    init { choosing.onBetter = { song, stream -> upgrader.offer(song, stream) } }
    // "Play the whole song" means whole: the smart trim is turned off for that song too
    val player by lazy { PlayerController(context.applicationContext, recentlyPlayed = ::recentlyPlayed, knownKbps = ::streamKbps, knownLossless = ::streamLossless, saveTrim = { id, t -> trims[id] = t; if (t == null) smartTrims.turnOff(id) }) }
    /**
     * The playing song's bitrate for the quality label: YouTube's figure when it was looked up this run, otherwise
     * worked out from the saved file's or the cached song's size over its whole length ([wholeMs]).
     */
    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    fun streamKbps(id: String, wholeMs: Long): Int? {
        resolver.knownKbps(id, songOrigin(id))?.let { return it }
        if (wholeMs <= 0) return null
        val songs = java.io.File(context.filesDir, "songs")
        val bytes = listOf("webm", "m4a", "flac").map { java.io.File(songs, "$id.$it") }.firstOrNull { it.exists() }?.length()
            ?: androidx.media3.datasource.cache.ContentMetadata.getContentLength(songCache.getContentMetadata(id)).takeIf { it > 0 }
        return bytes?.let { (it * 8 / wholeMs).toInt() } // bits per millisecond is kbps
    }

    /**
     * The playing song's lossless bit depth and sample rate for the badge, when the source that resolved it said
     * them and that copy is the one playing (the cached origin matches, or nothing is cached, as with DASH).
     */
    fun streamLossless(id: String): Pair<Int, Int>? {
        val known = resolver.known(id)?.takeIf { it.bitDepth > 0 || it.sampleRateHz > 0 } ?: return null
        val cached = songOrigin(id)
        return if (cached == null || cached == known.origin) known.bitDepth to known.sampleRateHz else null
    }

    /** The service the playing song's cached copy came from; null when it isn't in the cache (a file on the phone). */
    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    fun songOrigin(id: String): String? =
        if (songCache.getCachedSpans(id).isEmpty()) null else songCache.getContentMetadata(id).get(SONG_SOURCE_KEY, null as String?) ?: "youtube"

    /** Songs listened to in the last 24 hours: Shuffle plays them in the second half. */
    suspend fun recentlyPlayed(): Set<String> = db.plays().playedSince(System.currentTimeMillis() - 24 * 60 * 60 * 1000L).toSet()
    /** One lyrics lookup for Now playing and Share, so a song's lyrics are fetched once. */
    val lyrics = com.volvasight.muvyn.data.LyricsSource(client, findSongs = { source.search(it) }, off = { settings.lyricsOff.value }, wordSync = { settings.lyricsWordSync.value }, embedded = { com.volvasight.muvyn.data.EmbeddedLyrics.read(context, it.id) }, captions = { source.captions(it) })
    /** Chord sheets for Now playing, looked up only when the listener turns the Chord toggle on; lazy so it costs nothing until then. */
    val chords by lazy { com.volvasight.muvyn.data.ChordSource(client) }
    val historyRecorder = HistoryRecorder(db.history(), db.songs())
    val listenLog = com.volvasight.muvyn.data.ListenLog(db.listens())
    val events = PlaybackEvents()
    val sleepTimer = com.volvasight.muvyn.player.SleepTimer()
    /**
     * A Full voice session is listening right now (never stored: it dies with the
     * app). PlaybackService watches it to shield the music from the speech
     * service's audio-focus requests at every recognizer restart.
     */
    val fullVoiceListening = kotlinx.coroutines.flow.MutableStateFlow(false)
    /** Live picture of the sound, drawn on the Equalizer page. */
    val spectrum = com.volvasight.muvyn.player.SpectrumTap()
    /** What the player says about the sound now, for the Audio pipeline sheet. */
    val audioTap = com.volvasight.muvyn.player.AudioTap()
    val autoEq = com.volvasight.muvyn.data.AutoEqSource(client, java.io.File(filesDir, "autoeq"))
    val prefs = context.getSharedPreferences("app", Context.MODE_PRIVATE)
    // its own file, left out of the phone's backup (see res/xml/backup_rules.xml): the listener's fanart.tv key
    val settings = Settings(prefs, context.getSharedPreferences("secrets", Context.MODE_PRIVATE))
        .also { s -> com.volvasight.muvyn.player.trimOf = { com.volvasight.muvyn.player.trimFor(trims[it], smartTrims[it], s.smartTrim.value) } }
    val radioBrowser = com.volvasight.muvyn.data.source.RadioBrowser(client)
    val radioFavourites = com.volvasight.muvyn.data.RadioFavourites(prefs.asPrefs())
    val artistLogos by lazy { com.volvasight.muvyn.data.muvynwrapped.ArtistLogos(client, java.io.File(context.cacheDir, "artist_logos_official"), apiUserAgent, { settings.fanartKey.value }, projectKey = BuildConfig.FANART_PROJECT_KEY) }
    /** A different key may find logos the old one couldn't, so "none found" answers are dropped. */
    fun setFanartKey(k: String) { if (k.trim() != settings.fanartKey.value) { settings.setFanartKey(k); artistLogos.forgetNoneFound() } }
    // headphones in or out, connected or gone: with Separate sound for headphones on, the sound follows. Android calls this
    // once at once with what is there, which also catches up on a change made while the app was closed.
    init {
        context.getSystemService(android.media.AudioManager::class.java).registerAudioDeviceCallback(object : android.media.AudioDeviceCallback() {
            private fun follow() = settings.useSoundSet(com.volvasight.muvyn.player.soundSetFor(com.volvasight.muvyn.player.outputInfo(context).kind))
            override fun onAudioDevicesAdded(added: Array<out android.media.AudioDeviceInfo>?) = follow()
            override fun onAudioDevicesRemoved(removed: Array<out android.media.AudioDeviceInfo>?) = follow()
        }, android.os.Handler(android.os.Looper.getMainLooper()))
    }
    // A switch for Lossless or JioSaavn takes effect at once: links remembered from before are dropped, and when a better
    // source was just allowed, songs kept from a poorer one are forgotten so they come again from the better one.
    init {
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO).launch {
            var before: Int? = null
            kotlinx.coroutines.flow.combine(settings.hifi, settings.monochrome, settings.jioSaavn, settings.addOns) { _, _, _, _ -> choosing.bestRank() }.distinctUntilChanged().collect { now ->
                val was = before
                if (was != null) { resolver.clear(); if (now > was) upgrader.forgetBelow(now) }
                before = now
            }
        }
    }
    val updates = com.volvasight.muvyn.data.Updates(context.applicationContext, client, prefs, BuildConfig.VERSION_NAME)
    val localMusic = com.volvasight.muvyn.data.LocalMusic(context.applicationContext, settings.hideNonMusic)
    val downloads = DownloadRepository(context.filesDir, client, resolver, db.songs(), lowQuality = { settings.saveLow.value }, normalOrigin = { if (settings.jioSaavn.value) "saavn" else "youtube" })
        .also { com.volvasight.muvyn.data.SavingService.follow(context.applicationContext, it, kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Main)) }
    val bulkSave = com.volvasight.muvyn.data.BulkSave(
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO),
        { s, normal -> downloads.save(s, normal, quiet = true) }, // the batch sends one message for all its failures
        { songId -> downloads.state(songId).first { it !is com.volvasight.muvyn.data.DownloadState.Waiting && it !is com.volvasight.muvyn.data.DownloadState.Downloading } },
        { com.volvasight.muvyn.data.exportSong(context.applicationContext, db.songs(), it) },
    )
    private val connectivity = context.getSystemService(android.net.ConnectivityManager::class.java)
    val restoreQueue = com.volvasight.muvyn.data.RestoreQueue(context.getSharedPreferences("restore_pending", Context.MODE_PRIVATE), db.songs(), downloads::save, { connectivity.isActiveNetworkMetered })
    val backups = com.volvasight.muvyn.data.Backups(db.backup(), prefs, context.getSharedPreferences("trims", Context.MODE_PRIVATE), restoreQueue, BuildConfig.VERSION_NAME, covers = java.io.File(context.filesDir, "playlist_covers"), playlistLogos = java.io.File(context.filesDir, "playlist_logos"), artistLogos = java.io.File(context.filesDir, "artist_logos"))

    /** Data saver is on and the phone is on mobile data (or any connection that counts data). */
    fun streamLow(): Boolean = settings.dataSaver.value && connectivity.isActiveNetworkMetered
    /** Fetches the links of songs likely to be tapped next; not with data saver on mobile data. */
    fun warm(songs: List<Song>) { if (!streamLow()) resolver.warm(songs) }
    /** Songs marked "Not this song": Smart shuffle never suggests them again. */
    fun notSuggested(): Set<String> = prefs.getStringSet("not_suggested", null).orEmpty()
    fun setNotSuggested(id: String, no: Boolean) {
        prefs.edit().putStringSet("not_suggested", if (no) notSuggested() + id else notSuggested() - id).apply()
        if (no) forYou.dontSuggest(id)
    }
    /** The For you row on Home. */
    val forYou: com.volvasight.muvyn.data.ForYouShelf by lazy {
        com.volvasight.muvyn.data.ForYouShelf(db, source, prefs.asPrefs(), settings, ::notSuggested,
            kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO)).also { it.start() }
    }
    /**
     * Home's browse shelves (because you listened, new from your artists, trending in Indonesia). Lazy and asked
     * only once Home is on screen, so starting the app never waits on them; data saver keeps them to what is kept.
     */
    val homeShelves: com.volvasight.muvyn.data.HomeShelves by lazy {
        com.volvasight.muvyn.data.HomeShelves(source, prefs.asPrefs(), settings, ::notSuggested, ::streamLow,
            kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO))
    }
    val recentSearches = RecentSearches(prefs.getString("recent_searches", "").orEmpty().split('\n').filter { it.isNotEmpty() }) {
        prefs.edit().putString("recent_searches", it.joinToString("\n")).apply()
    }
}
