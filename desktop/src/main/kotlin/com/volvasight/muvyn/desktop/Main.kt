package com.volvasight.muvyn.desktop

import com.volvasight.muvyn.data.discord.DISCORD_APP_ID
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.window.Tray
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.ApplicationScope
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.volvasight.muvyn.data.StreamResolver
import com.volvasight.muvyn.data.source.MusicSource
import com.volvasight.muvyn.data.source.NewPipeSource
import com.volvasight.muvyn.player.MusicPlayer
import com.volvasight.muvyn.data.source.OkHttpDownloader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.conflate
import okhttp3.OkHttpClient
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.localization.Localization
import java.io.File
import kotlinx.coroutines.flow.first
import java.util.concurrent.TimeUnit

/** Where the desktop app keeps its files: $XDG_DATA_HOME/muvyn, else ~/.local/share/muvyn; %APPDATA%\muvyn on Windows. */
fun dataDir(): File = File(Platform.dataRoot(), "muvyn").also { it.mkdirs() }

/** What the screens use. The real one is built by [productionServices]; tests build their own. */
class Services(
    val scope: CoroutineScope, val source: MusicSource, val library: Library, val player: MusicPlayer, val setVolume: (Int) -> Unit,
    /** Lyrics for a song; null when no source has them. */
    val lyrics: suspend (com.volvasight.muvyn.data.source.Song) -> com.volvasight.muvyn.data.Lyrics? = { null },
    /** Stops the player and closes the database, before the window is built again. */
    val close: () -> Unit = {},
    /** Null in tests that have no real player. */
    val sleep: SleepTimer? = null,
    /** Played songs kept on this computer; null in tests. */
    val replay: ReplayStore? = null,
    /** The song heard (what mpv reads) and where it is in it, in ms; null when nothing plays or in tests. */
    val listening: () -> Pair<String, Long>? = { null },
    /** Starts looking up release years for played songs, for Muvyn Wrapped; nothing in tests. */
    val lookUpYears: () -> Unit = {},
    /** A line to show over the player bar: a song that couldn't load. Nothing in tests. */
    val notice: kotlinx.coroutines.flow.StateFlow<String?> = kotlinx.coroutines.flow.MutableStateFlow(null),
    /** Headphones or speakers, as the sound server says; null when it can't tell, and in tests. */
    val output: kotlinx.coroutines.flow.StateFlow<SoundOutput?> = kotlinx.coroutines.flow.MutableStateFlow(null),
    /** The playing song's path through mpv, for the Sound path panel; empty in tests. */
    val sound: kotlinx.coroutines.flow.StateFlow<MpvSound> = kotlinx.coroutines.flow.MutableStateFlow(MpvSound()),
    /** Songs whose better copy is on its way for the next play: id to its source. */
    val betterComing: kotlinx.coroutines.flow.StateFlow<Map<String, String>> = kotlinx.coroutines.flow.MutableStateFlow(emptyMap()),
    /** Short playlist links: make one from a playlist, open one from its code. Tests swap in fakes. */
    val linkMake: suspend (String, List<com.volvasight.muvyn.data.source.Song>) -> com.volvasight.muvyn.data.PlaylistLink.Made = { name, songs -> com.volvasight.muvyn.data.PlaylistLink.make(library.client, name, songs) },
    val linkOpen: suspend (String) -> com.volvasight.muvyn.data.ShareText.Shared? = { com.volvasight.muvyn.data.PlaylistLink.open(library.client, it) },
    /** Monochrome and the listener's add-ons; null in tests. */
    val addOns: com.volvasight.muvyn.data.source.AddOns? = null,
) {
    /** Set by the window: bring it to the front (the media widget's "open"), and quit. */
    var raise: () -> Unit = {}
    var quit: () -> Unit = {}
    /** Media keys and the desktop's player widget; null without a D-Bus session. */
    var mpris: Mpris? = null
    /** Your own Discord bot; null in tests that have none. */
    var discordBot: com.volvasight.muvyn.desktop.bot.DiscordBot? = null

    /** Songs from the picked artists, kept for the run so Home doesn't reshuffle. */
    val artistSongs = com.volvasight.muvyn.data.ArtistSongs(source)

    /** A message over the player bar, with an optional button ("View", "Try again"); set by [showToast]. */
    var toast by androidx.compose.runtime.mutableStateOf<Toast?>(null)
    /** Set by the window: opens the Saving page (the "View" on the start message). */
    var openSaving: () -> Unit = {}
    /** The song picks of the open page while picking; Esc leaves them. */
    var picks by androidx.compose.runtime.mutableStateOf<Picks?>(null)
    /** A bulk save waiting on the Lossless question. */
    var losslessAsk by androidx.compose.runtime.mutableStateOf<LosslessAsk?>(null)

    /** A song or playlist whose Share dialog is open, from any menu. */
    var sharing by androidx.compose.runtime.mutableStateOf<ShareTarget?>(null)

    /** Playlists brought in from Spotify or YouTube. Lives with the window, so changing pages doesn't stop an import. */
    val importer = com.volvasight.muvyn.ui.playlists.PlaylistImport(scope, { com.volvasight.muvyn.data.SpotifyImport.fetch(library.client, it) }, source, library.db.playlists(), library.db.songs())
}

