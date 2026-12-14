package id.volvasight.muvyn

import androidx.lifecycle.createSavedStateHandle
import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.ui.input.nestedscroll.nestedScroll
import id.volvasight.muvyn.ui.FadeBarSpec
import id.volvasight.muvyn.ui.SlideOverlay
import id.volvasight.muvyn.ui.FadeBar
import id.volvasight.muvyn.ui.BarTab
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.WindowInsets
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.flow.map
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import android.net.Uri
import id.volvasight.muvyn.data.source.PageLink
import id.volvasight.muvyn.data.source.SearchType
import id.volvasight.muvyn.data.source.Song
import id.volvasight.muvyn.ui.home.PageActions
import id.volvasight.muvyn.ui.home.MOODS
import id.volvasight.muvyn.ui.home.Mood
import id.volvasight.muvyn.ui.home.MoodScreen
import id.volvasight.muvyn.ui.home.MoodViewModel
import id.volvasight.muvyn.ui.home.PageScreen
import id.volvasight.muvyn.ui.home.PageViewModel
import id.volvasight.muvyn.ui.AddToPlaylistSheet
import id.volvasight.muvyn.ui.Icons
import id.volvasight.muvyn.ui.MenuAction
import id.volvasight.muvyn.ui.SongMenuSheet
import id.volvasight.muvyn.ui.SleepTimerSheet
import id.volvasight.muvyn.player.SleepState
import id.volvasight.muvyn.player.clockText
import id.volvasight.muvyn.player.Trim
import id.volvasight.muvyn.player.canEndAt
import id.volvasight.muvyn.player.canStartAt
import id.volvasight.muvyn.player.clipText
import id.volvasight.muvyn.ui.components.LocalImageClient
import id.volvasight.muvyn.ui.goToTab
import id.volvasight.muvyn.ui.components.MiniPlayer
import id.volvasight.muvyn.ui.home.HomeScreen
import id.volvasight.muvyn.ui.home.HomeViewModel
import id.volvasight.muvyn.ui.home.SearchScreen
import id.volvasight.muvyn.ui.settings.SettingsScreen
import id.volvasight.muvyn.ui.settings.SettingsViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import id.volvasight.muvyn.ui.nowplaying.KeepScreenOn
import id.volvasight.muvyn.ui.nowplaying.NowPlayingContent
import id.volvasight.muvyn.player.hasOutputPicker
import id.volvasight.muvyn.player.showOutputPicker
import id.volvasight.muvyn.ui.nowplaying.NowPlayingViewModel
import id.volvasight.muvyn.ui.playlists.NameDialog
import id.volvasight.muvyn.ui.playlists.PlaylistDetailScreen
import id.volvasight.muvyn.ui.playlists.PlaylistsScreen
import id.volvasight.muvyn.ui.playlists.PlaylistsViewModel
import id.volvasight.muvyn.ui.playlists.ImportViewModel
import id.volvasight.muvyn.data.SpotifyImport
import id.volvasight.muvyn.data.PlaylistLink
import id.volvasight.muvyn.data.ShareText
import id.volvasight.muvyn.ui.share.ImportSharedPage
import id.volvasight.muvyn.ui.share.MakePicturePage
import id.volvasight.muvyn.ui.share.SharePlaylistSheet
import id.volvasight.muvyn.ui.share.ShareSongSheet
import id.volvasight.muvyn.ui.share.ShareTarget
import kotlinx.coroutines.launch
import id.volvasight.muvyn.ui.saved.SavedScreen
import id.volvasight.muvyn.data.source.isLocal
import id.volvasight.muvyn.data.source.isRadio
import id.volvasight.muvyn.data.source.toStation
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import id.volvasight.muvyn.ui.saved.SavedViewModel
import id.volvasight.muvyn.ui.theme.MusicTheme
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource

object Routes {
    const val LISTEN = "listen"
    const val SEARCH = "search"
    const val SETTINGS = "settings"
    const val EQUALIZER = "settings/equalizer"
    const val STORAGE = "settings/storage"
    const val SETTINGS_SOUND = "settings/sound"
    const val SETTINGS_LOSSLESS = "settings/lossless"
    const val SETTINGS_LOOK = "settings/look"
    const val SETTINGS_PHONE = "settings/phone"
    const val SETTINGS_LYRICS = "settings/lyrics"
    const val SETTINGS_HISTORY = "settings/history"
    const val SETTINGS_ABOUT = "settings/about"
    const val SETTINGS_CHANGELOG = "settings/changelog"
    const val SAVED = "saved"
    const val PLAYLISTS = "playlists"
    const val PLAYLIST = "playlist/{id}"
    fun playlist(id: Long) = "playlist/$id"
    const val PAGE = "page?type={type}&url={url}&name={name}&by={by}&art={art}"
    fun page(l: PageLink) = "page?type=${l.type.name}&url=${Uri.encode(l.url)}&name=${Uri.encode(l.name)}&by=${Uri.encode(l.by)}&art=${Uri.encode(l.thumbnailUrl.orEmpty())}"
    const val MOOD = "mood?name={name}"
    const val LISTENING = "listening"
    const val MUVYN_WRAPPED = "muvynwrapped"
    const val RADIO = "radio"
    const val SAVING = "saving"
    fun mood(m: Mood) = "mood?name=${Uri.encode(m.name)}"
}

private val barTabs = listOf(
    BarTab(Routes.LISTEN, "Home", Icons.Home),
    BarTab(Routes.SEARCH, "Search", Icons.Search),
    BarTab(Routes.SAVED, "Saved", Icons.Saved),
    BarTab(Routes.PLAYLISTS, "Playlists", Icons.List),
)

class MainActivity : ComponentActivity() {
    /** Text another app shared with MUVYN, until the app has read it. */
    private val shared = mutableStateOf<String?>(null)

