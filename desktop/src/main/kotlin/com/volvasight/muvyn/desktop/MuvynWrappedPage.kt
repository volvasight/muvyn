package com.volvasight.muvyn.desktop

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.volvasight.muvyn.data.db.ListenRow
import com.volvasight.muvyn.data.db.SongEntity
import com.volvasight.muvyn.data.db.SongYearEntity
import com.volvasight.muvyn.data.source.artAt
import com.volvasight.muvyn.data.muvynwrapped.CardId
import com.volvasight.muvyn.data.muvynwrapped.MusicBrainz
import com.volvasight.muvyn.data.muvynwrapped.MuvynWrappedStats
import com.volvasight.muvyn.data.muvynwrapped.WrappedPeriod
import com.volvasight.muvyn.data.muvynwrapped.calendarYear
import com.volvasight.muvyn.data.muvynwrapped.lookUpYears
import com.volvasight.muvyn.data.muvynwrapped.morePlaysNeeded
import com.volvasight.muvyn.data.muvynwrapped.nextToLookUp
import com.volvasight.muvyn.data.muvynwrapped.periodChoices
import com.volvasight.muvyn.data.muvynwrapped.shownCards
import com.volvasight.muvyn.data.muvynwrapped.muvynWrappedStats
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.atomic.AtomicBoolean

/** The story's own black, on either theme, as on the phone. */
internal val StoryBlack = Color(0xFF0B0B0C)

data class MuvynWrappedState(
    val stats: MuvynWrappedStats, val cards: List<CardId>, val choices: List<WrappedPeriod>,
    /** Songs of the period with / without a year lookup done yet. */
    val checked: Int, val unchecked: Int,
    /** Plays missing for a story; null when the period is over and nothing can be added to it. */
    val morePlays: Int?,
    val name: String,
)

/** The phone's MuvynWrappedViewModel.build: without a [pick], the newest period that has a story. */
internal fun muvynWrappedState(rows: List<ListenRow>, withYear: List<SongYearEntity>, pick: WrappedPeriod?, name: String, now: LocalDate = LocalDate.now(), zone: ZoneId = ZoneId.systemDefault()): MuvynWrappedState {
    val first = rows.minOfOrNull { it.startedAt }?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() } ?: now
    val choices = periodChoices(first, now)
    val years = withYear.mapNotNull { r -> r.year?.let { r.songId to it } }.toMap()
    val checked = withYear.map { it.songId }.toSet()
    fun statsOf(p: WrappedPeriod) = muvynWrappedStats(rows, years, p, zone, checked)
    val stats = if (pick != null) statsOf(pick) else choices.asSequence().map(::statsOf).firstOrNull { shownCards(it).isNotEmpty() } ?: statsOf(calendarYear(now.year, now))
    return MuvynWrappedState(
        stats, shownCards(stats), choices, stats.age.songsTotal - stats.age.unchecked, stats.age.unchecked,
        if (stats.period.to < now) null else morePlaysNeeded(stats), name,
    )
}

/** Whether [year]'s story has a page to show, read once from the log. */
internal suspend fun storyReady(lib: Library, year: Int, today: LocalDate): Boolean = withContext(Dispatchers.Default) {
    val rows = lib.db.listens().observeAll().first()
    val withYear = lib.db.songYears().observeAll().first()
    val years = withYear.mapNotNull { r -> r.year?.let { r.songId to it } }.toMap()
    shownCards(muvynWrappedStats(rows, years, calendarYear(year, today), ZoneId.systemDefault(), withYear.map { it.songId }.toSet())).isNotEmpty()
}

private val looking = AtomicBoolean(false)

/**
 * Release years for played songs, from MusicBrainz, one a second, most played first; what the listening age card needs.
 * One run at a time; it ends when every played song has been asked. Offline or turned away, it waits longer each time.
 */
