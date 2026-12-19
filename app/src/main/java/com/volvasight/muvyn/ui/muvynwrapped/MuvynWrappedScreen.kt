@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.volvasight.muvyn.ui.muvynwrapped

import android.app.Activity
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.os.Build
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
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Spacer
import com.volvasight.muvyn.ui.theme.WhiteStatusIcons
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.statusBarsIgnoringVisibility
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.volvasight.muvyn.data.db.SongEntity
import com.volvasight.muvyn.ui.share.savePicture
import com.volvasight.muvyn.ui.theme.Albert
import kotlinx.coroutines.delay
import kotlin.math.abs
import androidx.compose.foundation.background
import com.volvasight.muvyn.ui.listening.rememberNoMotion
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import com.volvasight.muvyn.ui.share.sharePictures
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.launch
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.volvasight.muvyn.data.db.ListenRow
import com.volvasight.muvyn.data.db.SongYearEntity
import com.volvasight.muvyn.data.muvynwrapped.CardId
import com.volvasight.muvyn.data.muvynwrapped.MuvynWrappedStats
import com.volvasight.muvyn.data.muvynwrapped.WrappedPeriod
import com.volvasight.muvyn.data.muvynwrapped.calendarYear
import com.volvasight.muvyn.data.muvynwrapped.morePlaysNeeded
import com.volvasight.muvyn.data.muvynwrapped.periodChoices
import com.volvasight.muvyn.data.muvynwrapped.shownCards
import com.volvasight.muvyn.data.muvynwrapped.muvynWrappedStats
import com.volvasight.muvyn.ui.Icons
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

data class MuvynWrappedState(
    val stats: MuvynWrappedStats, val cards: List<CardId>, val choices: List<WrappedPeriod>,
    /** Songs of the period with / without a year lookup done yet. */
    val checked: Int, val unchecked: Int,
    /** Plays missing for a story; null when the period is over and nothing can be added to it. */
    val morePlays: Int? = null,
    /** The listener's name for the type card; empty when none. */
    val name: String = "",
    /** What the pages showed when a picture was asked for: the card's side (1 the back), the sky's hour. */
    val scene: Map<CardId, Float> = emptyMap(),
)

class MuvynWrappedViewModel(listens: Flow<List<ListenRow>>, years: Flow<List<SongYearEntity>>, private val today: () -> LocalDate = LocalDate::now, name: Flow<String> = flowOf("")) : ViewModel() {
    private val picked = MutableStateFlow<WrappedPeriod?>(null)
    private val zone = ZoneId.systemDefault()

    private fun build(rows: List<ListenRow>, rowsWithYear: List<SongYearEntity>, pick: WrappedPeriod?, name: String): MuvynWrappedState {
        val now = today()
        val first = rows.minOfOrNull { it.startedAt }?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() } ?: now
        val choices = periodChoices(first, now)
        val yearMap = rowsWithYear.mapNotNull { r -> r.year?.let { r.songId to it } }.toMap()
        val checkedIds = rowsWithYear.map { it.songId }.toSet()
        fun statsOf(p: WrappedPeriod) = muvynWrappedStats(rows, yearMap, p, zone, checkedIds)
        // without a pick: the newest period that has a story (January starts with a nearly empty new year)
        val stats = if (pick != null) statsOf(pick) else choices.asSequence().map(::statsOf).firstOrNull { shownCards(it).isNotEmpty() }
            ?: statsOf(calendarYear(now.year, now))
        return MuvynWrappedState(
            stats, shownCards(stats), choices, stats.age.songsTotal - stats.age.unchecked, stats.age.unchecked,
            if (stats.period.to < now) null else morePlaysNeeded(stats), name,
        )
    }

    /** Null until the log and the years have both been read. */
    val state: StateFlow<MuvynWrappedState?> = combine(listens, years, picked, name, ::build).flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun pick(p: WrappedPeriod) { picked.value = p }
}