fun productionServices(): Services {
    // idle connections are dropped after 10 s: some networks silently end them, as on the phone
    val client = OkHttpClient.Builder().connectionPool(okhttp3.ConnectionPool(5, 10, TimeUnit.SECONDS)).build()
    Covers.client = client
    NewPipe.init(OkHttpDownloader(client), Localization("en", "US"))
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    lateinit var library: Library
    // a song's sound from Monochrome (lossless) or JioSaavn when turned on and sure of the match, else YouTube
    // set once the settings are open, a few lines down
    var addOns: com.volvasight.muvyn.data.source.AddOns? = null
    val source = com.volvasight.muvyn.data.source.ChoosingSource(
        NewPipeSource(), com.volvasight.muvyn.data.source.JioSaavnSource(client)::find, { library.settings.jioSaavn.value }, { addOns?.inOrder().orEmpty() },
    )
    val resolver = StreamResolver(source, scope)
    val dir = dataDir()
    library = Library.open(dir, client, resolver)
    val settings = library.settings
    addOns = com.volvasight.muvyn.data.source.AddOns(
        client, settings, com.volvasight.muvyn.data.source.MonochromeSource(client, log = { System.err.println("${java.time.LocalTime.now().withNano(0)} lossless: $it") })::find,
        metered = { false }, log = { System.err.println("${java.time.LocalTime.now().withNano(0)} add-on: $it") },
    )
    // MUVYN_MPV_ARGS="--ao=null" turns the sound off, for tests
    val args = System.getenv("MUVYN_MPV_ARGS")?.split(' ')?.filter { it.isNotBlank() }.orEmpty()
    val replay = ReplayStore(client, scope, File(dir, "replay")) { settings.cacheMb.value }
    lateinit var better: BetterCopies
    val player = MpvPlayer(resolver, scope, File(dir, "last_queue.json"), args, localFile = library::localFile, recorder = library.recorder, trims = library.trims,
        smartTrims = library.smartTrims, smartTrimOn = { settings.smartTrim.value }, fadeSeconds = { settings.fadeSeconds.value }, transition = { settings.transition.value },
        playFrom = { song, s, alongside -> replay.open(song.id, s.origin, s.url, alongside, s.isDash) },
        related = source::related, notSuggested = library::notSuggested, beatsAllowed = { !settings.skipSilence.value },
        keptCopy = { id, alongside -> better.installBeforePlay(id); replay.best(id, alongside) }, onHeard = { s, o -> better.onHeard(s, o) }, onSongChange = { better.upgradeWhenFree(it) },
        onFellBack = { s, b -> if (b != null) { better.offer(s, b); better.download(s) } },
        // the retry in BetterCopies then puts a waiting better copy of the song before in place within 5 s
        onFadeDone = replay::fadedOut,
    )
    // a lossless or JioSaavn copy that answers after the song started is fetched for the next play
    better = BetterCopies(client, source, replay, { player.bufferedAheadMs }, scope)
    source.onBetter = better::offer
    scope.launch { kotlinx.coroutines.flow.combine(settings.speed, settings.pitch, ::Pair).collect { (s, p) -> player.setSpeedPitch(s, p) } }
    scope.launch { settings.sameLoudness.collect { player.setFilter("loud", if (it) Sound.LOUDNESS else null) } }
    // a drag changes the levels many times a second; mpv gets the latest at most ten times a second
    scope.launch {
        // Compare hears the music without the equalizer and the tuning, as on the phone
        kotlinx.coroutines.flow.combine(settings.eqOn, settings.eqLevels, settings.eqShape, settings.compare) { on, l, shape, cmp -> if (on && !cmp) Sound.equalizer(l, shape) else null }.conflate()
            .collect { player.setFilter("eq", it); kotlinx.coroutines.delay(100) }
    }
    // headphones and speakers keep their own sound, when that is on: the set follows the output as it changes
    val output = SoundOutputWatch(scope).output
    scope.launch {
        kotlinx.coroutines.flow.combine(output, settings.perDevice, player.inDiscord) { o, on, discord -> Triple(o, on, discord) }.collect { (o, on, discord) ->
            // in Discord the listeners hear it on their own devices: the speakers' set, not your headphones'
            if (on && discord) settings.useSoundSet(com.volvasight.muvyn.data.Settings.SPEAKER)
            else if (o != null && on) settings.useSoundSet(if (o.headphones) com.volvasight.muvyn.data.Settings.HEADPHONES else com.volvasight.muvyn.data.Settings.SPEAKER)
        }
    }
    scope.launch(Dispatchers.IO) {
        val afs = Sound.available()
        kotlinx.coroutines.flow.combine(settings.tune, settings.compare) { t, cmp -> if (cmp) null else Sound.tune(t) { afs.isEmpty() || it in afs } }.conflate()
            .collect { player.setFilter("tune", it); kotlinx.coroutines.delay(100) }
    }
    scope.launch { settings.mono.collect { player.setFilter("mono", if (it) Sound.MONO else null) } }
    scope.launch { settings.spatial.collect { player.setFilter("space", it?.let(Sound::spatial)); kotlinx.coroutines.delay(100) } }
    // a new strength is heard at once: the filter is set again, as when it is turned on
    scope.launch {
        kotlinx.coroutines.flow.combine(settings.skipSilence, settings.silenceDb, settings.silenceCut) { on, db, cut -> if (on) Sound.skipQuiet(db, cut) else null }
            .conflate().collect { player.setFilter("quiet", it); kotlinx.coroutines.delay(100) }
    }
    // a song already looked up keeps its old source; forget the links so the next play asks again
    scope.launch { kotlinx.coroutines.flow.combine(settings.jioSaavn, settings.monochrome, settings.addOns, ::Triple).drop(1).collect { resolver.clear() } }
    val brainz = com.volvasight.muvyn.data.muvynwrapped.MusicBrainz(client, userAgent = "MUVYN/$APP_VERSION (https://github.com/volvasight/muvyn)")
    lateinit var services: Services
    services = Services(scope, source, library, player, player::setVolume, lyrics = { library.lyrics.get(it, library.settings.lyricsPick.value[it.id]) }, close = { services.mpris?.close(); player.close(); replay.close(); library.db.close() }, sleep = SleepTimer(scope, player), replay = replay, listening = player::listening,
        lookUpYears = { lookUpSongYears(library, scope, brainz) }, notice = player.notice, output = output, sound = player.sound, betterComing = better.coming, addOns = addOns)
    services.lookUpYears()
    library.forYou = com.volvasight.muvyn.data.ForYouShelf(library.db, source, library.prefs, settings, library::notSuggested, scope).also { it.start() }
    scope.launch { library.musicFolder.refresh() }
    library.updates.checkDaily()
    // media keys and the desktop's player widget go through D-Bus, which only Linux has
    if (Platform.isLinux) services.mpris = Mpris.start(player, scope, player::setVolume, raise = { services.raise() }, quit = { services.quit() })
    // your own Discord bot: on with the switch; while it is in a voice channel the speakers' sound set is used, as the bot's listeners don't wear your headphones
    val botRules = com.volvasight.muvyn.desktop.bot.BotRulesStore(File(dir, "discord-bot-rules.json"))
    fun botServer(id: String) = services.discordBot?.servers?.value?.firstOrNull { it.id == id }
    val bot = com.volvasight.muvyn.desktop.bot.DiscordBot(
        com.volvasight.muvyn.desktop.bot.BotTokenStore(File(dir, "discord-bot.token")),
        com.volvasight.muvyn.desktop.bot.BotCommands(player, source::search, playlists = {
            val saved = "Saved songs" to suspend { library.db.songs().observeSaved().first().map { it.toSong() } }
            listOf(saved) + library.db.playlists().observePlaylists().first().map { p -> p.name to suspend { library.db.playlists().observeSongs(p.id).first().map { it.toSong() } } }
        }, place = { services.discordBot?.place }, isLive = { services.discordBot?.cardIsLive(it) == true },
            rules = botRules::get, owners = { services.discordBot?.owners.orEmpty() },
            channels = { id -> botServer(id)?.let { s -> (s.text + s.voice).map { it.id }.toSet() }.orEmpty() },
            voiceName = { s, c -> botServer(s)?.voice?.firstOrNull { it.id == c }?.name }),
        playInto = player::playInto, scope = scope,
        rules = botRules, pause = player::pause, player = player,
    )
    scope.launch { library.discordBot.collect { if (it) bot.start() else bot.stop() } }
    // a start that failed turns the switch back off; its reason stays on screen
    scope.launch { bot.status.collect { if (it is com.volvasight.muvyn.desktop.bot.BotStatus.Failed) library.setDiscordBot(false) } }
    services.discordBot = bot
    if (DISCORD_APP_ID.isNotEmpty()) scope.discordPresence(player, library.discord)
    return services
}