fun lookUpSongYears(library: Library, scope: CoroutineScope, mb: MusicBrainz) {
    if (!looking.compareAndSet(false, true)) return
    scope.launch {
        try {
            var wait = 60_000L
            while (true) {
                val plays = library.db.listens().playCounts().associate { it.songId to it.n }
                val ids = nextToLookUp(plays, library.db.songYears().all(), System.currentTimeMillis())
                val songs = ids.mapNotNull { library.db.songs().get(it) }
                // a played song with no row would be picked again for ever
                if (songs.isEmpty()) break
                if (lookUpYears(songs, mb, library.db.songYears(), System::currentTimeMillis) { delay(1000) }) wait = 60_000L
                else { delay(wait); wait = minOf(wait * 2, 30 * 60_000L) }
            }
        } catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (e: Exception) { /* the database closed for a restore; the next start asks again */ }
        finally { looking.set(false) }
    }
}

/** A cover filling what it is given, or a quiet square while it loads. */
@Composable
internal fun StoryCover(url: String?, modifier: Modifier, shape: Shape) {
    val image by produceState<ImageBitmap?>(null, url) { value = url?.let { Covers.load(artAt(it, true)) } }
    Box(modifier.clip(shape).background(Color.White.copy(alpha = .08f))) {
        image?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
    }
}

internal const val FAILED = "Couldn't make the picture. Try again."

/** The colour sweep that carries the story forward into each page, as in the mockup. */
private val WipeColour = mapOf(
    CardId.TOP_SONG to Color(0xFFD98A72), CardId.DAY to Color(0xFF4A2E45), CardId.HOURS to Color(0xFFD98A72), CardId.SUN to Color(0xFFF3C27A),
    CardId.MONTHS to Color(0xFFB0525F), CardId.AGE to Color(0xFFEFE6D6), CardId.TYPE to Color(0xFFC9786B),
)

/**
 * Muvyn Wrapped: the period's story filling the whole window. ← and → or a click move between pages (the left third goes back),
 * Esc closes, and on the first page holding Space or the sun starts it.
 */
@Composable
fun MuvynWrappedPage(services: Services, onClose: () -> Unit) {
    val lib = services.library
    LaunchedEffect(Unit) { services.lookUpYears() }
    val rows by remember(lib) { lib.db.listens().observeAll() }.collectAsState(null)
    val years by remember(lib) { lib.db.songYears().observeAll() }.collectAsState(null)
    val name by lib.settings.name.collectAsState()
    val black by lib.settings.pureBlack.collectAsState()
    var picked by remember { mutableStateOf<WrappedPeriod?>(null) }
    val loaded by produceState<MuvynWrappedState?>(null, rows, years, picked, name) {
        val r = rows ?: return@produceState; val y = years ?: return@produceState
        value = withContext(Dispatchers.Default) { muvynWrappedState(r, y, picked, name) }
    }
    val look = Look(Palette.dark, Palette.dark && black)
    BoxWithConstraints(Modifier.fillMaxSize().background(look.base)) {
        val k = minOf(maxWidth.value / 1280f, maxHeight.value / 800f)
        CompositionLocalProvider(LocalLook provides look, LocalK provides k) {
            loaded?.let { Story(services, it, { p -> picked = p }, onClose, Size(maxWidth.value, maxHeight.value)) }
        }
    }
}

