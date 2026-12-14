package com.volvasight.muvyn.desktop

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.utf16CodePoint
import com.volvasight.muvyn.data.source.isLocal
import com.volvasight.muvyn.data.source.isRadio
import kotlinx.coroutines.launch
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.volvasight.muvyn.data.isFreshInstall
import com.volvasight.muvyn.data.source.artAt
import dev.chrisbanes.haze.hazeSource

/** Where the window is: a page, or a playlist opened from Playlists. [page] is the tab it belongs to. */
sealed interface Route {
    val page: Page
    data object Home : Route { override val page = Page.Home }
    data object Search : Route { override val page = Page.Search }
    /** Songs, playlists or the music folder: the three lists under Library. */
    data class Library(val view: LibraryView = LibraryView.Songs) : Route { override val page = Page.Library }
    data class Playlist(val id: Long) : Route { override val page = Page.Library }
    data object NowPlaying : Route { override val page = Page.NowPlaying }
    data object Settings : Route { override val page = Page.Settings }
    data object Equalizer : Route { override val page = Page.Settings }
    data object MusicBot : Route { override val page = Page.Settings }
    data object Rotation : Route { override val page = Page.Home }
    /** Live stations and nonstop mixes, opened from Home. */
    data object Radio : Route { override val page = Page.Home }
    data object MuvynWrapped : Route { override val page = Page.Home }
    /** The songs saving now, opened from the top right button or the start message. */
    data object Saving : Route { override val page = Page.Library }
    /** Pick the artists Home is made from. */
    data object Artists : Route { override val page = Page.Home }
    /** An album, artist or playlist found in Search, a mood or Home; it lights the tab it was opened from. */
    data class Found(val link: com.volvasight.muvyn.data.source.PageLink) : Route { override val page = Page.Search }
    /** A mood tile's playlists, opened from the empty Search. */
    data class MoodList(val mood: Mood) : Route { override val page = Page.Search }
    /** Make a picture of a song or playlist. */
    data class Picture(val target: ShareTarget) : Route { override val page = Page.Home }
}

enum class LibraryView(val label: String) { Songs("SONGS"), Playlists("PLAYLISTS"), Folder("MUSIC FOLDER") }

enum class Page(val label: String, val icon: ImageVector) {
    Home("Home", Icons.Home), Search("Search", Icons.Search), Library("Library", Icons.Library), NowPlaying("Now playing", Icons.Wave), Settings("Settings", Icons.Settings);
}

/**
 * Sets the colours from the settings (theme, accent), which a restored backup can change. The window calls this before
 * [MuvynTheme], so the first frame already has the right colours; written later from inside, text without a colour of its
 * own kept the first frame's light-on-light ink in the light theme.
 */