/** The voice channel your bot plays into, or null when it is in none. */
@androidx.compose.runtime.Composable
fun discordChannel(services: Services): String? {
    val status = services.discordBot?.status ?: return null
    return (status.collectAsState().value as? com.volvasight.muvyn.desktop.bot.BotStatus.InVoice)?.channel
}

/** The app's messages also go to last.log, written anew each start: opened from a menu, it has no terminal to show them. */
private fun keepLog() = runCatching {
    val file = java.io.FileOutputStream(File(dataDir(), "last.log"))
    val terminal = System.err
    System.setErr(java.io.PrintStream(object : java.io.OutputStream() {
        override fun write(b: Int) { terminal.write(b); file.write(b) }
        override fun write(b: ByteArray, off: Int, len: Int) { terminal.write(b, off, len); file.write(b, off, len) }
        override fun flush() { terminal.flush(); file.flush() }
    }, true))
}

fun main() {
    keepLog()
    com.volvasight.muvyn.desktop.bot.loadVoiceEncryption()
    window()
}

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
private fun window() = application {
    com.volvasight.muvyn.data.AppVersion.name = desktopVersion
    // a restored backup changes every setting: the window is built again from the files
    var generation by remember { mutableStateOf(0) }
    androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.window.LocalWindowExceptionHandlerFactory provides LoggedErrors) { key(generation) {
        val started = remember { runCatching { productionServices() }.onFailure { System.err.println("${java.time.LocalTime.now().withNano(0)} start failed:"); it.printStackTrace() } }
        val services = started.getOrNull()
        var restarting by remember { mutableStateOf(false) }
        if (services == null) StartFailedWindow(started.exceptionOrNull())
        else {
            MainWindow(services, restarting, restart = { restarting = true })
            // the old screens leave first: one last redraw of them would read from the closed database and crash
            if (restarting) LaunchedEffect(Unit) { services.close(); generation++ }
        }
    } }
}