@Composable
private fun Story(services: Services, state: MuvynWrappedState, onPick: (WrappedPeriod) -> Unit, onClose: () -> Unit, window: Size) {
    val cards = state.cards
    val look = LocalLook.current
    val k = LocalK.current
    val calm = LocalReduceMotion.current
    // a new period starts again from the first page
    var index by remember(state.stats.period) { mutableIntStateOf(0) }
    val now by rememberUpdatedState(index)
    fun go(to: Int) { if (to in cards.indices) index = to }
    val player = services.player
    val chrome = remember(cards, state.stats.period) {
        StoryChrome({ go(now + 1) }, { s -> if (player.state.value.current?.id == s.id) player.toggle() else player.playList(listOf(s.toSong()), 0, "Muvyn Wrapped") })
    }
    LaunchedEffect(chrome) { player.state.collect { chrome.playing = if (it.wantsPlay) it.current?.id else null } }
    // the page on screen trails [index] by the first half of the sweep, which hides the swap
    var shown by remember(state.stats.period) { mutableIntStateOf(index) }
    val wipe = remember { Animatable(0f) }
    LaunchedEffect(index, cards) {
        wipe.snapTo(0f)
        if (index > shown && !calm) {
            launch { wipe.animateTo(1f, tween(620, easing = CubicBezierEasing(.65f, 0f, .35f, 1f))) }
            delay(300)
        }
        shown = index
    }
    val id = cards.getOrNull(shown.coerceIn(0, (cards.size - 1).coerceAtLeast(0)))
    val ink by animateColorAsState(id?.let { chrome.ink[it] } ?: look.ink, if (calm) snap() else tween(500), label = "ink")
    var menu by remember { mutableStateOf(false) }
    // the edge arrows show while the mouse moves, and fade after a moment of stillness
    var moved by remember { mutableLongStateOf(0L) }
    var moving by remember { mutableStateOf(false) }
    LaunchedEffect(moved) { if (moved > 0) { moving = true; delay(1800); moving = false } }

    val scope = rememberCoroutineScope()
    var working by remember { mutableStateOf(false) }
    var toast by remember { mutableStateOf<String?>(null) }
    // a failure stays until the next try or the next page, so it can't be missed
    LaunchedEffect(toast) { if (toast != null && !working && toast != FAILED) { delay(1600); toast = null } }
    LaunchedEffect(index) { if (toast == FAILED) toast = null }
    fun picture(page: CardId, save: Boolean) {
        if (working) return
        working = true
        toast = if (save) "Saving this page…" else if (page == CardId.TYPE) "Making your card picture…" else "Making a picture of this page…"
        // the page as it is now: the card's side, the sky's hour
        val scene = chrome.scene.toMap()
        scope.launch {
            var done: String? = null
            try {
                val png = storyPicture(state, page, scene, window, look, k)
                done = if (save) {
                    withContext(Dispatchers.IO) { pictureFile("Muvyn Wrapped ${state.stats.period.label} ${page.name.lowercase().replace('_', ' ')}").writeBytes(png) }
                    "Saved to your Pictures folder"
                } else { copyPicture(png); "Copied. Paste it into a chat." }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) { done = FAILED }
            finally { working = false; toast = done }
        }
    }

    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    Box(
        Modifier.fillMaxSize().focusRequester(focus).focusable()
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val e = awaitPointerEvent(PointerEventPass.Initial)
                        if (e.type == PointerEventType.Move) moved = System.nanoTime()
                        // the window takes the keys back on any click; the story asks for them again, after it
                        if (e.type == PointerEventType.Press) focus.requestFocus()
                    }
                }
            }
            // a click on the page itself, away from anything with clicks of its own: the left third goes back, the rest forward
            .pointerInput(cards) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Final)
                    if (down.isConsumed) return@awaitEachGesture
                    val up = waitForUpOrCancellation(PointerEventPass.Final) ?: return@awaitEachGesture
                    if (cards.getOrNull(now) == CardId.INTRO) return@awaitEachGesture
                    go(if (up.position.x < size.width * .3f) now - 1 else now + 1)
                }
            }
            .onKeyEvent {
                val intro = cards.getOrNull(now) == CardId.INTRO
                when {
                    intro && (it.key == Key.Spacebar || it.key == Key.Enter) -> { chrome.spaceHeld = it.type == KeyEventType.KeyDown; true }
                    it.type != KeyEventType.KeyDown -> false
                    // turning pages isn't moving focus, so the card or a cover clicked before keeps no focus ring; Tab still shows it
                    it.key == Key.DirectionLeft -> { InputMode.keyboard = false; go(now - 1); true }
                    it.key == Key.DirectionRight -> { InputMode.keyboard = false; go(now + 1); true }
                    it.key == Key.Escape -> { if (menu) menu = false else onClose(); true }
                    else -> false
                }
            },
    ) {
        if (id == null) NotEnough(state.morePlays)
        else AnimatedContent(
            id, Modifier.fillMaxSize(),
            transitionSpec = {
                if (calm) EnterTransition.None togetherWith ExitTransition.None
                else (fadeIn(tween(450, easing = StoryEase)) + scaleIn(tween(550, easing = StoryEase), .98f)) togetherWith
                    (fadeOut(tween(450, easing = StoryEase)) + scaleOut(tween(550, easing = StoryEase), .98f))
            },
            label = "page",
        ) { page -> CompositionLocalProvider(LocalChrome provides chrome) { StoryCard(page, state) } }

        val p = wipe.value
        if (p > 0f && p < 1f) {
            val colour = WipeColour[cards[index.coerceIn(cards.indices)]] ?: Palette.accent
            Canvas(Modifier.fillMaxSize()) {
                val left = if (p < .5f) 0f else (p - .5f) * 2 * size.width
                val right = if (p < .5f) p * 2 * size.width else size.width
                drawRect(colour, Offset(left, 0f), Size(right - left, size.height))
            }
        }

        if (id != null) {
            if (shown > 0) Edge(Icons.Back, "Previous page", moving, ink, look.base, Modifier.align(Alignment.CenterStart).padding(start = 14.dp)) { go(now - 1) }
            if (shown < cards.lastIndex) Edge(Icons.Chevron, "Next page", moving, ink, look.base, Modifier.align(Alignment.CenterEnd).padding(end = 14.dp)) { go(now + 1) }
        }

        Box(Modifier.fillMaxWidth().height(76.dp)) {
            Tip("Back to Home", "Esc") { ChromeButton(Icons.ArrowBack, "Back to Home", ink, Modifier.padding(start = 16.dp, top = 12.dp), onClose) }
            if (state.choices.size > 1) Box(Modifier.align(Alignment.TopEnd).padding(end = 16.dp, top = 12.dp)) {
                Tip("Choose period") { ChromeButton(Icons.Tune, "Choose period", ink) { menu = true } }
                DropdownMenu(menu, { menu = false }, containerColor = Palette.surface) {
                    state.choices.forEach { c ->
                        val on = c == state.stats.period
                        DropdownMenuItem(
                            { Text(c.label, color = Palette.ink, fontSize = 14.sp, fontWeight = if (on) FontWeight.ExtraBold else FontWeight.Normal) },
                            { menu = false; onPick(c) },
                            trailingIcon = if (on) { { Icon(Icons.Check, "Current period", Modifier.size(18.dp), Palette.ink) } } else null,
                        )
                    }
                }
            }
            if (cards.isNotEmpty()) Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = 64.dp), Arrangement.spacedBy(4.dp)) {
                cards.indices.forEach { i ->
                    val fill by animateFloatAsState(if (i <= shown) 1f else 0f, if (calm) snap() else tween(500, easing = StoryEase), label = "segment")
                    Box(
                        Modifier.weight(1f).height(3.dp).clip(RoundedCornerShape(2.dp)).background(ink.copy(alpha = .25f))
                            .drawBehindFill(ink, fill),
                    )
                }
            }
        }

        // the foot: quiet key hints on the left, Download and Share on the right; on the day page they stop short of the cover
        val right = if (id == CardId.DAY) u(DAY_COVER) + 28.dp else 28.dp
        Row(
            Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(start = 28.dp, end = right, bottom = 20.dp).height(44.dp),
            Arrangement.SpaceBetween, Alignment.CenterVertically,
        ) {
            Keys(id == CardId.INTRO, ink)
            val open = id != null && id != CardId.INTRO && chrome.waiting[id] != true
            val rowIn by animateFloatAsState(if (open) 1f else 0f, if (calm) snap() else tween(400, easing = StoryEase), label = "actions")
            if (id != null && rowIn > 0f) Actions(id, ink, rowIn, open, { picture(id, true) }) { picture(id, false) }
        }

        val message by animateFloatAsState(if (toast != null) 1f else 0f, if (calm) snap() else tween(300), label = "toast")
        var lastToast by remember { mutableStateOf("") }
        toast?.let { lastToast = it }
        if (message > 0f) Text(
            lastToast,
            Modifier.align(Alignment.BottomEnd).padding(end = 28.dp, bottom = 76.dp).graphicsLayer { alpha = message; translationY = (1 - message) * 8.dp.toPx() }
                .background(ink, RoundedCornerShape(50)).padding(horizontal = 16.dp, vertical = 10.dp),
            if (id == CardId.AGE) Cream else look.base, style = TextStyle(fontFamily = Albert, fontWeight = FontWeight.Bold, fontSize = 14.sp),
        )
    }
}