    private fun sharedText(intent: Intent?) = when (intent?.action) {
        Intent.ACTION_SEND -> intent.getStringExtra(Intent.EXTRA_TEXT)
        Intent.ACTION_VIEW -> intent.dataString // a tapped playlist link
        else -> null
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        sharedText(intent)?.let { shared.value = it }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // the manifest's starting theme only paints the splash; the app itself keeps the plain theme
        setTheme(android.R.style.Theme_DeviceDefault_NoActionBar)
        super.onCreate(savedInstanceState)
        // only on a fresh start: after turning the phone the same message would be read again
        if (savedInstanceState == null) shared.value = sharedText(intent)
        val splash = if (id.volvasight.muvyn.ui.shouldPlaySplash(savedInstanceState == null, splashPlayed, id.volvasight.muvyn.ui.components.animationsOff(this))) id.volvasight.muvyn.ui.SplashStart() else null
        splashPlayed = true
        if (splash != null && Build.VERSION.SDK_INT >= 31) splashScreen.setOnExitAnimationListener { view ->
            // our first frame already draws the same logo: note where Android put its icon, and take the system's splash away at once
            view.iconView?.let { icon ->
                val at = IntArray(2).also { icon.getLocationInWindow(it) }
                splash.icon.value = androidx.compose.ui.geometry.Offset(at[0] + icon.width / 2f, at[1] + icon.height / 2f)
            }
            view.remove()
        }
        enableEdgeToEdge()
        val container = (application as MusicApp).container
        setContent {
            val theme by container.settings.theme.collectAsStateWithLifecycle()
            val accent by container.settings.accent.collectAsStateWithLifecycle()
            val accentColor by container.settings.accentColor.collectAsStateWithLifecycle()
            val context = androidx.compose.ui.platform.LocalContext.current
            val colors = androidx.compose.runtime.remember(accent, accentColor) {
                id.volvasight.muvyn.ui.theme.accentFor(id.volvasight.muvyn.ui.theme.AccentChoice.of(accent), accentColor, context)
            }
            val black by container.settings.pureBlack.collectAsStateWithLifecycle()
            MusicTheme(theme, colors, black) { AppShell(container, shared.value, splash) { shared.value = null } }
        }
    }

    private companion object {
        /** Once per process: coming back to a living app is not a cold start. */
        var splashPlayed = false
    }
}

/** [queueIndex]: where the song sits in the queue, for a suggestion's "Not this song". */
private data class MenuTarget(val song: Song, val playlistId: Long? = null, val fromPlayer: Boolean = false, val queueIndex: Int? = null, val forYou: Boolean = false)