@Composable
fun MuvynWrappedScreen(
    vm: MuvynWrappedViewModel, onBack: () -> Unit, bottomInset: Dp,
    /** Plays (or pauses) the top song from its page; null: the cover is only a picture. */
    preview: ((SongEntity) -> Unit)? = null,
    capture: suspend (Activity, CardId, MuvynWrappedState) -> Bitmap = { a, id, s -> captureStoryCard(a, id, s) },
) {
    val loaded by vm.state.collectAsStateWithLifecycle()
    val state = loaded ?: return
    // a new period starts again from the first page
    var index by rememberSaveable(state.stats.period) { mutableIntStateOf(0) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var working by remember { mutableStateOf(false) }
    var toast by remember { mutableStateOf<String?>(null) }
    // a failure stays until the next try or the next page, so it can't be missed
    LaunchedEffect(toast) { if (toast != null && !working && toast != FAILED) { delay(1600); toast = null } }
    LaunchedEffect(index) { if (toast == FAILED) toast = null }
    val scene = remember { HashMap<CardId, Float>() }
    fun picture(id: CardId, save: Boolean) {
        if (working) return
        working = true
        toast = if (save) "Saving this page…" else if (id == CardId.TYPE) "Making your card picture…" else "Making a picture of this page…"
        // tied to the screen: leaving it cancels the work and nothing is shared
        // the page as it is now: the card's side, the sky's hour
        val shot = state.copy(scene = scene.toMap())
        scope.launch {
            var done: String? = null
            try {
                val activity = generateSequence(context) { (it as? ContextWrapper)?.baseContext }.filterIsInstance<Activity>().first()
                if (save && Build.VERSION.SDK_INT >= 29) {
                    val b = capture(activity, id, shot)
                    try { savePicture(context, b, "muvynwrapped-${state.stats.period.label.lowercase().replace(' ', '-')}-${id.name.lowercase()}") } finally { b.recycle() }
                    done = "Saved to your photos"
                } else sharePictures(context, 1) { capture(activity, id, shot) }
            } catch (e: TimeoutCancellationException) { done = FAILED } // a stalled capture, not the screen going away
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { done = FAILED }
            finally { working = false; toast = done }
        }
    }
    val top = WindowInsets.statusBarsIgnoringVisibility.asPaddingValues().calculateTopPadding()
    // the back arrow and the period button float on the page, in its ink
    val header: @Composable (Color) -> Unit = { ink ->
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp).ix(), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onBack) { Icon(Icons.Back, "Back", tint = ink) }
            Spacer(Modifier.weight(1f))
            PeriodMenu(state.choices, state.stats.period, vm::pick, ink)
        }
    }
    StoryTheme {
        if (state.cards.isEmpty()) Column(Modifier.fillMaxSize().padding(top = top)) {
            header(MaterialTheme.colorScheme.onBackground)
            NotEnough(state.morePlays, bottomInset)
        }
        else StoryShell(
            state.cards, index, { index = it }, { picture(it, false) }, if (Build.VERSION.SDK_INT >= 29) { id: CardId -> picture(id, true) } else null, toast, preview,
            bottom = bottomInset, top = top, header = header, scene = scene,
        ) { StoryCard(it, state) }
    }
}

/** One icon button that opens the periods to pick from, the current one ticked. */
@Composable
private fun PeriodMenu(choices: List<WrappedPeriod>, period: WrappedPeriod, pick: (WrappedPeriod) -> Unit, ink: Color) {
    if (choices.size < 2) return
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton({ open = true }) { Icon(Icons.Tune, "Choose period", tint = ink) }
        DropdownMenu(open, { open = false }) {
            choices.forEach { p ->
                DropdownMenuItem(
                    { Text(p.label, fontWeight = if (p == period) FontWeight.Bold else null) },
                    { open = false; pick(p) },
                    trailingIcon = if (p == period) { { Icon(Icons.Check, "Current period") } } else null,
                )
            }
        }
    }
}

internal const val FAILED = "Couldn't make the picture. Try again."

/** The story's screen in the app's theme: light, dark or pure black, with the user's accent. */
@Composable
internal fun StoryTheme(content: @Composable () -> Unit) =
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { content() }