private fun Modifier.drawBehindFill(color: Color, fill: Float) = drawBehind { drawRect(color, size = Size(size.width * fill, size.height)) }

/** The back arrow and the period button: floating on the page's colour, in its ink. */
@Composable
private fun ChromeButton(icon: ImageVector, label: String, ink: Color, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val src = remember { MutableInteractionSource() }
    val hovered by src.collectIsHoveredAsState()
    val shape = RoundedCornerShape(12.dp)
    Box(
        modifier.size(44.dp).clip(shape).background(ink.copy(alpha = if (hovered) .12f else 0f)).press(src, role = androidx.compose.ui.semantics.Role.Button, tint = false, shape = shape, onClick = onClick),
        Alignment.Center,
    ) { Icon(icon, label, Modifier.size(22.dp), ink) }
}

/** A round arrow at the window's edge, shown while the mouse moves. */
@Composable
private fun Edge(icon: ImageVector, label: String, moving: Boolean, ink: Color, base: Color, modifier: Modifier, onClick: () -> Unit) {
    val src = remember { MutableInteractionSource() }
    val hovered by src.collectIsHoveredAsState()
    val shown by animateFloatAsState(if (!moving) 0f else if (hovered) 1f else .55f, tween(300), label = "edge")
    if (shown <= 0f && !moving) return
    Box(
        modifier.size(48.dp).graphicsLayer { alpha = shown }.clip(CircleShape).background(base.copy(alpha = .55f))
            .press(src, enabled = moving, role = androidx.compose.ui.semantics.Role.Button, tint = false, shape = CircleShape, onClick = onClick),
        Alignment.Center,
    ) { Icon(icon, label, Modifier.size(24.dp), ink) }
}