@Composable
fun AppShell(c: AppContainer, sharedText: String? = null, splash: id.volvasight.muvyn.ui.SplashStart? = null, onSharedRead: () -> Unit = {}) {
    val nav = rememberNavController()
    val backEntry by nav.currentBackStackEntryAsState()
    val route = backEntry?.destination?.route
    // an artist's photo and a playlist's cover run up under the status bar, so those pages get no top padding and no orange glow
    val artistPage = route == Routes.PLAYLIST || (route == Routes.PAGE && backEntry?.arguments?.getString("type") == SearchType.ARTISTS.name)

    val home: HomeViewModel = viewModel(factory = viewModelFactory { initializer { HomeViewModel(c.source, c.db.history(), c.db.songs(), c.player, c.recentSearches, c.db.plays().observeMostPlayed(5), c.localMusic.songs, c::warm, c.db.listens().observeAll(), c.forYou) } })
    val savedVm: SavedViewModel = viewModel(factory = viewModelFactory { initializer { SavedViewModel(c.db.songs(), c.downloads, c.player, c.localMusic, c.db.history(), c.restoreQueue) } })
    val appContext = androidx.compose.ui.platform.LocalContext.current.applicationContext
    val backupActions = id.volvasight.muvyn.ui.settings.rememberBackupActions(viewModel(factory = viewModelFactory { initializer {
        id.volvasight.muvyn.ui.settings.BackupViewModel(c.backups, { appContext.contentResolver.openOutputStream(it, "wt") }, { appContext.contentResolver.openInputStream(it) }) {
            // Settings reads its values once, so the restored ones need a fresh start
            appContext.startActivity(android.content.Intent.makeRestartActivityTask(android.content.ComponentName(appContext, MainActivity::class.java)))
            Runtime.getRuntime().exit(0)
        }
    } }))
    val artistNames = remember { id.volvasight.muvyn.ui.names.ArtistNames(c.settings, id.volvasight.muvyn.data.NameLogos(java.io.File(c.filesDir, "artist_logos")), c.artistLogos) }
    val playlistCovers = remember { id.volvasight.muvyn.data.PlaylistCovers(java.io.File(c.filesDir, "playlist_covers")) }
    val plVm: PlaylistsViewModel = viewModel(factory = viewModelFactory { initializer { PlaylistsViewModel(c.db.playlists(), c.db.songs(), c.player, id.volvasight.muvyn.data.PlaylistOrders(c.prefs), playlistCovers, id.volvasight.muvyn.data.NameLogos(java.io.File(c.filesDir, "playlist_logos"))) } })
    val listeningRow: id.volvasight.muvyn.ui.listening.ListeningRowViewModel = viewModel(factory = viewModelFactory { initializer { id.volvasight.muvyn.ui.listening.ListeningRowViewModel(c.db.listens()) } })
    val settingsVm: SettingsViewModel = viewModel(factory = viewModelFactory { initializer {
        SettingsViewModel(c.settings, c.recentSearches, c.db.history(), c.db.plays(), c.db.listens(), c.db.songs(), java.io.File(c.filesDir, "songs"), c.imageClient.cache, c.songCache, c.resolver::clear, appContext.getDatabasePath("music.db").parentFile, c::setFanartKey, c.addOns)
    } })
    val importVm: ImportViewModel = viewModel(factory = viewModelFactory { initializer { ImportViewModel({ SpotifyImport.fetch(c.client, it) }, c.source, c.db.playlists(), c.db.songs()) } })
    val artistsVm: id.volvasight.muvyn.ui.home.ArtistsHomeViewModel = viewModel(factory = viewModelFactory { initializer { id.volvasight.muvyn.ui.home.ArtistsHomeViewModel(c.settings, id.volvasight.muvyn.data.ArtistSongs(c.source)) } })
    val npVm: NowPlayingViewModel = viewModel(factory = viewModelFactory { initializer { NowPlayingViewModel(c.player, c.downloads, c.db.songs(), c.lyrics, c.db.notes(), picks = c.settings.lyricsPick) } })

    val player by c.player.state.collectAsStateWithLifecycle()
    // not read here, only inside the progress bars and lyrics, so its ticks don't redraw the whole app
    val positionState = c.player.position.collectAsStateWithLifecycle()
    val position = remember { { positionState.value } }
    val saved by savedVm.saved.collectAsStateWithLifecycle()
    val playlists by plVm.playlists.collectAsStateWithLifecycle()
    val save by npVm.save.collectAsStateWithLifecycle()
    val keepScreenOn by c.settings.keepScreenOn.collectAsStateWithLifecycle()
    val lyrics by npVm.lyrics.collectAsStateWithLifecycle()
    val note by npVm.note.collectAsStateWithLifecycle()
    // the song and its note as the editor opened, so a song change while typing doesn't move the note
    var editNote by remember { mutableStateOf<Pair<Song, String>?>(null) }
    val sleep by c.sleepTimer.state.collectAsStateWithLifecycle()
    var showSleep by remember { mutableStateOf(false) }
    var showSpeed by remember { mutableStateOf(false) }
    var showTrim by remember { mutableStateOf(false) }
    var showAudioPath by remember { mutableStateOf(false) }
    var showLyricsSource by remember { mutableStateOf(false) }
    val speed by c.settings.speed.collectAsStateWithLifecycle()
    val lyricsShifts by c.settings.lyricsShift.collectAsStateWithLifecycle()
    val lyricsPicks by c.settings.lyricsPick.collectAsStateWithLifecycle()
    val lyricsTranslate by c.settings.lyricsTranslate.collectAsStateWithLifecycle()
    val pitch by c.settings.pitch.collectAsStateWithLifecycle()
    val speedLabel = id.volvasight.muvyn.data.speedPitchLabel(speed, pitch)

    var menu by remember { mutableStateOf<MenuTarget?>(null) }
    var addTo by remember { mutableStateOf<Song?>(null) }
    var newFor by remember { mutableStateOf<Song?>(null) }
    var showPlayer by remember { mutableStateOf(false) }
    var showOutput by remember { mutableStateOf(false) }
    var npMode by remember { mutableStateOf(id.volvasight.muvyn.ui.nowplaying.NowPlayingMode.Cover) }
    // "Pick artists for Home" on an empty Home: each tap counts up, so the screen opens fresh
    var pickArtists by remember { mutableStateOf(0) }
    var pickingOpen by remember { mutableStateOf(false) }
    LaunchedEffect(pickArtists) { if (pickArtists > 0) pickingOpen = true }
    var shareSong by remember { mutableStateOf<Song?>(null) }
    var sharePlaylist by remember { mutableStateOf<ShareTarget?>(null) }
    var picture by remember { mutableStateOf<ShareTarget?>(null) }
    var incoming by remember { mutableStateOf<ShareText.Shared?>(null) }
    LaunchedEffect(showPlayer) { if (!showPlayer) npMode = id.volvasight.muvyn.ui.nowplaying.NowPlayingMode.Cover }
    val haze = remember { HazeState() }
    val snackbar = remember { SnackbarHostState() }
    // at most once a day: is a newer MUVYN out on GitHub?
    LaunchedEffect(Unit) { c.updates.checkDaily() }
    LaunchedEffect(Unit) {
        c.downloads.failures.collect { snackbar.showSnackbar("Couldn't save ${it.title}. Check your connection, then try again.") }
    }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    /** Sets a song's trim at once and offers Undo, which puts [old] back. */
    fun trimWithUndo(id: String, trim: Trim?, old: Trim?, message: String, skip: Boolean = false) {
        c.player.setTrim(id, trim, skip)
        snackbar.currentSnackbarData?.dismiss()
        scope.launch {
            if (snackbar.showSnackbar(message, "Undo", duration = androidx.compose.material3.SnackbarDuration.Short) == androidx.compose.material3.SnackbarResult.ActionPerformed) c.player.setTrim(id, old)
        }
    }
    LaunchedEffect(sharedText) {
        val text = sharedText ?: return@LaunchedEffect
        val code = PlaylistLink.codeIn(text)
        // a playlist link comes first: ShareText.read would find nothing in it
        val got = if (code != null) PlaylistLink.open(c.client, code) else ShareText.read(text)
        // its own scope: marking the text read restarts this effect, which would cut the message short
        if (got == null) scope.launch { snackbar.showSnackbar(if (code != null) "Couldn't open that playlist." else "Nothing to import in that message.") } else incoming = got
        onSharedRead()
    }
    LaunchedEffect(Unit) {
        c.events.failed.collect { snackbar.showSnackbar("Couldn't load $it. Check your connection, then try again.") }
    }
    LaunchedEffect(Unit) {
        c.events.gone.collect { snackbar.showSnackbar("$it isn't available on YouTube any more.") }
    }

    // the first time something plays, ask once for permission to show the lock-screen controls
    val askNotifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    LaunchedEffect(player.current != null) { if (player.current != null && Build.VERSION.SDK_INT >= 33) askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS) }
    LaunchedEffect(player.current == null) { if (player.current == null) showPlayer = false }

    // the bar fades over the page, so every list keeps this much clear at its end (164 dp playing, 104 dp not, on a 16 dp gesture area)
    val navInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val mini = id.volvasight.muvyn.ui.miniPlayerShown(route, player.current != null)
    val inset = FadeBarSpec.reserve(mini, navInset)
    // every list's scrolling reaches the bar through the scaffold; a new page starts with the whole player showing
    val fold = id.volvasight.muvyn.ui.rememberBarFold()
    LaunchedEffect(route) { fold.open() }

    val suggestionMenu: (Int) -> Unit = { i -> player.queue.getOrNull(i)?.let { menu = MenuTarget(it, queueIndex = i) } }
    val openMenu: (Song) -> Unit = { menu = MenuTarget(it) }
    val context = LocalContext.current
    val canPickOutput = remember { hasOutputPicker(context) }
    // an album or playlist page in select mode: its own buttons take the mini player's and tabs' place
    var selecting by remember { mutableStateOf(false) }
    // a bulk save waiting on the Lossless question: the songs, whether they're exported too, and what to do once it starts
    var bulkAsk by remember { mutableStateOf<Triple<List<Song>, Boolean, () -> Unit>?>(null) }
    LaunchedEffect(Unit) {
        c.bulkSave.batchDone.collect { d ->
            val r = snackbar.showSnackbar(d.text, if (d.retry.isEmpty()) null else "Try again", duration = androidx.compose.material3.SnackbarDuration.Long)
            if (r == androidx.compose.material3.SnackbarResult.ActionPerformed)
                d.retry.filter { s -> c.downloads.failed.value.any { it.id == s.id } }.forEach { c.downloads.retry(it) }
        }
    }
    fun startBulk(songs: List<Song>, export: Boolean, normalQuality: Boolean, onStarted: () -> Unit) {
        onStarted()
        val ids = home.savedIds.value
        val saving = id.volvasight.muvyn.data.plan(songs, ids).toSave.isNotEmpty()
        val text = c.bulkSave.start(songs, ids, export, normalQuality)
        snackbar.currentSnackbarData?.dismiss()
        scope.launch {
            if (snackbar.showSnackbar(text, if (saving) "View" else null, duration = androidx.compose.material3.SnackbarDuration.Short) == androidx.compose.material3.SnackbarResult.ActionPerformed) nav.navigate(Routes.SAVING) { launchSingleTop = true }
        }
    }
    val pageActions = remember {
        PageActions(
            open = { nav.navigate(Routes.page(it)) },
            save = { link, songs ->
                scope.launch {
                    val list = songs ?: runCatching { c.source.page(link).songs }.getOrDefault(emptyList())
                    if (list.isEmpty()) { snackbar.showSnackbar("Couldn't load ${link.name}. Check your connection, then try again."); return@launch }
                    plVm.createWith(link.name, list) { id, name ->
                        scope.launch {
                            if (snackbar.showSnackbar("Saved as playlist \"$name\"", "Open", duration = androidx.compose.material3.SnackbarDuration.Short) == androidx.compose.material3.SnackbarResult.ActionPerformed) nav.navigate(Routes.playlist(id))
                        }
                    }
                }
            },
            share = { id.volvasight.muvyn.ui.share.sendText(context, "${it.name}\n${it.url}") },
            saveMany = { songs, export, onStarted ->
                // single-song saves never ask; a bulk one asks first while Lossless is on
                val toSave = id.volvasight.muvyn.data.plan(songs, home.savedIds.value).toSave.size
                if (id.volvasight.muvyn.data.shouldWarn(c.settings.losslessOn(), toSave)) bulkAsk = Triple(songs, export, onStarted) else startBulk(songs, export, normalQuality = false, onStarted)
            },
            saving = { c.downloads.state(it) },
            onSelecting = { selecting = it },
        )
    }
    val goTo: (String) -> Unit = { r -> nav.goToTab(r) }

    // the first launch covers everything, mini player included; an update never shows it (see isFreshInstall)
    val firstSeen by c.settings.firstLaunchSeen.collectAsStateWithLifecycle()
    // kept through a rotation: the answer must not change once the screens' own import has made a playlist
    var fresh by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<Boolean?>(if (firstSeen) false else null) }
    LaunchedEffect(Unit) {
        if (!firstSeen && fresh == null) {
            // a failed check counts as "not fresh": nobody is shown first launch by mistake
            val isFresh = try { id.volvasight.muvyn.data.isFreshInstall(id.volvasight.muvyn.data.neverUpdated(context), c.db.history(), c.db.songs(), c.db.playlists()) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { false }
            fresh = isFresh
            if (!isFresh) c.settings.markFirstLaunchSeen()
        }
    }
    val plCovers by plVm.covers.collectAsStateWithLifecycle()
    val covered = (!firstSeen && fresh != false) || (pickArtists > 0 && pickingOpen)

    // the splash's bars fly only to Home or Welcome when nothing covers them; anything else gets its plain fade
    val splashPage by androidx.compose.runtime.rememberUpdatedState(when {
        !firstSeen -> if (fresh == true) id.volvasight.muvyn.ui.SplashPage.WELCOME else null
        route == Routes.LISTEN && incoming == null && picture == null && !showPlayer && !covered -> id.volvasight.muvyn.ui.SplashPage.HOME
        else -> null
    })

    // "your Muvyn Wrapped is ready": once a year from 1 December, half a second after Home, never over another first-open screen
    val today = remember { java.time.LocalDate.now() }
    val recapShown by c.settings.recapShownYear.collectAsStateWithLifecycle()
    val recapName by c.settings.name.collectAsStateWithLifecycle()
    var recapCard by remember { mutableStateOf(false) }
    val blocked = androidx.compose.runtime.rememberUpdatedState(covered || incoming != null || route != Routes.LISTEN)
    LaunchedEffect(Unit) {
        // the date and "shown already" first, so the log is read only when it matters
        if (!id.volvasight.muvyn.data.muvynwrapped.recapCardDue(today, c.settings.recapShownYear.value, hasStory = true)) return@LaunchedEffect
        while (id.volvasight.muvyn.ui.SplashTargets.active) kotlinx.coroutines.delay(100)
        kotlinx.coroutines.delay(500)
        if (blocked.value) return@LaunchedEffect
        val story = id.volvasight.muvyn.ui.muvynwrapped.storyReady(c.db.listens().observeAll(), c.db.songYears().observeAll(), today.year, today)
        if (!id.volvasight.muvyn.data.muvynwrapped.recapCardDue(today, c.settings.recapShownYear.value, story) || blocked.value) return@LaunchedEffect
        recapCard = true
        c.settings.setRecapShownYear(today.year)
    }
    val recapYear = if (recapCard) null else id.volvasight.muvyn.data.muvynwrapped.recapButtonYear(today, recapShown)
    CompositionLocalProvider(LocalImageClient provides c.imageClient) {
        id.volvasight.muvyn.ui.SplashHost(splash, { splashPage }) {
            // under the first-launch screens the app is not drawn, so touches and screen readers can't reach it
            if (!covered) Scaffold(
                containerColor = MaterialTheme.colorScheme.background,
                snackbarHost = { SnackbarHost(snackbar, Modifier.padding(bottom = FadeBarSpec.solid(mini, navInset))) },
                contentWindowInsets = ScaffoldDefaults.contentWindowInsets.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top),
            ) { pad ->
                if (route != Routes.MUVYN_WRAPPED && !artistPage) TopGlow()
                Box(Modifier.padding(if (artistPage || route == Routes.MUVYN_WRAPPED) { val dir = androidx.compose.ui.platform.LocalLayoutDirection.current; androidx.compose.foundation.layout.PaddingValues(start = pad.calculateStartPadding(dir), end = pad.calculateEndPadding(dir), bottom = pad.calculateBottomPadding()) } else pad).consumeWindowInsets(pad).fillMaxSize().nestedScroll(fold.connection)) {
                    val inLists by remember { c.db.playlists().observeSongIdsInPlaylists().map { it.toSet() } }.collectAsStateWithLifecycle(emptySet())
                    CompositionLocalProvider(
                        id.volvasight.muvyn.ui.components.LocalNowPlaying provides id.volvasight.muvyn.ui.components.NowPlayingMark(player.current?.id, player.isPlaying) { showPlayer = true },
                        id.volvasight.muvyn.ui.components.LocalInPlaylist provides inLists,
                        id.volvasight.muvyn.ui.components.LocalPlaylistCovers provides playlistCovers,
                    ) {
                    NavHost(nav, startDestination = Routes.LISTEN, modifier = Modifier.fillMaxSize().imePadding().then(if (photoOnTop(route)) Modifier else Modifier.fadeTop()).hazeSource(haze)) {
                        composable(Routes.LISTEN) {
                            LaunchedEffect(Unit) { artistsVm.refresh() }
                            val artistsHome by artistsVm.state.collectAsStateWithLifecycle()
                            val homePlaylists by plVm.playlists.collectAsStateWithLifecycle()
                            val homePlaylistsRead by plVm.playlistsRead.collectAsStateWithLifecycle()
                            val homeListensRead by listeningRow.anyRead.collectAsStateWithLifecycle()
                            HomeScreen(home, openMenu, inset, recapYear = recapYear, onRecap = { nav.navigate(Routes.MUVYN_WRAPPED) { launchSingleTop = true } }, onForYouMore = { menu = MenuTarget(it, forYou = true) }, player = player, onToggle = c.player::toggle, onPause = c.player::pause, onOpenPlayer = { showPlayer = true }, playlists = homePlaylists, libraryRead = homePlaylistsRead && homeListensRead, covers = plCovers, onOpenPlaylist = { nav.navigate(Routes.playlist(it)) }, onPlayPlaylist = plVm::playAll, onSearch = { home.onQueryChanged(""); goTo(Routes.SEARCH) }, onImport = {
                                // not restored: a playlist left open on that tab would hide the sheet, which lives on the tab's first page
                                importVm.open()
                                nav.navigate(Routes.PLAYLISTS) { popUpTo(Routes.LISTEN) { saveState = true }; launchSingleTop = true }
                            }, onMood = { nav.navigate(Routes.mood(it)) { launchSingleTop = true } }, artists = artistsHome, onOpenArtist = { nav.navigate(Routes.page(it.link)) }, onPickArtists = { pickArtists++ }, onOpenSettings = { nav.navigate(Routes.SETTINGS) }, listening = {
                                // both entrances in one card split by a wave; with nothing heard yet Your rotation isn't there and Radio is alone
                                val heard by listeningRow.any.collectAsStateWithLifecycle()
                                val stationOn = player.current?.takeIf { it.isRadio && player.isPlaying }?.title
                                id.volvasight.muvyn.ui.components.WaveCard(
                                    heard, stationOn != null,
                                    { id.volvasight.muvyn.ui.listening.ListeningRow(listeningRow, player.isPlaying && !showPlayer, { nav.navigate(Routes.LISTENING) { launchSingleTop = true } }, Modifier.fillMaxSize()) },
                                    { id.volvasight.muvyn.ui.radio.RadioRow({ nav.navigate(Routes.RADIO) { launchSingleTop = true } }, live = stationOn) },
                                    Modifier.padding(start = 20.dp, end = 20.dp, top = 14.dp),
                                )
                            }, top = {
                                val update by c.updates.state.collectAsStateWithLifecycle()
                                val later by c.updates.laterFor.collectAsStateWithLifecycle()
                                val u = update
                                // "Later" hides the card for that version only; a download in progress always shows
                                if (u != id.volvasight.muvyn.data.UpdateState.None && !(u is id.volvasight.muvyn.data.UpdateState.Available && u.release.version == later)) {
                                    id.volvasight.muvyn.ui.components.UpdateCard(
                                        u, c.updates::update, { (u as? id.volvasight.muvyn.data.UpdateState.Available)?.let { c.updates.later(it.release) } },
                                        Modifier.padding(start = 20.dp, end = 20.dp, top = 14.dp),
                                    )
                                }
                            })
                        }
                        composable(Routes.LISTENING) {
                            val vm: id.volvasight.muvyn.ui.listening.ListeningViewModel = viewModel(factory = viewModelFactory { initializer { id.volvasight.muvyn.ui.listening.ListeningViewModel(c.db.listens()) } })
                            val savedIds by home.savedIds.collectAsStateWithLifecycle()
                            id.volvasight.muvyn.ui.listening.ListeningScreen(vm, savedIds, player.isPlaying && !showPlayer, { nav.popBackStack() }, plVm::play, openMenu, { name -> home.onQueryChanged(name); goTo(Routes.SEARCH) }, { nav.navigate(Routes.MUVYN_WRAPPED) { launchSingleTop = true } }, inset)
                        }
                        composable(Routes.RADIO) {
                            val vm: id.volvasight.muvyn.ui.radio.RadioViewModel = viewModel(factory = viewModelFactory { initializer { id.volvasight.muvyn.ui.radio.RadioViewModel(c.radioBrowser, c.radioFavourites, c.player, c.source, c.forYou.shown) } })
                            id.volvasight.muvyn.ui.radio.RadioScreen(vm, player.current?.id, { nav.popBackStack() }, inset)
                        }
                        composable(Routes.MUVYN_WRAPPED) {
                            val vm: id.volvasight.muvyn.ui.muvynwrapped.MuvynWrappedViewModel = viewModel(factory = viewModelFactory { initializer { id.volvasight.muvyn.ui.muvynwrapped.MuvynWrappedViewModel(c.db.listens().observeAll(), c.db.songYears().observeAll(), name = c.settings.name) } })
                            LaunchedEffect(Unit) { id.volvasight.muvyn.data.muvynwrapped.enqueueYearLookup(context) }
                            id.volvasight.muvyn.ui.muvynwrapped.MuvynWrappedScreen(vm, { nav.popBackStack() }, navInset, { song -> if (player.current?.id == song.id) c.player.toggle() else plVm.play(listOf(song.toSong()), 0) })
                        }
                        composable(Routes.SETTINGS) { SettingsScreen(settingsVm, { nav.popBackStack() }, inset, { nav.navigate(it) }, updates = c.updates) }
                        composable(Routes.SETTINGS_SOUND) { id.volvasight.muvyn.ui.settings.SoundSettings(settingsVm, { nav.popBackStack() }, inset, { nav.navigate(Routes.EQUALIZER) }, { nav.navigate(Routes.SETTINGS_LOSSLESS) }) }
                        composable(Routes.SETTINGS_LOSSLESS) { id.volvasight.muvyn.ui.settings.LosslessSettings(settingsVm, { nav.popBackStack() }, inset) }
                        composable(Routes.SETTINGS_LOOK) { id.volvasight.muvyn.ui.settings.LookSettings(settingsVm, { nav.popBackStack() }, inset) }
                        composable(Routes.SETTINGS_PHONE) { id.volvasight.muvyn.ui.settings.PhoneSettings(settingsVm, { nav.popBackStack() }, inset) }
                        composable(Routes.SETTINGS_LYRICS) { id.volvasight.muvyn.ui.settings.LyricsSettings(settingsVm, { nav.popBackStack() }, inset) }
                        composable(Routes.SETTINGS_HISTORY) { id.volvasight.muvyn.ui.settings.HistorySettings(settingsVm, { nav.popBackStack() }, inset) }
                        composable(Routes.SETTINGS_ABOUT) { id.volvasight.muvyn.ui.settings.AboutSettings(c.updates, c.errorLog, { nav.popBackStack() }, inset) }
                        composable(Routes.SETTINGS_CHANGELOG) { id.volvasight.muvyn.ui.settings.ChangeLogSettings(c.updates, { nav.popBackStack() }, inset) }
                        composable(Routes.EQUALIZER) { id.volvasight.muvyn.ui.settings.EqualizerScreen(c.settings, c.spectrum, c.autoEq, player.isPlaying, { nav.popBackStack() }, inset) }
                        composable(Routes.STORAGE) { id.volvasight.muvyn.ui.settings.StorageScreen(settingsVm, { nav.popBackStack() }, inset, backup = backupActions) }
                        composable(Routes.SEARCH) { SearchScreen(home, openMenu, inset, pageActions, onMood = { nav.navigate(Routes.mood(it)) { launchSingleTop = true } }) }
                        composable(Routes.MOOD, listOf(navArgument("name") { type = NavType.StringType; defaultValue = "" })) { e ->
                            // a name no tile has (saved state after a rename): nothing to show, back to Search
                            val mood = MOODS.firstOrNull { it.name == e.arguments!!.getString("name") }
                            if (mood == null) { LaunchedEffect(Unit) { nav.popBackStack() }; return@composable }
                            val vm: MoodViewModel = viewModel(factory = viewModelFactory { initializer { MoodViewModel(c.source, mood, home.moodLists, c::streamLow) } })
                            MoodScreen(vm, { nav.popBackStack() }, pageActions, inset)
                        }
                        composable(Routes.PAGE, listOf("type", "url", "name", "by", "art").map { navArgument(it) { type = NavType.StringType; defaultValue = "" } }) { e ->
                            val a = e.arguments!!
                            val link = PageLink(SearchType.valueOf(a.getString("type")!!), a.getString("url")!!, a.getString("name")!!, a.getString("by")!!, a.getString("art")!!.ifEmpty { null })
                            val vm: PageViewModel = viewModel(factory = viewModelFactory { initializer { PageViewModel(c.source, link, c::warm, { ids -> c.db.plays().counts(ids).associate { it.songId to it.n } }) } })
                            val savedIds by home.savedIds.collectAsStateWithLifecycle()
                            val artists by c.settings.artists.collectAsStateWithLifecycle()
                            PageScreen(
                                vm, savedIds, { nav.popBackStack() }, plVm::play, plVm::shuffle, openMenu, pageActions, inset,
                                starred = artists.any { it.key == link.name.trim().lowercase() },
                                onStar = { c.settings.setArtists(id.volvasight.muvyn.ui.home.toggleArtist(c.settings.artists.value, link)) },
                                artistNames = artistNames,
                            )
                        }
                        composable(Routes.SAVED) {
                            SavedScreen(savedVm, { goTo(Routes.SEARCH) }, openMenu, inset, onSaving = { nav.navigate(Routes.SAVING) { launchSingleTop = true } })
                        }
                        composable(Routes.SAVING) { id.volvasight.muvyn.ui.saved.SavingScreen(c.downloads, { nav.popBackStack() }, inset) }
                        composable(Routes.PLAYLISTS) {
                            PlaylistsScreen(plVm, importVm, { nav.navigate(Routes.playlist(it)) }, { q -> home.onQueryChanged(q); goTo(Routes.SEARCH) }, inset, onShared = { incoming = it }, openLink = { PlaylistLink.open(c.client, it) })
                        }
                        composable(Routes.PLAYLIST, listOf(navArgument("id") { type = NavType.LongType })) { e ->
                            CompositionLocalProvider(id.volvasight.muvyn.ui.components.LocalInPlaylist provides emptySet()) { PlaylistDetailScreen(plVm, e.arguments!!.getLong("id"), { nav.popBackStack() }, { s, pid -> menu = MenuTarget(s, pid) }, inset, onShare = { name, songs -> sharePlaylist = ShareTarget.of(name, songs) }, actions = pageActions) }
                        }
                    }
                    }
                    val bar = @Composable {
                        FadeBar(barTabs, route, goTo, mini, Modifier.align(Alignment.BottomCenter), folded = fold.folded) { f, w ->
                            MiniPlayer(player, position, haze, c.player::toggle, c.player::next, { showPlayer = true }, fold = f, width = w)
                        }
                    }
                    // the story fills the screen on its own, with a close button of its own
                    if (route != Routes.MUVYN_WRAPPED && !selecting) bar()
                    if (recapCard) id.volvasight.muvyn.ui.muvynwrapped.RecapCard(recapName, today.year, haze, {
                        nav.navigate(Routes.MUVYN_WRAPPED) { launchSingleTop = true }
                        recapCard = false
                    }) { recapCard = false }
                }
            }

            SlideOverlay(showPlayer) {
                // one handler for the whole player, added each time it opens so it is the newest and outranks the
                // NavHost's own back handling on every tab: lyrics or the queue go back to the cover first, then Now playing closes
                BackHandler(enabled = showPlayer) {
                    if (npMode != id.volvasight.muvyn.ui.nowplaying.NowPlayingMode.Cover) npMode = id.volvasight.muvyn.ui.nowplaying.NowPlayingMode.Cover else showPlayer = false
                }
                KeepScreenOn(keepScreenOn && player.wantsPlay)
                val radioStars by c.radioFavourites.stations.collectAsStateWithLifecycle()
                NowPlayingContent(
                    player, save,
                    onClose = { showPlayer = false }, onToggle = c.player::toggle, onNext = c.player::next, onPrev = c.player::previous,
                    onSeek = c.player::seekTo, onShuffle = c.player::cycleShuffle, onRepeat = c.player::cycleRepeat,
                    starred = player.current?.let { s -> radioStars.any { "radio:" + it.uuid == s.id } } == true,
                    onStar = { player.current?.takeIf { it.isRadio }?.let { s -> (radioStars.firstOrNull { "radio:" + it.uuid == s.id } ?: s.toStation()).let(c.radioFavourites::toggle) } },
                    onSave = npVm::onSave, onMore = { player.current?.let { menu = MenuTarget(it, fromPlayer = true, queueIndex = player.currentIndex) } },
                    saved = saved.map { it.id }.toSet(), onPick = c.player::skipTo,
                    lyrics = lyrics, onRetryLyrics = npVm::retryLyrics, mode = npMode, onMode = { npMode = it },
                    position = position,
                    sleep = sleep, sleepLeft = c.sleepTimer::remainingMs, onSleep = { showSleep = true },
                    speedLabel = speedLabel, onSpeed = { showSpeed = true }, speed = speed,
                    onSuggestionMore = suggestionMenu, onTrim = { showTrim = true }, onQuality = { showAudioPath = true },
                    lyricsShift = player.current?.let { lyricsShifts[it.id] } ?: 0,
                    onLyricsShift = { ms -> player.current?.let { c.settings.setLyricsShift(it.id, ms) } },
                    onLyricsSource = { showLyricsSource = true; npVm.checkSources() }, lyricsTranslate = lyricsTranslate,
                    note = note, onNote = { player.current?.let { editNote = it to note.orEmpty() } },
                    onOutput = { showOutput = true }, onMove = c.player::move,
                    onRemove = { i ->
                        val s = player.queue[i]
                        // with shuffle on, Undo also needs what was still to come, to put the song back in its place
                        val upcoming = player.order?.drop(1)
                        c.player.remove(i, s.id)
                        snackbar.currentSnackbarData?.dismiss()
                        scope.launch {
                            if (snackbar.showSnackbar("Removed from queue", "Undo", duration = androidx.compose.material3.SnackbarDuration.Short) == androidx.compose.material3.SnackbarResult.ActionPerformed) c.player.insert(i, s, upcoming)
                        }
                    },
                )
                // the app's own snackbar sits under Now playing; this one shows the same message on top of it
                Box(Modifier.fillMaxSize()) { SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding()) }
            }
            // after Now playing, so a picture made from its menu opens on top of it
            incoming?.let { got ->
                ImportSharedPage(
                    got, onPlay = { songs, i, name -> c.player.playList(songs, i, name); incoming = null },
                    onAdd = { name -> plVm.createWith(name, got.songs) { id, _ -> incoming = null; showPlayer = false; nav.navigate(Routes.playlist(id)) } },
                ) { incoming = null }
            }
            // lyric times count from the whole song's start, the player from the trim's
            picture?.let { t -> MakePicturePage(t, c.lyrics, player.current?.id == t.songs.firstOrNull()?.id && !t.playlist, { position() + (player.trim?.startMs ?: 0) + (lyricsShifts[player.current?.id] ?: 0) }) { picture = null } }
            // above the mini player, tabs and Now playing; not over the first-open screens
            if (!covered) id.volvasight.muvyn.ui.LosslessCheckHost(c.losslessCheck, c.playbackSession, { c.settings.monochrome.value }, FadeBarSpec.solid(mini, navInset))
            if (!firstSeen && fresh == null) Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background))
            if (!firstSeen && fresh == true) {
                val vm: id.volvasight.muvyn.ui.firstlaunch.FirstLaunchViewModel = viewModel(key = "first-launch", factory = viewModelFactory { initializer { id.volvasight.muvyn.ui.firstlaunch.FirstLaunchViewModel(c.source, c.settings, saved = createSavedStateHandle()) } })
                id.volvasight.muvyn.ui.firstlaunch.FirstLaunchScreen(vm, importVm, plCovers, onRestore = backupActions.restore)
            } else if (pickArtists > 0 && pickingOpen) {
                val vm: id.volvasight.muvyn.ui.firstlaunch.FirstLaunchViewModel = viewModel(key = "pick-artists-$pickArtists", factory = viewModelFactory { initializer { id.volvasight.muvyn.ui.firstlaunch.FirstLaunchViewModel(c.source, c.settings, reopen = true, saved = createSavedStateHandle()) } })
                id.volvasight.muvyn.ui.firstlaunch.FirstLaunchScreen(vm, importVm, plCovers, onClose = { pickingOpen = false })
            }
        }

        menu?.let { target ->
            val isSaved = saved.any { it.id == target.song.id }
            val actions = buildList {
                add(MenuAction("Add to playlist", Icons.Plus) { addTo = target.song })
                if (!target.song.isLocal) add(if (isSaved) MenuAction("Remove from saved", Icons.Trash) { savedVm.remove(target.song.id) } else MenuAction("Save on this phone", Icons.Download) { savedVm.save(target.song) })
                // copies a saved song out to the Music folder; a song already there is left alone, not copied twice
                suspend fun copyOut(song: id.volvasight.muvyn.data.source.Song) {
                    snackbar.showSnackbar(id.volvasight.muvyn.data.exportSong(appContext, c.db.songs(), song) ?: "Couldn't copy ${song.title}")
                }
                if (isSaved && !target.song.isLocal && id.volvasight.muvyn.data.canExport) add(MenuAction("Export to Music folder", Icons.Download) { scope.launch { copyOut(target.song) } })
                // both steps at once: saved first, and when the file has arrived it is copied
                if (!isSaved && !target.song.isLocal && id.volvasight.muvyn.data.canExport) add(MenuAction("Save and export to Music folder", Icons.Download) {
                    scope.launch { c.downloads.save(target.song); copyOut(target.song) }
                })
                add(MenuAction("Share", Icons.Share) { shareSong = target.song })
                target.playlistId?.let { pid -> add(MenuAction("Remove from this playlist", Icons.Trash) { plVm.removeSong(pid, target.song.id) }) }
                if (target.fromPlayer) {
                    val left = when (sleep) {
                        is SleepState.Minutes -> " · ${clockText(c.sleepTimer.remainingMs() ?: 0)} left"
                        SleepState.EndOfSong -> " · after this song"
                        SleepState.Off -> ""
                    }
                    add(MenuAction("Keep screen on", Icons.ScreenOn, lineAbove = true, switch = keepScreenOn) { c.settings.setKeepScreenOn(!keepScreenOn) })
                    add(MenuAction("Sleep timer$left", Icons.Clock) { showSleep = true })
                    add(MenuAction("Speed and pitch" + (speedLabel?.let { " · $it" } ?: ""), Icons.Speed) { showSpeed = true })
                    add(MenuAction(if (note == null) "Add a note" else "Edit note", Icons.Edit) { editNote = target.song to note.orEmpty() })
                    // Trim: only here, as setting a point needs the song playing. Once trimmed, the sheet moves the points.
                    val s = target.song
                    val old = player.trim
                    val at = position() + (old?.startMs ?: 0)
                    if (old == null) {
                        if (canStartAt(at, player.wholeMs)) add(MenuAction("Start this song here · ${clipText(at)}", Icons.StartHere, lineAbove = true) {
                            trimWithUndo(s.id, Trim(at), null, "Starts at ${clipText(at)} from now on")
                        })
                        if (canEndAt(at)) add(MenuAction("End this song here", Icons.EndHere, lineAbove = !canStartAt(at, player.wholeMs)) {
                            trimWithUndo(s.id, Trim(endMs = at), null, "Ends at ${clipText(at)} from now on", skip = true)
                        })
                    } else {
                        add(MenuAction("Adjust trim", Icons.Cut, lineAbove = true) { showTrim = true })
                        add(MenuAction("Play the whole song", Icons.Whole) { trimWithUndo(s.id, null, old, "Plays the whole song again") })
                    }
                }
                val at = target.queueIndex
                if (target.song.suggested && at != null) add(MenuAction("Not this song", Icons.None, lineAbove = true) {
                    // out of the queue (the playing one skips to the next) and never suggested again
                    val s = target.song
                    val upcoming = player.order?.drop(1)
                    c.setNotSuggested(s.id, true)
                    c.player.remove(at, s.id)
                    scope.launch {
                        if (snackbar.showSnackbar("Won't suggest this song again", "Undo", duration = androidx.compose.material3.SnackbarDuration.Short) == androidx.compose.material3.SnackbarResult.ActionPerformed) {
                            c.setNotSuggested(s.id, false)
                            c.player.insert(at, s, upcoming)
                        }
                    }
                })
                if (target.forYou) add(MenuAction("Not this song", Icons.None, lineAbove = true) {
                    // out of For you now, and out of every later list and suggestion
                    val s = target.song
                    c.setNotSuggested(s.id, true)
                    scope.launch {
                        if (snackbar.showSnackbar("Won't suggest this song again", "Undo", duration = androidx.compose.material3.SnackbarDuration.Short) == androidx.compose.material3.SnackbarResult.ActionPerformed)
                            c.setNotSuggested(s.id, false)
                    }
                })
            }
            SongMenuSheet(target.song, actions, player.trim?.takeIf { target.fromPlayer }?.note(player.wholeMs)?.let { if (c.trims[target.song.id] == null) "smart trim · $it" else it }) { menu = null }
        }
        addTo?.let { song ->
            val holding by remember(song.id) { plVm.playlistsWith(song.id) }.collectAsStateWithLifecycle(emptySet())
            AddToPlaylistSheet(song.title, playlists, holding, { p, has ->
                snackbar.currentSnackbarData?.dismiss()
                if (!has) {
                    plVm.addSong(p.id, song)
                    scope.launch { snackbar.showSnackbar("Added to \"${p.name}\"", duration = androidx.compose.material3.SnackbarDuration.Short) }
                } else scope.launch {
                    val row = plVm.takeOut(p.id, song.id) ?: return@launch
                    if (snackbar.showSnackbar("Removed from \"${p.name}\"", "Undo", duration = androidx.compose.material3.SnackbarDuration.Short) == androidx.compose.material3.SnackbarResult.ActionPerformed) plVm.putBack(row)
                }
            }, { newFor = song }) { addTo = null }
        }
        bulkAsk?.let { (songs, export, onStarted) ->
            val toSave = id.volvasight.muvyn.data.plan(songs, home.savedIds.value).toSave
            id.volvasight.muvyn.ui.LosslessWarning(
                toSave.size, id.volvasight.muvyn.data.estimateMb(toSave, lossless = true), id.volvasight.muvyn.data.estimateMb(toSave, lossless = false),
                onLossless = { bulkAsk = null; startBulk(songs, export, normalQuality = false, onStarted) },
                onNormal = { bulkAsk = null; startBulk(songs, export, normalQuality = true, onStarted) },
                onCancel = { bulkAsk = null },
            )
        }
        newFor?.let { song -> NameDialog("New playlist", "Create", "", { newFor = null }) { plVm.create(it, thenAdd = song); newFor = null } }
        if (showSleep) SleepTimerSheet(
            sleep, c.sleepTimer::remainingMs, onMinutes = c.sleepTimer::start, onEndOfSong = c.sleepTimer::startEndOfSong,
            onOff = c.sleepTimer::off, onDismiss = { showSleep = false },
        )
        if (showLyricsSource) player.current?.let { s ->
            val rows by npVm.sources.collectAsStateWithLifecycle()
            val now = (lyrics as? id.volvasight.muvyn.ui.nowplaying.LyricsUi.Ready)?.lyrics?.let { (it as? id.volvasight.muvyn.data.Lyrics.Timed)?.from ?: id.volvasight.muvyn.data.Lyrics.LRCLIB }
            id.volvasight.muvyn.ui.nowplaying.LyricsSourceSheet(rows, lyricsPicks[s.id], now, { c.settings.setLyricsPick(s.id, it) }) { showLyricsSource = false }
        }
        if (showAudioPath) player.current?.let { s ->
            id.volvasight.muvyn.ui.nowplaying.AudioPipelineHost(c, s.id, player.wholeMs, player.trim) { showAudioPath = false }
        }
        if (showTrim) player.current?.let { s ->
            val old = player.trim
            id.volvasight.muvyn.ui.TrimSheet(
                s, old, player.wholeMs, { position() + (player.trim?.startMs ?: 0) }, c.player::listen,
                onSave = { t ->
                    if (t != old) trimWithUndo(s.id, t, old, when {
                        t == null -> "Plays the whole song again"
                        t.startMs != (old?.startMs ?: 0) -> "Starts at ${clipText(t.startMs)} from now on"
                        else -> t.endMs?.let { "Ends at ${clipText(it)} from now on" } ?: "Plays to the end again"
                    })
                },
            ) { showTrim = false }
        }
        editNote?.let { (s, old) -> id.volvasight.muvyn.ui.nowplaying.NoteDialog(old, { npVm.setNote(s.id, it) }) { editNote = null } }
        if (showSpeed) id.volvasight.muvyn.ui.SpeedPitchSheet(speed, pitch, c.settings::setSpeed, c.settings::setPitch) { showSpeed = false }
        shareSong?.let { s -> ShareSongSheet(s, { picture = ShareTarget.of(s) }) { shareSong = null } }
        sharePlaylist?.let { t -> SharePlaylistSheet(t, { picture = t }, { sharePlaylist = null }, { PlaylistLink.make(c.client, t.title, t.songs) }) }
        if (showOutput) {
            val readings by c.audioTap.readings.collectAsStateWithLifecycle()
            id.volvasight.muvyn.ui.nowplaying.OutputSheet(
                id.volvasight.muvyn.ui.nowplaying.rememberOutput(), canPickOutput, id.volvasight.muvyn.ui.nowplaying.formatSummary(readings),
                onOtherDevice = {
                    showOutput = false
                    if (!showOutputPicker(context)) scope.launch { snackbar.showSnackbar("Can't open the output choice here") }
                },
                onPipeline = { showOutput = false; showAudioPath = true },
            ) { showOutput = false }
        }
    }
}