@Composable
fun ApplyTheme(services: Services) {
    val theme by services.library.settings.theme.collectAsState()
    val accent by services.library.settings.accent.collectAsState()
    val system = androidx.compose.foundation.isSystemInDarkTheme()
    Palette.dark = when (theme) { com.volvasight.muvyn.data.ThemeMode.DARK -> true; com.volvasight.muvyn.data.ThemeMode.LIGHT -> false; else -> system }
    val accentColor by services.library.settings.accentColor.collectAsState()
    Palette.accentChoice = AccentChoice.of(accent)
    Palette.custom = if (Palette.accentChoice == AccentChoice.CUSTOM) readableAccent(androidx.compose.ui.graphics.Color(accentColor)) else null
}

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
fun App(services: Services, startOn: Route = Route.Home, initialQuery: String = "", restart: () -> Unit = {}, startNowPlaying: Boolean = false,
    /** The day the Muvyn Wrapped card and year button go by; null leaves them out, as tests do. */
    today: java.time.LocalDate? = null) {
    val flow = remember(services) { BackupFlow(services.library, services.scope, restart) }
    ApplyTheme(services)
    // each visit keeps its own place in the page, until Back or a tab leaves it for good
    val kept = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
    val reduce by services.library.reduceMotion.collectAsState()
    val density = androidx.compose.ui.platform.LocalDensity.current
    val nav = remember { NavStack(if (startNowPlaying) Route.NowPlaying else startOn) { kept.removeState(it) } }
    val route = nav.current
    services.openSaving = { nav.go(Route.Saving) }
    val nowPlaying = route == Route.NowPlaying
    var query by remember { mutableStateOf(initialQuery) }
    var queueOpen by remember { mutableStateOf(false) }
    // on Now playing the queue stands on the right in place of the side panel, until it is closed
    var npQueue by remember { mutableStateOf(true) }
    // on Now playing the Sound path panel takes the queue's place while open
    var soundPath by remember { mutableStateOf(false) }
    // the words last searched for stay as the page's title even after the bar is emptied
    var searchTerm by remember { mutableStateOf(initialQuery) }
    var searchRun by remember { mutableStateOf(if (initialQuery.isBlank()) 0 else 1) }
    // the welcome shows once, on an empty library that never saw it
    val lib = services.library
    var welcomed by remember { mutableStateOf(false) }
    val fresh by produceState<Boolean?>(null, services) { value = !lib.settings.firstLaunchSeen.value && isFreshInstall(true, lib.db.history(), lib.db.songs(), lib.db.playlists()) }
    val live by services.player.state.collectAsState()
    // nothing queued yet, but a song was played before: show it, paused, so the panel and the bar are not empty
    val recent by lib.db.history().observeRecent().collectAsState(emptyList())
    val last = if (live.current == null) recent.firstOrNull()?.toSong() else null
    val state = if (last != null) live.copy(current = last, wantsPlay = false, durationMs = last.durationSec * 1000L) else live

    // the window takes the colour of the cover that plays
    val cover = state.current?.let { it.thumbnailUrl ?: it.localThumbPath }
    val tint by produceState<Color?>(null, cover) { value = cover?.let { c -> Covers.load(artAt(c, false))?.tint() } }
    Palette.glow = tint
    val glow by animateColorAsState(tint ?: Palette.accent, tween(600))
    val base by animateColorAsState(lerp(Palette.bg, tint ?: Palette.accent, if (Palette.dark) 0.12f else 0.10f), tween(600))

    val update by services.library.updates.available.collectAsState()
    val updating by services.library.updates.progress.collectAsState()
    // the pill by the search bar updates inside the app, like the Update in Settings: download, then install or restart
    val updateLabel = when (updating?.step) { UpdateStep.Working -> updating!!.text; UpdateStep.Done -> if (Platform.isWindows) "Install" else "Restart"; else -> "Update" }
    val onUpdate: () -> Unit = {
        val u = services.library.updates
        when (updating?.step) { UpdateStep.Working -> {}; UpdateStep.Done -> { u.finish(); services.quit() }; else -> update?.let { u.install(it) } }
    }
    val haze = remember { dev.chrisbanes.haze.HazeState() }
    val homeList = androidx.compose.foundation.lazy.rememberLazyListState()
    val bannerHaze = remember { dev.chrisbanes.haze.HazeState() }
    val jump = remember { FocusRequester() }
    val root = remember { FocusRequester() }
    LaunchedEffect(Unit) { root.requestFocus() }
    LaunchedEffect(Unit) { services.showBatchEnds() }
    fun search(words: String = query) {
        if (words.isBlank()) return
        lib.recentSearches.add(words)
        searchTerm = words.trim(); nav.tab(Route.Search); searchRun++
    }
    // the side panel: shown or hidden by choice (kept), and on a narrow window laid over the page while asked for
    var panelPref by remember { mutableStateOf(lib.prefs.getBoolean(SIDE_PANEL_KEY, true)) }
    var panelOver by remember { mutableStateOf(false) }
    val panelAllowed = route !in NO_PANEL
    // View full lyrics in the side panel: Now playing opens on them
    var lyricsFirst by remember { mutableStateOf(false) }
    LaunchedEffect(nav.key) { panelOver = false }
    // on a narrow window the jump field is a round button until it is clicked or Ctrl+K pressed
    var jumpOpen by remember { mutableStateOf(false) }
    // the shortcut list, and where focus goes back to when it closes
    var keysOpen by remember { mutableStateOf(false) }
    var keysReturn by remember { mutableStateOf<FocusRequester?>(null) }
    val keysClose = remember { FocusRequester() }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    // the close button takes focus without a ring, as a page's first focus does; the next key shows it
    fun openKeys() { if (fresh != false && !welcomed) return; keysReturn = InputMode.focused?.first; keysOpen = true; InputMode.keyboard = false }
    fun closeKeys() {
        keysOpen = false
        scope.launch { androidx.compose.runtime.withFrameNanos { }; if (keysReturn?.requestFocus(androidx.compose.ui.focus.FocusDirection.Enter) != true) root.requestFocus() }
    }
    // the tip about Space, once ever, after the first click on play or pause
    var spaceTip by remember { mutableStateOf(false) }
    val volume = remember { Volume(services.setVolume) }
    // Esc closes what lies over the page first: the tip, the queue, then the sound path
    fun escape(): Boolean = when {
        route == Route.MuvynWrapped -> false
        spaceTip -> { spaceTip = false; true }
        services.picks?.active == true -> { services.picks?.leave(); true }
        panelOver -> { panelOver = false; true }
        nowPlaying && soundPath -> { soundPath = false; true }
        !nowPlaying && queueOpen -> { queueOpen = false; true }
        else -> false
    }

    // "your Muvyn Wrapped is ready": once a year from 1 December, half a second after Home, only when the year has a story
    val recapShown by lib.settings.recapShownYear.collectAsState()
    val recapName by lib.settings.name.collectAsState()
    val pureBlack by lib.settings.pureBlack.collectAsState()
    var recapCard by remember { mutableStateOf(false) }
    val onHome by androidx.compose.runtime.rememberUpdatedState(route == Route.Home)
    LaunchedEffect(fresh) {
        // the date and "shown already" first, so the log is read only when it matters
        if (fresh != false || today == null || !com.volvasight.muvyn.data.muvynwrapped.recapCardDue(today, lib.settings.recapShownYear.value, hasStory = true)) return@LaunchedEffect
        kotlinx.coroutines.delay(500)
        if (!onHome) return@LaunchedEffect
        val story = storyReady(lib, today.year, today)
        if (!com.volvasight.muvyn.data.muvynwrapped.recapCardDue(today, lib.settings.recapShownYear.value, story) || !onHome) return@LaunchedEffect
        recapCard = true
        lib.settings.setRecapShownYear(today.year)
    }
    val recapYear = if (recapCard || today == null) null else com.volvasight.muvyn.data.muvynwrapped.recapButtonYear(today, recapShown)
    val recapBlur by androidx.compose.animation.core.animateDpAsState(if (recapCard) 6.dp else 0.dp, tween(if (reduce) 0 else 350))

    var rootFocused by remember { mutableStateOf(false) }
    val toggle: () -> Unit = { if (last != null) services.player.playList(listOf(last), 0, "Home") else services.player.toggle() }
    Box(
        Modifier.testTag("app").fillMaxSize().background(base).trackInput().onFocusChanged { rootFocused = it.isFocused }.focusRequester(root).focusable()
            .pointerInput(Unit) { awaitPointerEventScope { while (true) { val e = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial); if (e.type == androidx.compose.ui.input.pointer.PointerEventType.Press) { if (e.button == androidx.compose.ui.input.pointer.PointerButton.Back) nav.back() else if (!keysOpen) root.requestFocus() } } } }
            // what works everywhere, typing or not: Ctrl and Alt keys, Esc
            .onPreviewKeyEvent {
                val ctrl = it.isCtrlPressed || (isMac && it.isMetaPressed)
                if (it.type != KeyEventType.KeyDown) false
                // the list keeps focus on its close button; Esc closes it
                else if (keysOpen) { if (it.key == Key.Escape) closeKeys(); it.key == Key.Escape || it.key == Key.Tab }
                else if (ctrl && it.key == Key.K) { jumpOpen = true; runCatching { jump.requestFocus() }; true }
                else if (ctrl && it.key in TAB_KEYS) { nav.tab(NavStack.rootOf(TAB_KEYS.getValue(it.key))); true }
                else if (ctrl && it.key == Key.Comma) { nav.tab(Route.Settings); true }
                else if (isBackKey(it.key, it.isAltPressed, it.isMetaPressed, isMac)) nav.back()
                else if (it.key == Key.Escape) escape()
                else false
            }
            // what a text field or a focused button didn't take: Space, single keys, Shift and Ctrl arrows
            .onKeyEvent {
                if (it.type != KeyEventType.KeyDown) return@onKeyEvent false
                if (keysOpen) return@onKeyEvent true
                // neither the window nor a button has focus: something you type in has, and the keys are its
                if (!rootFocused && InputMode.focused == null) return@onKeyEvent false
                val ctrl = it.isCtrlPressed || (isMac && it.isMetaPressed)
                val song = state.current
                val radio = song?.isRadio == true
                val player = services.player
                val plain = !ctrl && !it.isAltPressed && !it.isMetaPressed
                when {
                    it.utf16CodePoint == '?'.code || (it.key == Key.Slash && it.isShiftPressed) -> openKeys()
                    // a focused button takes Space itself (and its held-down repeats end here, unused)
                    plain && !it.isShiftPressed && it.key == Key.Spacebar -> { if (InputMode.focused == null) toggle() }
                    radio && it.key in listOf(Key.DirectionLeft, Key.DirectionRight, Key.S, Key.R, Key.L) -> return@onKeyEvent false
                    ctrl && it.key == Key.DirectionRight -> player.next()
                    ctrl && it.key == Key.DirectionLeft -> player.previous()
                    ctrl && it.key == Key.DirectionUp -> volume.step(10f)
                    ctrl && it.key == Key.DirectionDown -> volume.step(-10f)
                    plain && it.isShiftPressed && it.key == Key.DirectionRight -> player.seekTo((player.position.value + 10_000).coerceAtMost(state.durationMs.coerceAtLeast(0)))
                    plain && it.isShiftPressed && it.key == Key.DirectionLeft -> player.seekTo((player.position.value - 10_000).coerceAtLeast(0))
                    plain && !it.isShiftPressed && it.key == Key.M -> volume.toggleMute()
                    plain && !it.isShiftPressed && it.key == Key.S -> player.cycleShuffle()
                    plain && !it.isShiftPressed && it.key == Key.R -> player.cycleRepeat()
                    plain && !it.isShiftPressed && it.key == Key.L -> { if (song != null && !song.isLocal) scope.launch { toggleSaved(lib, song) } }
                    else -> return@onKeyEvent false
                }
                true
            },
    ) {
        // the window's colour and glow, and Home's picture over them, are what the frosted search bar, gear and card blur:
        // the same glass on every page, with the picture only where there is one
        Box(Modifier.fillMaxSize().hazeSource(bannerHaze, zIndex = 0f).background(base).background(Brush.radialGradient(listOf(glow.copy(alpha = if (Palette.dark) 0.42f else 0.22f), Color.Transparent), center = androidx.compose.ui.geometry.Offset(1500f, -100f), radius = 1100f)))
        if (fresh == true && !welcomed) { FirstLaunch(services, flow) { welcomed = true }; BackupDialogs(flow); return@Box }
        if (fresh == null) return@Box
        androidx.compose.runtime.CompositionLocalProvider(LocalReduceMotion provides reduce, LocalShowKeys provides { openKeys() }) {
        BoxWithConstraints(Modifier.fillMaxSize().then(if (recapBlur > 0.dp && route != Route.MuvynWrapped) Modifier.blur(recapBlur) else Modifier)) {
            // the story fills the whole window: no top bar, side panel or player bar until it closes
            if (route == Route.MuvynWrapped) {
                MuvynWrappedPage(services) { if (!nav.back()) nav.tab(Route.Home) }
                return@BoxWithConstraints
            }
            val compact = maxWidth < 1150.dp
            val wide = maxWidth >= 1100.dp
            LaunchedEffect(wide) { panelOver = false }
            val docked = panelAllowed && wide && panelPref
            val panelWidth = if (compact) 330.dp else 380.dp
            fun togglePanel() {
                if (!panelAllowed) return
                if (wide) { panelPref = !panelPref; lib.prefs.edit().putBoolean(SIDE_PANEL_KEY, panelPref).apply() } else panelOver = !panelOver
            }
            val sidePanel: @Composable () -> Unit = {
                SidePanel(services, state, panelWidth, maxHeight, { lyricsFirst = true; nav.go(Route.NowPlaying) }, { panelOver = false; queueOpen = true })
            }
            Row(Modifier.fillMaxSize().hazeSource(haze)) {
                Box(Modifier.weight(1f).fillMaxHeight()) {
                // Home's picture runs behind the top row
                androidx.compose.animation.AnimatedVisibility(route == Route.Home && !nowPlaying, enter = androidx.compose.animation.fadeIn(tween(350)), exit = androidx.compose.animation.fadeOut(tween(350))) {
                    HomeBanner(services, homeList, base, Modifier.hazeSource(bannerHaze, zIndex = 1f))
                }
                androidx.compose.animation.AnimatedVisibility(nowPlaying, enter = androidx.compose.animation.fadeIn(tween(350)), exit = androidx.compose.animation.fadeOut(tween(350))) {
                    NowPlayingBackdrop(state.current, base, Modifier.hazeSource(bannerHaze, zIndex = 1f))
                }
                androidx.compose.runtime.CompositionLocalProvider(LocalBannerHaze provides bannerHaze) {
                Column(Modifier.fillMaxSize()) {
                    // the top bar lies over this, across the whole window
                    Spacer(Modifier.height(TOP_BAR))
                    Box(Modifier.weight(1f).fillMaxWidth().padding(start = if (compact) 28.dp else 40.dp, end = if (compact) 28.dp else 40.dp)) {
                        // with the side panel hidden its room goes to the page
                        val slot = if (nowPlaying) npQueue else queueOpen || docked
                        val cap = (if (nowPlaying || route.page == Page.Home || route == Route.MusicBot) 1400.dp else 1180.dp) + (if (slot) 0.dp else panelWidth)
                        val pad = Modifier.testTag("page").widthIn(max = cap).fillMaxHeight().padding(top = 10.dp)
                        // pages fade into each other instead of snapping
                        // a page opened from this one slides in from the right, Back from the left, a tab only fades
                        androidx.compose.runtime.CompositionLocalProvider(LocalBottomInset provides (if (state.current != null) 112.dp else 0.dp)) { androidx.compose.animation.AnimatedContent(Shown(route, nav.key, nav.previous), transitionSpec = {
                            val shift = with(density) { Motion.pageShift(nav.move, reduce).roundToPx() }
                            (androidx.compose.animation.fadeIn(Motion.enter(reduce)) + androidx.compose.animation.slideInHorizontally(Motion.enter(reduce)) { shift })
                                .togetherWith(androidx.compose.animation.fadeOut(Motion.exit(reduce)) + androidx.compose.animation.slideOutHorizontally(Motion.exit(reduce)) { -shift })
                                // under reduce motion a page of another width takes it at once instead of growing to it
                                .using(if (reduce) androidx.compose.animation.SizeTransform(clip = false) { _, _ -> androidx.compose.animation.core.snap() } else androidx.compose.animation.SizeTransform())
                        }, contentKey = { it.key }) { shown ->
                            val back = { nav.back(); Unit }
                            kept.SaveableStateProvider(shown.key) { androidx.compose.runtime.CompositionLocalProvider(LocalBack provides shown.back?.let { BackTo(backTitle(services, it), back) }) {
                            when (val r = shown.route) {
                                Route.NowPlaying -> NowPlayingPage(services, state, pad, lyricsFirst, { lyricsFirst = false }) { soundPath = !soundPath || !npQueue; npQueue = true }
                                Route.Home -> HomePage(services, { nav.go(it) }, homeList, pad)
                                Route.Search -> SearchPage(services, state, searchTerm, searchRun, { query = it; search(it) }, { nav.go(Route.Found(it)) }, { nav.go(Route.MoodList(it)) }, { nav.go(Route.Radio) }, pad)
                                is Route.MoodList -> MoodPage(services, r.mood, { nav.go(Route.Found(it)) }, pad)
                                is Route.Found -> PageView(services, r.link, { nav.go(Route.Found(it)) }, { nav.go(it) }, pad)
                                is Route.Library -> {
                                    // Library's three lists are one page: switching between them is no step for Back
                                    val go: (Route) -> Unit = { if (it is Route.Library) nav.replace(it) else nav.go(it) }
                                    if (r.view == LibraryView.Playlists) PlaylistsPage(services, go, pad) else SavedPage(services, r.view == LibraryView.Folder, go, pad)
                                }
                                is Route.Playlist -> PlaylistPage(services, r.id, { nav.go(it) }, pad)
                                Route.Settings -> SettingsPage(services, flow, { nav.go(Route.Equalizer) }, { nav.go(Route.MusicBot) }, pad)
                                Route.Equalizer -> EqualizerPage(services, pad)
                                Route.MusicBot -> MusicBotPage(services, pad)
                                Route.Radio -> RadioPage(services, pad)
                                Route.Rotation -> RotationPage(services, { nav.go(Route.MuvynWrapped) }, { nav.go(Route.Found(it)) }, pad)
                                Route.Artists -> ArtistPicker(services, false, back, pad)
                                Route.Saving -> SavingPage(services, pad)
                                Route.MuvynWrapped -> {}
                                is Route.Picture -> PicturePage(services, r.target, pad)
                            }
                            } }
} }
                    }
                }
                }
                }
                // on Now playing the song is shown in the page itself, so the queue takes the side panel's place
                val showQueue = if (nowPlaying) npQueue else queueOpen
                // the width moves and the page widens with it, frame by frame; the panel's content keeps its width and slides out
                androidx.compose.animation.AnimatedVisibility(
                    if (nowPlaying) npQueue else queueOpen || docked, enter = androidx.compose.animation.expandHorizontally(Motion.move(reduce)),
                    exit = androidx.compose.animation.shrinkHorizontally(Motion.move(reduce)),
                ) {
                    // on Now playing it stays the queue while it slides away, so the side panel's cover never flashes in
                    // one ground from the window's top edge, whatever stands on it; the top bar's controls sit over its top
                    PanelSurface(base, glow, panelWidth) {
                        if (nowPlaying && soundPath) SoundPathPanel(services, panelWidth, { soundPath = false; npQueue = false }, { soundPath = false; nav.go(Route.Equalizer) }, Modifier.padding(top = TOP_BAR))
                        else if (showQueue || nowPlaying) QueuePanel(services, state, panelWidth, { if (nowPlaying) npQueue = false else queueOpen = false }, Modifier.padding(top = TOP_BAR))
                        else sidePanel()
                    }
                }
            }
            // a narrow window: the panel lies over the page, and a click beside it closes it
            if (panelOver && panelAllowed && !queueOpen) Box(Modifier.fillMaxSize().padding(top = TOP_BAR).pointerInput(Unit) { detectTapGestures { panelOver = false } }.testTag("panel-over"))
            androidx.compose.animation.AnimatedVisibility(panelOver && panelAllowed && !queueOpen && !wide, Modifier.align(Alignment.TopEnd), enter = androidx.compose.animation.expandHorizontally(Motion.move(reduce)), exit = androidx.compose.animation.shrinkHorizontally(Motion.move(reduce))) {
                Box(Modifier.shadow(24.dp)) { PanelSurface(base, glow, panelWidth) { sidePanel() } }
            }
            androidx.compose.runtime.CompositionLocalProvider(LocalBannerHaze provides bannerHaze) {
                TopBar(nav.page, { nav.tab(NavStack.rootOf(it)) }, { nav.tab(Route.Settings) }, docked || panelOver, panelAllowed, { togglePanel() }, update, onUpdate, updateLabel = updateLabel, recapYear = recapYear, onRecap = { nav.go(Route.MuvynWrapped) }, saving = { SavingButton(services) { nav.go(Route.Saving) } }) { collapsed ->
                    if (collapsed && !jumpOpen) JumpButton { jumpOpen = true }
                    else {
                        // a field opened from the round button folds back once it is left
                        var had by remember { mutableStateOf(false) }
                        Box(Modifier.onFocusChanged { if (it.hasFocus) had = true else if (had) { had = false; jumpOpen = false } }) {
                            JumpBar(services, query, { query = it }, jump, { jumpOpen = false; root.requestFocus() }, if (update != null) 156.dp else 220.dp, { nav.go(it) }, { nav.tab(Route.NowPlaying) }, { search() }, { searchTerm = ""; nav.tab(Route.Search) })
                        }
                        if (collapsed) LaunchedEffect(Unit) { runCatching { jump.requestFocus() } }
                    }
                }
            }
            PlayerBar(services, state, haze, if (nowPlaying) npQueue else queueOpen, { if (nowPlaying) { if (soundPath) soundPath = false else npQueue = !npQueue } else queueOpen = !queueOpen }, {
                    toggle()
                    // clicked, not keyed: say once that Space does this
                    if (!InputMode.keyboard && !lib.prefs.getBoolean(SPACE_TIP_KEY, false)) { lib.prefs.edit().putBoolean(SPACE_TIP_KEY, true).apply(); spaceTip = true }
                },
                { nav.go(Route.Equalizer) }, volume, { nav.go(Route.NowPlaying) }, Modifier.align(Alignment.BottomCenter).padding(start = 24.dp, end = 24.dp, bottom = 20.dp))
            SpaceTipHost(spaceTip, Modifier.align(Alignment.BottomCenter).padding(bottom = 120.dp)) { spaceTip = false }
            Rise(keysOpen) {
                ShortcutList(keysClose) { closeKeys() }
                LaunchedEffect(Unit) { runCatching { keysClose.requestFocus() } }
            }
            val notice by services.notice.collectAsState()
            val toast = services.toast
            androidx.compose.animation.AnimatedVisibility(notice != null || toast != null, Modifier.align(Alignment.BottomCenter).padding(bottom = 112.dp), enter = androidx.compose.animation.fadeIn(tween(200)), exit = androidx.compose.animation.fadeOut(tween(300))) {
                var shown by remember { mutableStateOf("") }
                var shownAction by remember { mutableStateOf<Pair<String, () -> Unit>?>(null) }
                (toast?.text ?: notice)?.let { shown = it }
                if (toast != null) shownAction = toast.action
                Row(Modifier.clip(androidx.compose.foundation.shape.RoundedCornerShape(17.dp)).background(Palette.high).padding(horizontal = 16.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(14.dp)) {
                    androidx.compose.material3.Text(shown, color = Palette.ink, fontSize = 13.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold)
                    // a song's own notice has no button; the toast's does
                    if (toast != null) shownAction?.let { (label, click) ->
                        androidx.compose.material3.Text(label, color = Palette.accent, fontSize = 13.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, modifier = Modifier.clip(androidx.compose.foundation.shape.RoundedCornerShape(8.dp)).press(ring = false) { services.toast = null; click() }.padding(4.dp))
                    }
                }
            }
        }
        if (recapCard && today != null) RecapCard(recapName, today.year, Look(Palette.dark, Palette.dark && pureBlack).base, { recapCard = false; nav.go(Route.MuvynWrapped) }) { recapCard = false }
        }
        BackupDialogs(flow)
        LosslessDialog(services)
        ImportDialog(services) { nav.go(Route.Playlist(it)) }
        ShareDialog(services) { nav.go(Route.Picture(it)) }
    }
}