/** The quiet key hints at the bottom left. */
@Composable
private fun Keys(intro: Boolean, ink: Color) {
    val style = TextStyle(fontFamily = Albert, fontSize = 12.sp, color = ink)
    Row(Modifier.graphicsLayer { alpha = .5f }, Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
            if (intro) { Text("Hold", style = style); Kbd(ink) { Text("Space", style = style.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold)) }; Text("to start", style = style) }
            else {
                Kbd(ink) { Icon(Icons.ArrowBack, "Left arrow", Modifier.size(12.dp), ink) }
                Kbd(ink) { Icon(Icons.ArrowBack, "Right arrow", Modifier.size(12.dp).graphicsLayer { scaleX = -1f }, ink) }
                Text("to move", style = style)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
            Kbd(ink) { Text("Esc", style = style.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold)) }
            Text("to close", style = style)
        }
    }
}

@Composable
private fun Kbd(ink: Color, content: @Composable () -> Unit) = Box(
    Modifier.heightIn(min = 20.dp).widthIn(min = 22.dp).border(1.dp, ink.copy(alpha = .85f), RoundedCornerShape(5.dp)).padding(horizontal = 5.dp),
    Alignment.Center,
) { content() }

@Composable
private fun Actions(id: CardId, ink: Color, shown: Float, open: Boolean, onSave: () -> Unit, onShare: () -> Unit) {
    // the cream page and the sky take a Share button in their own ink, as in the mockup; the rest take the accent
    val own = id == CardId.AGE || id == CardId.SUN
    val fill = if (own) ink else Palette.accent
    val label = when { id == CardId.AGE -> Cream; own -> if (ink.luminance() > .5f) Color(0xFF1D1813) else Color.White; else -> Palette.onAccent }
    Row(Modifier.graphicsLayer { alpha = shown; translationY = (1 - shown) * 12.dp.toPx() }, Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        val dl = remember { MutableInteractionSource() }
        val dlHover by dl.collectIsHoveredAsState()
        Tip("Download this page") {
            Box(
                Modifier.size(44.dp).graphicsLayer { alpha = if (dlHover) 1f else .8f }.clip(CircleShape).border(1.5.dp, ink, CircleShape)
                    .press(dl, enabled = open, role = androidx.compose.ui.semantics.Role.Button, tint = false, shape = CircleShape, onClick = onSave),
                Alignment.Center,
            ) { Icon(Icons.Download, "Download this page", Modifier.size(20.dp), ink) }
        }
        val share = remember { MutableInteractionSource() }
        val shareHover by share.collectIsHoveredAsState()
        Row(
            Modifier.height(44.dp).graphicsLayer { translationY = if (shareHover) -1.dp.toPx() else 0f }.clip(RoundedCornerShape(22.dp)).background(fill)
                .press(share, enabled = open, role = androidx.compose.ui.semantics.Role.Button, shape = RoundedCornerShape(22.dp), onClick = onShare)
                .padding(start = 18.dp, end = 22.dp),
            Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
        ) {
            Icon(Icons.ShareOn, null, Modifier.size(18.dp), label)
            Text(if (id == CardId.TYPE) "Share your card" else "Share", color = label, style = TextStyle(fontFamily = Albert, fontWeight = FontWeight.ExtraBold, fontSize = 15.sp))
        }
    }
}