/** A crash inside a window still shows Compose's error box, but its full story goes to last.log first, so a report can say where. */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
private object LoggedErrors : androidx.compose.ui.window.WindowExceptionHandlerFactory {
    override fun exceptionHandler(window: java.awt.Window) = androidx.compose.ui.window.WindowExceptionHandler { e ->
        System.err.println("${java.time.LocalTime.now().withNano(0)} window crashed ($APP_VERSION, ${System.getProperty("os.name")}):")
        e.printStackTrace()
        androidx.compose.ui.window.DefaultWindowExceptionHandlerFactory.exceptionHandler(window).onException(e)
    }
}

@androidx.compose.runtime.Composable
private fun ApplicationScope.StartFailedWindow(error: Throwable?) {
    Window(onCloseRequest = ::exitApplication, title = "MUVYN", state = rememberWindowState(size = DpSize(720.dp, 480.dp))) {
        MuvynTheme { StartFailed(error) }
    }
}

@androidx.compose.runtime.Composable
private fun ApplicationScope.MainWindow(services: Services, restarting: Boolean, restart: () -> Unit) {
    // with "keep playing in the tray" on, the close button hides the window and the music goes on; Quit in Settings stops it.
    // Off (the default), closing quits. The tray's own menu can't be trusted: on KDE it never opens.
    val keepInTray by services.library.keepInTray.collectAsState()
    val trayOk = remember { androidx.compose.ui.window.isTraySupported } && keepInTray
    var shown by remember { mutableStateOf(true) }
    val icon = androidx.compose.ui.graphics.vector.rememberVectorPainter(Logo.image)
    if (trayOk && !restarting) {
        val st by services.player.state.collectAsState()
        Tray(
            androidx.compose.ui.graphics.vector.rememberVectorPainter(if (Platform.isLinux) Logo.tray else Logo.image), tooltip = "MUVYN", onAction = { shown = true; services.raise() },
            menu = {
                Item("Open MUVYN", onClick = { shown = true; services.raise() })
                Item(if (st.wantsPlay) "Pause" else "Play", onClick = { services.player.toggle() })
                Item("Next", onClick = { services.player.next() })
                Separator()
                Item("Quit", onClick = { services.quit() })
            },
        )
    }
    val windowState = rememberWindowState(size = DpSize(1280.dp, 800.dp))
    val before = remember { arrayOf(androidx.compose.ui.window.WindowPlacement.Floating) }
    Window(
        visible = shown, onCloseRequest = { if (trayOk) shown = false else { services.close(); exitApplication() } }, title = "MUVYN", icon = icon,
        state = windowState, onPreviewKeyEvent = { fullScreenKey(it, windowState, before, esc = false) },
        // Esc leaves full screen only when nothing in the window wanted it (the shortcut list, the queue, a panel)
        onKeyEvent = { fullScreenKey(it, windowState, before, esc = true) },
    ) {
        LaunchedEffect(services) {
            services.raise = { shown = true; window.toFront(); window.requestFocus() }
            services.quit = { services.close(); exitApplication() }
        }
        window.minimumSize = java.awt.Dimension(900, 600)
        // on a Mac the app is drawn under the title bar, with only the three round buttons left on top of it, so the bar is
        // as dark as the app and not the system's white; room is kept for the buttons, except in full screen
        if (Platform.isMac) remember(window) {
            window.rootPane.putClientProperty("apple.awt.fullWindowContent", true)
            window.rootPane.putClientProperty("apple.awt.transparentTitleBar", true)
            window.rootPane.putClientProperty("apple.awt.windowTitleVisible", false)
        }
        val mac = Platform.isMac && windowState.placement != androidx.compose.ui.window.WindowPlacement.Fullscreen
        if (!restarting) ApplyTheme(services)
        MuvynTheme {
            androidx.compose.foundation.layout.Box(Modifier.fillMaxSize().background(Palette.bg).padding(top = if (mac) 28.dp else 0.dp)) {
                if (!restarting) App(services, restart = restart, today = remember { java.time.LocalDate.now() })
            }
        }
    }
}