@Composable
internal fun NotEnough(more: Int?, bottom: Dp = 0.dp) {
    Column(Modifier.fillMaxSize().padding(start = 20.dp, end = 20.dp, bottom = bottom), Arrangement.Center) {
        Text("Not enough listening yet", style = MaterialTheme.typography.headlineMedium)
        if (more != null) Text("$more more ${if (more == 1) "play" else "plays"} to go", Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
internal fun StoryCard(id: CardId, state: MuvynWrappedState, still: Boolean = false) {
    when (id) {
        CardId.INTRO -> IntroCard(state.stats, state.name, still)
        CardId.TOP_SONG -> TopSongCard(state.stats, still)
        CardId.HOURS -> HoursCard(state.stats, still)
        CardId.AGE -> AgeCard(state.stats, state.checked, state.unchecked, state.name, still)
        CardId.DAY -> DayCard(state.stats, still)
        CardId.MONTHS -> MonthsCard(state.stats, still)
        CardId.SUN -> SunCard(state.stats, still, state.scene[CardId.SUN])
        CardId.TYPE -> TypeCard(state.stats, state.name, still, back = state.scene[CardId.TYPE] == 1f)
    }
}

/** The colour sweep that carries the story forward into each page, as in the mockup. */
private val WipeColour = mapOf(
    CardId.TOP_SONG to Color(0xFFD98A72), CardId.DAY to Color(0xFF4A2E45), CardId.HOURS to Color(0xFFD98A72), CardId.SUN to Color(0xFFF3C27A),
    CardId.MONTHS to Color(0xFFB0525F), CardId.AGE to Color(0xFFEFE6D6), CardId.TYPE to Color(0xFFC9786B),
)

/**
 * The story around its pages: progress on top, tap right (or swipe left) for the next page and the left third for the one
 * before, and the Share row under every page but the first. A touch that starts on a part of a page with taps of its own
 * ([ix]) is left to that part, and the story never consumes a touch, so no page loses a tap or a drag to it.
 */
@Composable
internal fun StoryShell(
    cards: List<CardId>, index: Int, onIndex: (Int) -> Unit,
    onShare: ((CardId) -> Unit)? = null, onSave: ((CardId) -> Unit)? = null, toast: String? = null, preview: ((SongEntity) -> Unit)? = null,
    bottom: Dp = 0.dp, top: Dp = 0.dp, header: @Composable (Color) -> Unit = {}, scene: MutableMap<CardId, Float> = remember { HashMap() },
    card: @Composable (CardId) -> Unit,
) {
    val calm = rememberNoMotion()
    val now by rememberUpdatedState(index)
    val go by rememberUpdatedState(onIndex)
    val chrome = remember(cards, preview) { StoryChrome({ if (now + 1 in cards.indices) go(now + 1) }, preview, scene) }
    // the page on screen trails [index] by the first half of the sweep, which hides the swap
    var shown by remember(cards) { mutableIntStateOf(index) }
    val wipe = remember { Animatable(0f) }
    LaunchedEffect(index, cards) {
        wipe.snapTo(0f)
        if (index > shown && !calm) {
            launch { wipe.animateTo(1f, tween(620, easing = CubicBezierEasing(.65f, 0f, .35f, 1f))) }
            delay(300)
        }
        shown = index
    }
    val id = cards[shown.coerceIn(cards.indices)]
    val pageInk = chrome.ink[id] ?: MaterialTheme.colorScheme.onBackground
    val ink by animateColorAsState(pageInk, if (calm) snap() else tween(500), label = "ink")
    // the page runs under the status and gesture bars, so their icons take the page's ink
    WhiteStatusIcons(white = pageInk.luminance() > .5f, navigation = true)
    var shell by remember { mutableStateOf<LayoutCoordinates?>(null) }
    CompositionLocalProvider(LocalChrome provides chrome) {
        Box(
            Modifier.fillMaxSize().clipToBounds().testTag("tap").onGloballyPositioned { shell = it }.semantics {
                // taps are no use to TalkBack, so the same moves are offered as actions
                stateDescription = "Card ${index + 1} of ${cards.size}"
                customActions = listOfNotNull(
                    if (index + 1 in cards.indices) CustomAccessibilityAction("Next card") { onIndex(index + 1); true } else null,
                    if (index - 1 in cards.indices) CustomAccessibilityAction("Previous card") { onIndex(index - 1); true } else null,
                )
            }.pointerInput(cards) {
                awaitEachGesture {
                    // the final pass, after the page has had the touch; nothing here is consumed
                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Final)
                    val root = shell?.takeIf { it.isAttached }?.localToRoot(down.position)
                    if (root != null && chrome.interactiveAt(root)) return@awaitEachGesture
                    var last = down
                    var upDown = 0f
                    while (true) {
                        last = awaitPointerEvent(PointerEventPass.Final).changes.firstOrNull { it.id == down.id } ?: return@awaitEachGesture
                        upDown = maxOf(upDown, abs(last.position.y - down.position.y))
                        if (!last.pressed) break
                    }
                    if (last.isConsumed) return@awaitEachGesture
                    val dx = last.position.x - down.position.x
                    // a drag up or down (a page scrolling) is no tap
                    if (upDown > 30.dp.toPx() && abs(dx) <= 50.dp.toPx()) return@awaitEachGesture
                    val next = when {
                        abs(dx) > 50.dp.toPx() -> if (dx < 0) now + 1 else now - 1
                        last.position.x < size.width * .3f -> now - 1
                        else -> now + 1
                    }
                    if (next in cards.indices) go(next)
                }
            },
        ) {
            AnimatedContent(
                id, Modifier.fillMaxSize(),
                transitionSpec = {
                    if (calm) EnterTransition.None togetherWith ExitTransition.None
                    else (fadeIn(tween(450, easing = Ease)) + scaleIn(tween(550, easing = Ease), .97f)) togetherWith
                        (fadeOut(tween(450, easing = Ease)) + scaleOut(tween(550, easing = Ease), .97f))
                },
                contentAlignment = Alignment.Center, label = "page",
            ) { page ->
                CompositionLocalProvider(LocalPageInsets provides PageInsets(top + 76.dp, bottom + if (page == CardId.INTRO) 24.dp else 66.dp)) { card(page) }
            }
            Box(Modifier.padding(top = top)) { header(ink) }
            Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = top + 54.dp), Arrangement.spacedBy(4.dp)) {
                cards.indices.forEach { i ->
                    val fill by animateFloatAsState(if (i <= shown) 1f else 0f, if (calm) snap() else tween(500, easing = Ease), label = "segment")
                    Box(
                        Modifier.weight(1f).height(3.dp).testTag("segment").clip(RoundedCornerShape(2.dp)).background(ink.copy(alpha = .25f))
                            .drawBehind { drawRect(ink, size = Size(size.width * fill, size.height)) },
                    )
                }
            }
            val open = onShare != null && id != CardId.INTRO && chrome.waiting[id] != true
            val rowIn by animateFloatAsState(if (open) 1f else 0f, if (calm) snap() else tween(400, easing = Ease), label = "actions")
            if (onShare != null && rowIn > 0f) ShareRow(id, ink, rowIn, open, onShare, onSave, bottom)
            val message by animateFloatAsState(if (toast != null) 1f else 0f, if (calm) snap() else tween(300), label = "toast")
            var lastToast by remember { mutableStateOf("") }
            if (toast != null) lastToast = toast
            if (message > 0f) Text(
                lastToast,
                Modifier.align(Alignment.BottomCenter).padding(bottom = bottom + 58.dp).graphicsLayer { alpha = message; translationY = (1 - message) * 10.dp.toPx() }
                    .background(ink, RoundedCornerShape(50)).padding(horizontal = 16.dp, vertical = 10.dp).semantics { liveRegion = LiveRegionMode.Polite },
                if (ink.luminance() > .5f) Color(0xFF0B0B0C) else Color.White, style = TextStyle(fontFamily = Albert, fontWeight = FontWeight.Bold, fontSize = 14.sp),
            )
            val p = wipe.value
            if (p > 0f && p < 1f) {
                val colour = WipeColour[cards[index.coerceIn(cards.indices)]] ?: MaterialTheme.colorScheme.primary
                Canvas(Modifier.fillMaxSize()) {
                    val left = if (p < .5f) 0f else (p - .5f) * 2 * size.width
                    val right = if (p < .5f) p * 2 * size.width else size.width
                    drawRect(colour, Offset(left, 0f), Size(right - left, size.height))
                }
            }
        }
    }
}