fun clock(ms: Long): String { val s = (ms / 1000).coerceAtLeast(0); return "%d:%02d".format(s / 60, s % 60) }

/** A thin seek bar: drag or click to set a value between 0 and [max]; [onDone] runs when the finger or the button lets go. */
@Composable
fun Track(value: Float, max: Float, color: Color, onChange: (Float) -> Unit, onDone: () -> Unit, modifier: Modifier = Modifier) {
    var width by remember { mutableStateOf(1) }
    val frac = (value / max).coerceIn(0f, 1f)
    Box(
        modifier.height(20.dp).onSizeChanged { width = it.width.coerceAtLeast(1) }
            .pointerInput(max) { detectTapGestures { onChange(it.x / width * max); onDone() } }
            .pointerInput(max) { detectHorizontalDragGestures(onDragEnd = onDone, onDragCancel = onDone) { change, _ -> onChange((change.position.x / width).coerceIn(0f, 1f) * max) } },
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(Modifier.fillMaxWidth().height(4.dp).clip(CircleShape).background(Palette.ink.copy(alpha = 0.12f)))
        Box(Modifier.fillMaxWidth(frac).height(4.dp).clip(CircleShape).background(color))
        Box(Modifier.offset { IntOffset((frac * width).toInt() - 6.dp.roundToPx(), 0) }.size(12.dp).clip(CircleShape).background(Palette.ink))
    }
}