/**
 * Full screen: F11 turns it on and off (on a Mac also Ctrl ⌘ F, its own shortcut), Esc leaves it. The window's earlier
 * size, or maximized, comes back on leaving ([before] keeps it).
 */
private fun fullScreenKey(e: androidx.compose.ui.input.key.KeyEvent, state: androidx.compose.ui.window.WindowState, before: Array<androidx.compose.ui.window.WindowPlacement>, esc: Boolean): Boolean {
    if (e.type != KeyEventType.KeyDown) return false
    val full = state.placement == androidx.compose.ui.window.WindowPlacement.Fullscreen
    val toggle = !esc && (e.key == Key.F11 || (Platform.isMac && e.key == Key.F && e.isCtrlPressed && e.isMetaPressed))
    if (!toggle && !(esc && full && e.key == Key.Escape)) return false
    if (full) state.placement = before[0]
    else { before[0] = state.placement; state.placement = androidx.compose.ui.window.WindowPlacement.Fullscreen }
    return true
}

/** What the window says when the app can't start, in plain words with the one thing to do. */
@androidx.compose.runtime.Composable
fun StartFailed(error: Throwable?) {
    val missing = error is MpvMissing || error?.cause is MpvMissing
    androidx.compose.foundation.layout.Column(
        // mpv's own words can run long: the text scrolls, and can be selected to copy into a bug report
        androidx.compose.ui.Modifier.fillMaxSize().background(Palette.bg).verticalScroll(androidx.compose.foundation.rememberScrollState()).padding(40.dp),
        verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
    ) {
        androidx.compose.material3.Text(if (missing) "MUVYN needs mpv" else "MUVYN couldn't start", fontSize = 28.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
        androidx.compose.foundation.text.selection.SelectionContainer { androidx.compose.material3.Text(
            if (missing && Platform.isWindows) "MUVYN plays music through mpv, which should come inside MUVYN, and it can't be started. Install MUVYN again, or put mpv.exe next to MUVYN's own files."
            else if (missing && Platform.isMac) "MUVYN plays music through mpv, which should come inside MUVYN, and it can't be started. Download MUVYN again and drag it into Applications."
            else if (missing) "MUVYN plays music through mpv, and mpv isn't installed. Install it with your package manager, for example:\n\n    sudo pacman -S mpv\n    sudo apt install mpv\n\nThen open MUVYN again."
            else "Something went wrong while starting: ${error?.message ?: "unknown error"}",
            color = Palette.ink2, fontSize = 15.sp, lineHeight = 22.sp, modifier = androidx.compose.ui.Modifier.padding(top = 14.dp),
        ) }
    }
}

/** Runs [block] when Enter is pressed in a text field. */
fun Modifier.onEnter(block: () -> Unit): Modifier = onKeyEvent { if (it.type == KeyEventType.KeyDown && it.key == Key.Enter) { block(); true } else false }