/** Pages that start with a photo under the status bar: fading their top would show the window colour (white in light mode) as a pale strip over it. */
private fun photoOnTop(route: String?) = route == Routes.PAGE || route == Routes.PLAYLIST

/** A soft wash of the accent in the top right corner, behind the status bar and the screen title. */
/** Fades the page out over its top 16 dp, so content scrolled up softens away under the status bar instead of being cut flat. */
private fun Modifier.fadeTop() = graphicsLayer { compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen }
    .drawWithContent {
        drawContent()
        drawRect(
            androidx.compose.ui.graphics.Brush.verticalGradient(
                listOf(androidx.compose.ui.graphics.Color.Transparent, androidx.compose.ui.graphics.Color.Black), endY = 16.dp.toPx(),
            ),
            blendMode = androidx.compose.ui.graphics.BlendMode.DstIn,
        )
    }

@Composable
private fun TopGlow() {
    // light mode uses the brighter orange and more of it, so the glow reads about as strongly as on the dark background
    val glow = id.volvasight.muvyn.ui.theme.LocalAccent.current.dark.copy(alpha = if (id.volvasight.muvyn.ui.theme.isDark()) .30f else .40f)
    androidx.compose.foundation.layout.Box(
        Modifier.fillMaxSize().drawBehind {
            drawRect(
                androidx.compose.ui.graphics.Brush.radialGradient(
                    listOf(glow, androidx.compose.ui.graphics.Color.Transparent),
                    center = androidx.compose.ui.geometry.Offset(size.width * .85f, 0f), radius = size.width * .9f,
                ),
            )
        },
    )
}