@Composable
private fun NotEnough(more: Int?) {
    val l = LocalLook.current
    Column(Modifier.fillMaxSize().padding(start = u(112)), Arrangement.Center) {
        Text("Not enough listening yet", color = l.ink, fontFamily = Heading, fontSize = 40.sp, lineHeight = 44.sp)
        if (more != null) Text("$more more ${if (more == 1) "play" else "plays"} to go", Modifier.padding(top = 10.dp), l.soft, fontSize = 18.sp, fontFamily = Albert)
    }
}

/** The MUVYN mark on a picture: the phone's drawWatermark. [bars] tints the three bars. */
@Composable
internal fun Watermark(modifier: Modifier = Modifier, text: Color = Color.White, bars: Color = MaterialTheme.colorScheme.primary) {
    val em = 18f * .78f // the phone's em is a twentieth of the width, the mark .78 of it
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Canvas(Modifier.size(((3 * .2f + 2 * .14f) * em).dp, em.dp)) {
            val u = size.height
            listOf(.55f, 1f, .7f).forEachIndexed { i, k ->
                val h = .9f * u * k
                drawRoundRect(bars.copy(alpha = .88f), Offset(i * .34f * u, u * .95f - h), Size(.2f * u, h), CornerRadius(.1f * u))
            }
        }
        Spacer(Modifier.width((.4f * em).dp))
        Text("MUVYN", color = text.copy(alpha = text.alpha * .88f), fontSize = em.sp, fontFamily = Albert, fontWeight = FontWeight.Bold, letterSpacing = (-.01f * em).sp)
    }
}

/** Where pictures go: the desktop's Pictures folder, or ~/Pictures. */
internal fun picturesDir(): File = Platform.userFolder("Pictures")