/** Pages with no room for the side panel: the panel button there is off. */
/** Ctrl 1 to 4: the four places, as their tabs. */
private val TAB_KEYS = mapOf(Key.One to Page.Home, Key.Two to Page.Search, Key.Three to Page.Library, Key.Four to Page.NowPlaying)

/** Opens the shortcut list: Settings › About has a row for it. */
val LocalShowKeys = androidx.compose.runtime.compositionLocalOf<() -> Unit> { {} }

private val NO_PANEL = setOf(Route.Settings, Route.Equalizer, Route.MusicBot, Route.NowPlaying)

/** How tall the top bar is: the pages and the side panel start under it. */
val TOP_BAR = 64.dp

/** One visit on screen: its page, the key its kept state is under, and where Back goes from it. */
private data class Shown(val route: Route, val key: Any, val back: Route?)

/** What a Back link names: the page it goes back to. */
@Composable
private fun backTitle(services: Services, r: Route): String = when (r) {
    Route.Home -> "Home"
    Route.Search -> "Search"
    is Route.Library -> "Library"
    Route.NowPlaying -> "Now playing"
    Route.Settings -> "Settings"
    Route.Equalizer -> "Equalizer"
    Route.MusicBot -> "Music bot"
    Route.Rotation -> "Your rotation"
    Route.Radio -> "Radio"
    Route.MuvynWrapped -> "Muvyn Wrapped"
    Route.Saving -> "Saving"
    Route.Artists -> "Your artists"
    is Route.Picture -> "Picture"
    is Route.MoodList -> r.mood.name
    is Route.Found -> r.link.name
    is Route.Playlist -> {
        val lists by services.library.db.playlists().observePlaylists().collectAsState(emptyList())
        lists.firstOrNull { it.id == r.id }?.name ?: "Playlist"
    }
}