@Composable
private fun BoxScope.ShareRow(id: CardId, ink: Color, shown: Float, open: Boolean, onShare: (CardId) -> Unit, onSave: ((CardId) -> Unit)?, bottom: Dp) {
    // the cream page and the sky take a Share button in their own ink, as in the mockup; the rest take the accent
    val own = id == CardId.AGE || id == CardId.SUN
    val fill = if (own) ink else MaterialTheme.colorScheme.primary
    val label = when { id == CardId.AGE -> Cream; own -> if (ink.luminance() > .5f) Color(0xFF1D1813) else Color.White; else -> MaterialTheme.colorScheme.onPrimary }
    Row(
        Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = bottom + 6.dp)
            .graphicsLayer { alpha = shown; translationY = (1 - shown) * 16.dp.toPx() }.ix(),
        Arrangement.spacedBy(10.dp), Alignment.CenterVertically,
    ) {
        if (onSave != null) Box(
            Modifier.size(48.dp).clip(CircleShape).border(1.5.dp, ink.copy(alpha = .8f), CircleShape)
                .clickable(enabled = open, role = Role.Button, onClickLabel = "Download this page") { onSave(id) },
            Alignment.Center,
        ) { Icon(Icons.SaveDown, "Download this page", Modifier.size(19.dp), ink.copy(alpha = .8f)) }
        Button(
            { onShare(id) }, Modifier.weight(1f).height(48.dp), enabled = open, contentPadding = PaddingValues(horizontal = 16.dp),
            colors = ButtonDefaults.buttonColors(containerColor = fill, contentColor = label, disabledContainerColor = fill, disabledContentColor = label),
        ) {
            Icon(Icons.SendOn, null, Modifier.size(17.dp))
            Spacer(Modifier.width(7.dp))
            Text(if (id == CardId.TYPE) "Share your card" else "Share", style = TextStyle(fontFamily = Albert, fontWeight = FontWeight.ExtraBold, fontSize = 15.sp))
        }
    }
}