/** The accent's shade that reads on a page whose ink is light ([lightInk]) or dark. */
private fun accentOn(lightInk: Boolean): Color {
    val custom = Palette.custom.takeIf { Palette.accentChoice == AccentChoice.CUSTOM }
    return if (lightInk) custom?.first ?: Palette.accentChoice.dark else custom?.second ?: Palette.accentChoice.light
}

/**
 * [id] as a PNG, the size of the story on screen at twice the pixels: the page still, in its end state, showing what [scene]
 * says it showed (the card's side, the sky's hour), with the MUVYN mark where the back arrow sits.
 */
internal suspend fun storyPicture(state: MuvynWrappedState, id: CardId, scene: Map<CardId, Float>, window: Size, look: Look, k: Float): ByteArray = withContext(Dispatchers.IO) {
    // the covers come first, so the page has them when it is drawn
    pageCovers(state.stats, id).forEach { s -> (s.thumbnailUrl ?: s.thumbPath)?.let { Covers.load(artAt(it, true)); Covers.load(artAt(it, false)) } }
    val chrome = StoryChrome(scene = scene.toMutableMap())
    val shot = ImageComposeScene((window.width * 2).toInt(), (window.height * 2).toInt(), Density(2f, 1f)) {
        CompositionLocalProvider(LocalChrome provides chrome, LocalLook provides look, LocalK provides k, LocalReduceMotion provides true) {
            Box(Modifier.fillMaxSize().background(look.base)) {
                StoryCard(id, state, still = true, scene = scene)
                val ink = chrome.ink[id] ?: look.ink
                Watermark(Modifier.padding(start = 28.dp, top = 26.dp), text = ink, bars = accentOn(ink.luminance() > .5f))
            }
        }
    }
    try {
        var t = 0L
        repeat(8) { shot.render(t); t += 16_000_000; Thread.sleep(30) }
        shot.render(t).encodeToData(EncodedImageFormat.PNG)!!.bytes
    } finally { shot.close() }
}

/**
 * On Your rotation: the way into Muvyn Wrapped, the phone's record sleeve beside what it holds. A click on either opens it.
 */
@Composable
fun MuvynWrappedBand(onOpen: () -> Unit, modifier: Modifier = Modifier) {
    val year = remember { LocalDate.now().year }
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(32.dp), verticalAlignment = Alignment.CenterVertically) {
        MuvynWrappedGate(year, onOpen, Modifier.widthIn(max = 420.dp).weight(1f, fill = false))
        Column(Modifier.weight(1f)) {
            Kicker("Muvyn Wrapped")
            Text(
                buildAnnotatedString { append("Your year, in cards"); withStyle(SpanStyle(color = Palette.accent)) { append(".") } },
                fontFamily = Heading, fontSize = 34.sp, lineHeight = 38.sp, color = Palette.ink, modifier = Modifier.padding(top = 6.dp),
            )
            Text(MUVYN_WRAPPED_LINE, color = Palette.ink2, fontSize = 15.sp, lineHeight = 22.sp, modifier = Modifier.padding(top = 8.dp))
        }
    }
}

private const val MUVYN_WRAPPED_LINE = "Your number one song, your hours, your listening age and what kind of listener you are. " +
    "Saved as pictures, the same as the phone's; nothing leaves this computer."

/** The same, stacked: the sleeve with the words under it, for beside the numbers on a wide window. */
@Composable
fun MuvynWrappedTall(onOpen: () -> Unit, modifier: Modifier = Modifier) {
    Column(modifier) {
        MuvynWrappedGate(remember { LocalDate.now().year }, onOpen)
        Text(
            buildAnnotatedString { append("Your year, in cards"); withStyle(SpanStyle(color = Palette.accent)) { append(".") } },
            fontFamily = Heading, fontSize = 24.sp, lineHeight = 28.sp, color = Palette.ink, modifier = Modifier.padding(top = 16.dp),
        )
        Text(MUVYN_WRAPPED_LINE, color = Palette.ink2, fontSize = 14.sp, lineHeight = 20.sp, modifier = Modifier.padding(top = 6.dp))
    }
}
