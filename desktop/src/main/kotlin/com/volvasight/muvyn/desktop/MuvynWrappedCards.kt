// The story's eight pages on the desktop, laid out as design/muvynwrapped-desktop is; lines and rules as the phone's ui/muvynwrapped.
package com.volvasight.muvyn.desktop

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.withInfiniteAnimationFrameMillis
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.platform.Font
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.isSpecified
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.volvasight.muvyn.data.TopSong
import com.volvasight.muvyn.data.cleanArtist
import com.volvasight.muvyn.data.db.SongEntity
import com.volvasight.muvyn.data.hourKind
import com.volvasight.muvyn.data.hourName
import com.volvasight.muvyn.data.minutesOf
import com.volvasight.muvyn.data.source.artAt
import com.volvasight.muvyn.data.muvynwrapped.CardId
import com.volvasight.muvyn.data.muvynwrapped.MonthTop
import com.volvasight.muvyn.data.muvynwrapped.ObsessionDay
import com.volvasight.muvyn.data.muvynwrapped.MuvynWrappedStats
import com.volvasight.muvyn.data.muvynwrapped.WrappedPeriod
import com.volvasight.muvyn.data.muvynwrapped.daySpan
import com.volvasight.muvyn.data.muvynwrapped.typeTitle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

internal val StoryEase = CubicBezierEasing(.2f, .8f, .2f, 1f)
private val english = Locale.ENGLISH
private const val TABULAR = "tnum"

/** Bodoni Moda cut at its display size (and its text size, for small type); italic is slanted from the upright, as on the phone. */
internal val Bodoni = FontFamily(Font(resource = "font/bodoni-700.ttf", weight = FontWeight.Bold), Font(resource = "font/bodoni-800.ttf", weight = FontWeight.ExtraBold))
internal val BodoniSmall = FontFamily(Font(resource = "font/bodoni-small-700.ttf", weight = FontWeight.Bold))
internal val Marker = FontFamily(Font(resource = "font/permanentmarker.ttf"))

/** One unit of the 1280 by 800 design in dp: pages keep their shape in a smaller window. */
internal val LocalK = compositionLocalOf { 1f }

@Composable internal fun u(n: Float): Dp = (n * LocalK.current).dp
@Composable internal fun u(n: Int): Dp = u(n.toFloat())

/** The theme a page is drawn for: [black] is the dark theme in pure black. */
internal class Look(val dark: Boolean, val black: Boolean) {
    val base get() = if (!dark) Color(0xFFF4F5F7) else if (black) Color.Black else Color(0xFF0B0B0C)
    val ink get() = if (dark) Color(0xFFF2F3F5) else Color(0xFF15181C)
    val soft get() = if (dark) Color(0xFFA6ADB6) else Color(0xFF525A64)
    fun pick(dark: Long, black: Long, light: Long) = Color(if (!this.dark) light else if (this.black) black else dark)
}
internal val LocalLook = staticCompositionLocalOf { Look(dark = true, black = false) }

/**
 * What the story around a page needs from it, and gives it: the ink for the chrome, whether Share waits for an answer, what a
 * picture should show (the card's side, the sky's hour), Space held on the intro, and the song playing for the Playing tags.
 */
@Stable
internal class StoryChrome(
    val next: () -> Unit = {}, val preview: ((SongEntity) -> Unit)? = null,
    val scene: MutableMap<CardId, Float> = HashMap(),
) {
    val ink = mutableStateMapOf<CardId, Color>()
    val waiting = mutableStateMapOf<CardId, Boolean>()
    var spaceHeld by mutableStateOf(false)
    /** The song playing or about to, by id. */
    var playing by mutableStateOf<String?>(null)
}
internal val LocalChrome = staticCompositionLocalOf { StoryChrome() }

@Composable
private fun Ink(id: CardId, ink: Color, waiting: Boolean = false) {
    val c = LocalChrome.current
    SideEffect { c.ink[id] = ink; c.waiting[id] = waiting }
}

/**
 * [style] made smaller, if need be, so the widest word of [text] fits in [width] pixels on one line, and then, stepping down,
 * so the whole text fits in [height] pixels.
 */
internal fun fitWords(text: AnnotatedString, style: TextStyle, width: Int, measurer: TextMeasurer, height: Int = Int.MAX_VALUE): TextStyle {
    if (width <= 0) return style
    val widest = Regex("""\S+""").findAll(text.text).maxOfOrNull { w ->
        measurer.measure(text.subSequence(w.range.first, w.range.last + 1), style, softWrap = false, maxLines = 1).size.width
    } ?: return style
    // a hair under the exact fit, so rounding never tips the word over
    var fit = if (widest <= width) style else style.scaled(width / widest.toFloat() * .98f)
    var steps = 0
    while (height < Int.MAX_VALUE && steps++ < 12 && measurer.measure(text, fit, constraints = Constraints(maxWidth = width)).size.height > height) fit = fit.scaled(.92f)
    return fit
}

private fun TextStyle.scaled(k: Float) = copy(
    fontSize = fontSize * k,
    lineHeight = if (lineHeight.isSpecified) lineHeight * k else lineHeight,
    letterSpacing = if (letterSpacing.isSpecified) letterSpacing * k else letterSpacing,
)

/** A story headline: it breaks only between words, and shrinks when one word alone is wider than its room or the whole is taller than [maxHeight]. */
@Composable
private fun Headline(text: AnnotatedString, modifier: Modifier = Modifier, color: Color = Color.Unspecified, style: TextStyle, maxHeight: Dp = Dp.Unspecified) {
    val measurer = rememberTextMeasurer()
    val tall = with(LocalDensity.current) { if (maxHeight.isSpecified) maxHeight.roundToPx() else Int.MAX_VALUE }
    BoxWithConstraints(modifier) {
        val room = constraints.maxWidth.takeIf { constraints.hasBoundedWidth } ?: 0
        val fit = remember(text, style, room, tall) { fitWords(text, style, room, measurer, tall) }
        Text(text, color = color, style = fit)
    }
}

@Composable
private fun Headline(text: String, modifier: Modifier = Modifier, color: Color = Color.Unspecified, style: TextStyle) = Headline(AnnotatedString(text), modifier, color, style)

/** The mockup's `.h`: heavy, tight, lines a touch closer than the size. */
@Composable
private fun h(size: Float): TextStyle = (size * LocalK.current).let { s ->
    TextStyle(fontFamily = Albert, fontWeight = FontWeight.ExtraBold, fontSize = s.sp, lineHeight = (s * .98f).sp, letterSpacing = (-.035f * s).sp)
}
private val Cap = TextStyle(fontFamily = Albert, fontSize = 18.sp, lineHeight = 24.sp)
private fun plain(size: Int, line: Int, weight: FontWeight = FontWeight.Normal) = TextStyle(fontFamily = Albert, fontWeight = weight, fontSize = size.sp, lineHeight = line.sp)

/** A CSS radial-gradient(w% h% at x% y%, inner, outer stop%): an ellipse [w] of the width by [h] of the height. */
private fun Modifier.glow(inner: Color, outer: Color, x: Float, y: Float, w: Float, h: Float, stop: Float) = drawBehind {
    drawRect(outer)
    radial(inner, outer.copy(alpha = 0f), x, y, w, h, stop)
}

/** An ellipse fading from [inner] to [outer] at [stop], [w] of the width across and [h] of the height down, centred at [x], [y]. */
private fun DrawScope.radial(inner: Color, outer: Color, x: Float, y: Float, w: Float, h: Float, stop: Float, mid: Pair<Float, Color>? = null) {
    val rx = size.width * w
    val c = Offset(size.width * x, size.height * y)
    val stops = listOfNotNull(0f to inner, mid, stop to outer).toTypedArray()
    scale(1f, size.height * h / rx, c) { drawCircle(Brush.radialGradient(*stops, center = c, radius = rx), rx, c) }
}

/** Fades in and lifts 14 dp as the page comes in, each line 90 ms after the one before. */
@Composable
private fun Modifier.rise(order: Int, calm: Boolean): Modifier {
    val p = remember { Animatable(if (calm) 1f else 0f) }
    LaunchedEffect(p) { p.animateTo(1f, tween(700, order * 90, StoryEase)) }
    return graphicsLayer { alpha = p.value; translationY = (1 - p.value) * 14.dp.toPx() }
}

@Composable
private fun countUp(to: Int, calm: Boolean, delayMs: Int, ms: Int = 800): Int {
    val p = remember(to) { Animatable(if (calm) 1f else 0f) }
    LaunchedEffect(p) { p.animateTo(1f, tween(ms, delayMs) { 1 - (1 - it).pow(3) }) }
    return (to * p.value).roundToInt()
}

private fun isYear(p: WrappedPeriod) = p.label.length == 4 && p.label.all { it.isDigit() }

/** The period as the story names it: "year", "last twelve months", "listening". */
internal fun storySpan(p: WrappedPeriod) = when {
    isYear(p) -> "year"
    p.label == "Last 12 months" -> "last twelve months"
    else -> "listening"
}

/** Before "played back.": "2026,", "Your last 12 months,", "Everything,". */
internal fun introLead(p: WrappedPeriod): String = when {
    isYear(p) -> "${p.label},"
    p.label == "All time" -> "Everything,"
    else -> "Your ${p.label.replaceFirstChar { it.lowercase() }.replace("12 ", "12 ")},"
}

/** Before the hours: "You gave 2026 ", "Twelve months, ", "All told, ". */
internal fun hoursLead(p: WrappedPeriod): String = when {
    isYear(p) -> "You gave ${p.label} "
    p.label == "Last 12 months" -> "Twelve months, "
    p.label == "All time" -> "All told, "
    else -> "${p.label}, "
}

private fun songOfThe(p: WrappedPeriod) = if (isYear(p)) "your song of the year" else "your most played song"
private fun plural(n: Int, word: String) = "${count(n)} $word${if (n == 1) "" else "s"}"

/** "9 hours", "1 hour", "40 minutes". */
internal fun amount(seconds: Long): String {
    val h = (seconds / 3600.0).roundToInt()
    return if (h >= 1) plural(h, "hour") else plural(minutesOf(seconds), "minute")
}

private val WORDS = listOf("zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten", "eleven", "twelve", "thirteen", "fourteen", "fifteen", "sixteen")
private fun word(n: Int) = WORDS.getOrNull(n) ?: count(n)

/** The colour of a song's cover, once it has loaded. */
@Composable
private fun rememberTint(song: SongEntity?): Color? {
    val url = song?.let { it.thumbnailUrl ?: it.thumbPath }
    return produceState<Color?>(null, url) { value = url?.let { Covers.load(artAt(it, false))?.averageTint() } }.value
}

@Composable
private fun Cover(song: SongEntity, modifier: Modifier, shape: androidx.compose.ui.graphics.Shape = RoundedCornerShape(0.dp)) =
    StoryCover(song.thumbnailUrl ?: song.thumbPath, modifier, shape)

/** Every cover a page draws, for a picture that has them in it. */
internal fun pageCovers(s: MuvynWrappedStats, id: CardId): List<SongEntity> = when (id) {
    CardId.TOP_SONG, CardId.TYPE -> listOfNotNull(s.topSong?.song)
    CardId.DAY -> listOfNotNull(s.obsession?.song)
    CardId.HOURS -> s.played.take(Places.size).map { it.song }
    CardId.MONTHS -> s.months.map { it.song }
    else -> emptyList()
}

@Composable
internal fun StoryCard(id: CardId, state: MuvynWrappedState, still: Boolean = false, scene: Map<CardId, Float> = emptyMap()) {
    val calm = still || LocalReduceMotion.current
    val s = state.stats
    key(s.period, calm) {
        when (id) {
            CardId.INTRO -> Intro(s, state.name, still)
            CardId.TOP_SONG -> s.topSong?.let { TopSongPage(s, it, calm, still) }
            CardId.DAY -> s.obsession?.let { Day(it, s, calm, still) }
            CardId.HOURS -> Hours(s, calm, still)
            CardId.SUN -> Sky(s, calm, scene[CardId.SUN])
            CardId.MONTHS -> if (s.months.isNotEmpty()) Months(s, calm)
            // the age can arrive while the page is open; it starts again then, so the age still counts up
            CardId.AGE -> key(s.age.age != null) { Age(s, state.checked, state.unchecked, state.name, calm) }
            CardId.TYPE -> TypeCard(s, state.name, calm, still, back = scene[CardId.TYPE] == 1f)
        }
    }
}

// 1 INTRO: words on the left, the sun on the right

/** "Hi Ali. Let's unpack your year." */
internal fun greeting(name: String, p: WrappedPeriod) = (if (name.isEmpty()) "" else "Hi $name. ") + "Let's unpack your ${if (p.label == "All time") "listening" else "year"}."

/**
 * The intro's sun: a dark disc ringed by rays, one per five minutes, midnight at the top going clockwise, each as long as the
 * listening at that time of day.
 */
internal fun DrawScope.sunRays(hours: List<Long>, c: Offset, r: Float, grow: Float, color: Color, alpha: Float, line: Float) {
    val max = (hours.maxOrNull() ?: 0L).coerceAtLeast(1L).toFloat()
    drawCircle(Brush.radialGradient(.25f to color.copy(alpha = .33f), 1f to color.copy(alpha = 0f), center = c, radius = r * 2.4f), r * 2.4f, c, alpha)
    var seed = 7
    val n = 288
    for (i in 0 until n) {
        val hf = i * 24f / n
        val hr = hf.toInt()
        val f = hf - hr
        val v = if (hours.size < 24) 0f else (hours[hr] * (1 - f) + hours[(hr + 1) % 24] * f) / max
        seed = (seed * 9301 + 49297) % 233280
        val len = r * (.12f + 1.15f * v * (.55f + .45f * seed / 233280f)) * grow
        val a = (-PI / 2 + i * 2 * PI / n).toFloat()
        val d = Offset(cos(a), sin(a))
        drawLine(color, c + d * r, c + d * (r + len), line, StrokeCap.Round, alpha = alpha * .9f)
    }
    drawCircle(Brush.radialGradient(listOf(Color(0xFF5A3A28), Color(0xFF241710)), center = c - Offset(0f, r * .3f), radius = r * 1.2f), r, c, alpha)
}

@Composable
private fun Intro(s: MuvynWrappedStats, name: String, still: Boolean) {
    val calm = still || LocalReduceMotion.current
    val l = LocalLook.current
    val accent = Palette.accent
    Ink(CardId.INTRO, l.ink)
    val chrome = LocalChrome.current
    var pressed by remember { mutableStateOf(false) }
    val holding by rememberUpdatedState(!still && (pressed || chrome.spaceHeld))
    var hold by remember { mutableFloatStateOf(0f) }
    // fills in 1.1 s of holding and drains in 0.6 s when let go; a full sun starts the story
    LaunchedEffect(holding) {
        if (still || (!holding && hold == 0f)) return@LaunchedEffect
        var last = withInfiniteAnimationFrameMillis { it }
        while (holding || hold > 0f) withInfiniteAnimationFrameMillis { now ->
            val dt = minOf(50L, now - last); last = now
            hold = (hold + if (holding) dt / 1100f else -dt / 600f).coerceIn(0f, 1f)
            if (hold >= 1f) { pressed = false; chrome.spaceHeld = false; hold = 0f; chrome.next() }
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize().background(l.base)) {
        val height = maxHeight
        // the mockup's 1280-wide layout, centred in a wider window instead of hugging the left
        val shift = ((maxWidth - u(1280)) / 2).coerceAtLeast(0.dp)
        Column(Modifier.align(Alignment.CenterStart).padding(start = shift + u(112))) {
            Row(Modifier.rise(0, calm), Arrangement.spacedBy(9.dp), Alignment.CenterVertically) {
                Canvas(Modifier.size(18.dp, 16.dp)) {
                    val w = 3.4.dp.toPx()
                    listOf(0f to 6f, 7f to 0f, 14f to 4f).forEach { (x, y) ->
                        drawRoundRect(accent, Offset(x.dp.toPx(), y.dp.toPx()), Size(w, size.height - y.dp.toPx()), CornerRadius(w / 2))
                    }
                }
                Text("MUVYN", color = l.ink, style = plain(18, 22, FontWeight.Bold))
            }
            Text(greeting(name, s.period), Modifier.padding(top = u(44)).rise(1, calm), l.soft, style = Cap)
            Text(
                buildAnnotatedString { append(introLead(s.period)); append("\nplayed\n"); withStyle(SpanStyle(color = accent)) { append("back.") } },
                Modifier.padding(top = u(10)).rise(2, calm), l.ink, style = h(136f),
            )
        }
        val hover = remember { MutableInteractionSource() }
        val hovered by hover.collectIsHoveredAsState()
        val grow by animateFloatAsState(if (hovered && !calm) 1.03f else 1f, tween(300, easing = StoryEase), label = "sun")
        Box(
            // not clipped: the sun's glow fades out past this square
            Modifier.offset(shift + u(865) - u(260), height * .52f - u(260)).size(u(520))
                .hoverable(hover).pointerHoverIcon(PointerIcon.Hand)
                .semantics { contentDescription = "Hold the sun to start"; onClick { chrome.next(); true } }
                .pointerInput(Unit) {
                    awaitEachGesture {
                        awaitFirstDown().consume()
                        pressed = true
                        waitForUpOrCancellation()?.consume()
                        pressed = false
                    }
                },
            Alignment.Center,
        ) {
            Canvas(Modifier.fillMaxSize().graphicsLayer { scaleX = grow; scaleY = grow }) {
                // drawn on the mockup's 340 unit square
                val k = size.width / 340f
                sunRays(s.hours, center, 100 * k * (1 + hold * .1f), .55f + hold * .75f, accent, .8f + hold * .2f, 1.6f * k)
                if (hold > 0f) {
                    val ring = 90 * k
                    drawArc(Color.White, -90f, hold * 360f, false, center - Offset(ring, ring), Size(ring * 2, ring * 2), style = Stroke(3 * k, cap = StrokeCap.Round))
                }
            }
            Text(
                if (hold <= 0f) "Hold the sun to start" else if (hold < 1f) "Keep holding" else "Here we go",
                color = Color.White, textAlign = TextAlign.Center, style = plain(18, 24, FontWeight.ExtraBold),
            )
        }
    }
}

// 2 TOP_SONG: the question on top, four covers across

/** The top song among up to three runners-up, in an order that stays the same for a period. */
internal fun picks(s: MuvynWrappedStats): List<TopSong> {
    val top = s.topSong ?: return emptyList()
    return (s.played.filter { it.song.id != top.song.id }.take(3) + top).shuffled(Random(s.period.label.hashCode()))
}

/** The cheeky line for a wrong pick, the [n]th runner-up (0 based); it names the month the song ran, when it ran one. */
internal fun wrongLine(s: MuvynWrappedStats, pick: TopSong, n: Int): String {
    val month = s.months.firstOrNull { it.song.id == pick.song.id }?.month?.month?.getDisplayName(java.time.format.TextStyle.FULL, english)
    return when (n % 3) {
        0 -> month?.let { "That one ran $it. Close, but no." } ?: "Close, but no."
        1 -> month?.let { "$it called. It wants its song back." } ?: "Not the one."
        else -> month?.let { "Big in $it. Not the one." } ?: "Good guess. Not this one."
    }
}

/** "More than one a day." for [plays] over [days]. */
internal fun pace(plays: Int, days: Int): String = when {
    plays > days -> "More than one a day."
    (days.toFloat() / plays).roundToInt() <= 1 -> "One a day."
    else -> "About one every ${(days.toFloat() / plays).roundToInt()} days."
}

@Composable
private fun TopSongPage(s: MuvynWrappedStats, top: TopSong, calm: Boolean, still: Boolean) {
    val l = LocalLook.current
    var won by remember { mutableStateOf(still) }
    Ink(CardId.TOP_SONG, l.ink, waiting = !won)
    val inner = l.pick(0xFF4A2530, 0xFF3A1C25, 0xFFF2D3CB)
    val outer = l.pick(0xFF170F12, 0xFF000000, 0xFFF7EFEC)
    Box(Modifier.fillMaxSize().glow(inner, outer, .3f, 0f, 1.2f, .7f, .7f)) {
        if (!won) Column(Modifier.fillMaxSize().padding(start = u(112), end = u(112), top = u(128), bottom = u(90))) {
            val options = remember(s) { picks(s) }
            val wrong = remember { mutableStateListOf<String>() }
            var verdict by remember { mutableStateOf("") }
            Text("One song ran your ${storySpan(s.period)}.", Modifier.rise(0, calm), l.soft, style = Cap)
            Headline("Which one was it?", Modifier.padding(top = 8.dp).rise(1, calm), l.ink, style = h(92f))
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), Alignment.BottomStart) {
                val gap = u(28)
                val column = (maxWidth - gap * 3) / 4
                // on a short window the covers shrink so two lines of title and the artist still fit under them
                val tile = minOf(column, maxHeight - 76.dp).coerceAtLeast(56.dp)
                Row(Modifier.rise(2, calm), Arrangement.spacedBy(gap)) {
                    options.forEach { o ->
                        Pick(o, column, tile, o.song.id in wrong, calm) {
                            if (o.song.id == top.song.id) won = true
                            else { wrong += o.song.id; verdict = wrongLine(s, o, s.played.indexOfFirst { it.song.id == o.song.id }.coerceAtLeast(1) - 1) }
                        }
                    }
                }
            }
            Text(verdict, Modifier.padding(top = u(22)).heightIn(min = 24.dp), l.ink, style = Cap)
        } else Reveal(s, top, calm, still)
    }
}

@Composable
private fun Pick(o: TopSong, width: Dp, tile: Dp, no: Boolean, calm: Boolean, onPick: () -> Unit) {
    val l = LocalLook.current
    val src = remember { MutableInteractionSource() }
    val hovered by src.collectIsHoveredAsState()
    val pressed by src.collectIsPressedAsState()
    val fade by animateFloatAsState(if (no) .28f else 1f, if (calm) snap() else tween(400), label = "pick")
    val up by animateFloatAsState(if (hovered && !no) 1f else 0f, if (calm) snap() else tween(350, easing = StoryEase), label = "up")
    val shake = remember { Animatable(1f) }
    val scope = rememberCoroutineScope()
    val shape = RoundedCornerShape(18.dp)
    Column(
        Modifier.width(width).graphicsLayer {
            val t = shake.value
            // -6, 6, -3, 0 dp, a quarter of the 0.4 s each
            val x = when { t < .25f -> -6 * t / .25f; t < .5f -> -6 + 12 * (t - .25f) / .25f; t < .75f -> 6 - 9 * (t - .5f) / .25f; else -> -3 + 3 * (t - .75f) / .25f }
            translationX = x * density; alpha = fade
        }.press(src, enabled = !no, role = Role.Button, tint = false, shape = shape) {
            onPick()
            if (!calm) scope.launch { shake.snapTo(0f); shake.animateTo(1f, tween(400, easing = LinearEasing)) }
        },
    ) {
        val k = if (pressed) .97f else 1f
        Cover(
            o.song,
            Modifier.size(tile).graphicsLayer { translationY = -6.dp.toPx() * up; scaleX = k; scaleY = k }
                .shadow(22.dp * up, shape, ambientColor = Color.Black, spotColor = Color.Black),
            shape,
        )
        Text(o.song.title, Modifier.padding(top = 12.dp), l.ink, maxLines = 2, overflow = TextOverflow.Ellipsis, style = plain(17, 22, FontWeight.Bold))
        Text(cleanArtist(o.song.artist), Modifier.padding(top = 2.dp), l.soft, maxLines = 1, overflow = TextOverflow.Ellipsis, style = plain(14, 18))
    }
}

@Composable
private fun Reveal(s: MuvynWrappedStats, top: TopSong, calm: Boolean, still: Boolean) {
    val l = LocalLook.current
    val accent = Palette.accent
    val chrome = LocalChrome.current
    val playing = chrome.playing == top.song.id
    val grow = remember { Animatable(if (calm) 1f else 0f) }
    LaunchedEffect(grow) { grow.animateTo(1f, tween(600, easing = StoryEase)) }
    val shape = RoundedCornerShape(26.dp)
    val side = u(576)
    val preview = chrome.preview?.takeIf { !still }
    val src = remember { MutableInteractionSource() }
    val hovered by src.collectIsHoveredAsState()
    Box(
        Modifier.offset(u(112), u(112)).size(side)
            .graphicsLayer { val k = (.92f + .08f * grow.value) * (if (hovered) 1.01f else 1f); scaleX = k; scaleY = k; alpha = grow.value }
            .shadow(36.dp, shape, ambientColor = Color(0xFF2E1A26), spotColor = Color(0xFF2E1A26))
            .then(if (preview == null) Modifier else Modifier.press(src, role = Role.Button, tint = false, shape = shape) { preview(top.song) }),
    ) {
        Cover(top.song, Modifier.fillMaxSize(), shape)
        if (preview != null) {
            if (playing && !calm) {
                val p by rememberInfiniteTransition().animateFloat(0f, 1f, infiniteRepeatable(tween(14_000, easing = LinearEasing), RepeatMode.Restart))
                Box(
                    Modifier.align(Alignment.BottomStart).padding(start = 20.dp, end = 96.dp, bottom = 48.dp).fillMaxWidth().height(4.dp)
                        .clip(RoundedCornerShape(2.dp)).background(Color.White.copy(alpha = .3f)).drawBehind { drawRect(Color.White, size = Size(size.width * p, size.height)) },
                )
            }
            Box(
                Modifier.align(Alignment.BottomEnd).padding(20.dp).size(60.dp).graphicsLayer { val k = if (hovered) 1.06f else 1f; scaleX = k; scaleY = k }
                    .background(Color.White.copy(alpha = .92f), CircleShape),
                Alignment.Center,
            ) {
                Icon(if (playing) Icons.Pause else Icons.Play, if (playing) "Pause ${top.song.title}" else "Play a preview of ${top.song.title}", Modifier.size(24.dp), Color(0xFF2E1A26))
            }
        }
    }
    Column(Modifier.fillMaxWidth().padding(start = u(752), end = u(112), top = u(112)).height(side)) {
        Headline("You couldn't leave this one alone.", color = l.ink, style = h(68f))
        Spacer(Modifier.weight(1f))
        Text(top.song.title, color = l.ink, maxLines = 2, overflow = TextOverflow.Ellipsis, style = TextStyle(fontFamily = Albert, fontWeight = FontWeight.ExtraBold, fontSize = (34 * LocalK.current).sp, lineHeight = (34 * 1.08f * LocalK.current).sp, letterSpacing = (-.02).em))
        Text(cleanArtist(top.song.artist), color = l.soft, maxLines = 1, overflow = TextOverflow.Ellipsis, style = Cap)
        val days = (s.topSongSince?.let { ChronoUnit.DAYS.between(it, s.period.to).toInt() + 1 } ?: s.daySeconds.size).coerceAtLeast(1)
        Text(
            buildAnnotatedString {
                append("${plural(top.plays, "play")} in ${plural(days, "day")}. ")
                withStyle(SpanStyle(color = accent, fontWeight = FontWeight.Bold)) { append(pace(top.plays, days)) }
            },
            Modifier.padding(top = 18.dp), l.ink, style = plain(18, 25),
        )
    }
}

// 3 DAY: the words on the left, the cover the window's height on the right

/** A title the way you'd say it: "So Easy (To Fall In Love)" is "So Easy". */
internal fun plainTitle(t: String): String = t.replace(Regex("""\s*[(\[].*$"""), "").substringBefore(" - ").trim().ifEmpty { t }

/** "You played it 16 times that day." */
internal fun dayTimes(n: Int) = "You played it ${when (n) { 1 -> "once"; 2 -> "twice"; else -> "${count(n)} times" }} that day."

/** The day's cover: a square this many units on a side, from the window's bottom right. */
internal const val DAY_COVER = 716f

@Composable
private fun Day(day: ObsessionDay, s: MuvynWrappedStats, calm: Boolean, still: Boolean) {
    val l = LocalLook.current
    val accent = Palette.accent
    val chrome = LocalChrome.current
    Ink(CardId.DAY, l.ink)
    val years = s.start.year != s.period.to.year
    val light = if (l.dark) Color(0xFF1F2148).copy(alpha = .45f) else Color(0xFF6FB0EA).copy(alpha = .25f)
    BoxWithConstraints(Modifier.fillMaxSize().background(l.base).drawBehind { radial(light, light.copy(alpha = 0f), .3f, .6f, .6f, .75f, .72f) }) {
        val side = u(DAY_COVER)
        val room = maxHeight
        Column(Modifier.padding(start = u(112), top = u(140), bottom = u(96)).width((maxWidth - u(886)).coerceAtLeast(160.dp)).fillMaxHeight()) {
            Headline(
                buildAnnotatedString {
                    append(day.date.format(DateTimeFormatter.ofPattern(if (years) "d MMMM yyyy" else "d MMMM", english)) + " was your ")
                    withStyle(SpanStyle(color = accent)) { append(plainTitle(day.song.title)) }
                    append(" day.")
                },
                Modifier.rise(0, calm), l.ink, style = h(64f), maxHeight = (room - u(140) - u(96) - 160.dp).coerceAtLeast(80.dp),
            )
            Text(dayTimes(day.plays), Modifier.padding(top = 14.dp).rise(1, calm), l.soft, style = plain(20, 28))
            Spacer(Modifier.weight(1f))
            Text(daySpan(day.startHours), Modifier.widthIn(max = 380.dp), l.ink, style = plain(18, 25))
        }
        val playing = chrome.playing == day.song.id
        val preview = chrome.preview?.takeIf { !still }
        val src = remember { MutableInteractionSource() }
        val hovered by src.collectIsHoveredAsState()
        val zoom by animateFloatAsState(if (hovered) 1.02f else 1f, tween(500, easing = StoryEase), label = "zoom")
        val shape = RoundedCornerShape(topStart = 22.dp)
        Box(
            Modifier.align(Alignment.BottomEnd).size(side).rise(2, calm).shadow(40.dp, shape, ambientColor = Color.Black, spotColor = Color.Black).clip(shape)
                .then(if (preview == null) Modifier else Modifier.press(src, role = Role.Button, tint = false, shape = shape) { preview(day.song) })
                .semantics { contentDescription = if (playing) "Pause ${day.song.title}" else "Play ${day.song.title}" },
        ) {
            Cover(day.song, Modifier.fillMaxSize().graphicsLayer { scaleX = zoom; scaleY = zoom })
            Box(
                Modifier.fillMaxSize().graphicsLayer { alpha = if (hovered) .8f else 1f }
                    .background(Brush.verticalGradient(0f to Color(0x59000000), .25f to Color.Transparent, .5f to Color.Transparent, 1f to Color(0xB3000000))),
            )
            if (playing && preview != null) PlayingTag(calm, Modifier.padding(start = 22.dp, top = 20.dp))
            Row(Modifier.align(Alignment.BottomStart).padding(start = 24.dp, bottom = 26.dp), Arrangement.spacedBy(10.dp)) {
                val big = 150 * LocalK.current
                Text(
                    count(day.plays), Modifier.alignByBaseline(), accent,
                    style = TextStyle(fontFamily = Albert, fontWeight = FontWeight.ExtraBold, fontSize = big.sp, lineHeight = (big * .86f).sp, letterSpacing = (-.05f * big).sp, fontFeatureSettings = TABULAR),
                )
                Text(if (day.plays == 1) "play" else "plays", Modifier.alignByBaseline(), Color.White, style = plain(18, 24, FontWeight.Bold))
            }
        }
    }
}

/** "Playing" with three dancing bars, on a cover whose song plays. */
@Composable
private fun PlayingTag(calm: Boolean, modifier: Modifier = Modifier) {
    val accent = Palette.accent
    val t = if (calm) null else rememberInfiniteTransition()
    val beat = t?.animateFloat(1f, .35f, infiniteRepeatable(tween(1000), RepeatMode.Reverse))
    Row(
        modifier.clip(RoundedCornerShape(50)).background(Color.Black.copy(alpha = .6f)).padding(start = 8.dp, end = 10.dp, top = 5.dp, bottom = 5.dp),
        Arrangement.spacedBy(6.dp), Alignment.CenterVertically,
    ) {
        Canvas(Modifier.size(11.5.dp, 11.dp)) {
            val b = beat?.value ?: 1f
            // each bar on its own phase, as the mockup's delays do
            listOf(.5f to 0f, 1f to .4f, .7f to .7f).forEachIndexed { i, (k, phase) ->
                val s = if (beat == null) 1f else (b + phase).let { if (it > 1f) 2f - it else it }.coerceIn(.35f, 1f)
                val h = size.height * k * s
                drawRoundRect(accent, Offset(i * 4.5.dp.toPx(), size.height - h), Size(2.5.dp.toPx(), h), CornerRadius(1.dp.toPx()))
            }
        }
        Text("Playing", color = Color.White, style = plain(12, 16, FontWeight.Bold))
    }
}

// 4 HOURS: the nine most played, spread across the window at their depths

/** Centre x and y on a 1200 by 470 stage, side, turn in degrees, and depth (nearer is more). */
internal class Place(val x: Float, val y: Float, val side: Float, val turn: Float, val z: Float)

internal val Places = listOf(
    Place(600f, 250f, 250f, 0f, 60f), Place(380f, 150f, 170f, -3f, 20f), Place(830f, 160f, 170f, 3f, 0f), Place(200f, 320f, 150f, 2f, -30f),
    Place(1010f, 320f, 150f, -2f, -60f), Place(90f, 130f, 125f, 4f, -90f), Place(1110f, 120f, 125f, -4f, -120f), Place(420f, 390f, 135f, 1f, -150f),
    Place(790f, 395f, 135f, -1f, -180f),
)

/** "Your nine most played. Click one." */
internal fun stackHint(n: Int) = if (n == 1) "Your most played. Click it." else "Your ${word(n)} most played. Click one."

private fun playsText(n: Int) = when (n) { 1 -> "played once"; 2 -> "played twice"; else -> "${count(n)} plays" }

/** How much bigger a layer at depth [z] looks to a camera 700 units away. */
private fun nearness(z: Float) = (700f / (700f - z)).coerceIn(.3f, 3f)

private val FoilColours = listOf(Color(0xFFFFD9B8), Color(0xFFB9E3FF), Color(0xFFFFE6F0), Color(0xFFD9FFE9), Color(0xFFFFD9B8))

@Composable
private fun Hours(s: MuvynWrappedStats, calm: Boolean, still: Boolean) {
    val l = LocalLook.current
    val accent = Palette.accent
    val chrome = LocalChrome.current
    Ink(CardId.HOURS, l.ink)
    val songs = remember(s) { s.played.take(Places.size) }
    var picked by remember { mutableStateOf<Int?>(null) }
    // the page takes its colour from the top song's cover
    val tint = rememberTint(s.topSong?.song)
    val tone = tint?.let { if (l.dark) lerp(it, Color.Black, .45f) else lerp(it, Color.White, .55f) } ?: if (l.dark) Color(0xFF3A2622) else Color(0xFFF1DDD6)
    val toneNow by animateColorAsState(tone, if (calm) snap() else tween(1200), label = "tone")
    var drift by remember { mutableStateOf(Offset.Zero) }
    if (!calm) LaunchedEffect(Unit) { while (true) withInfiniteAnimationFrameMillis { t -> drift = Offset(sin(t / 3400f), cos(t / 4300f)) } }
    val enter = remember { Animatable(if (calm) 1f else 0f) }
    val total = 300 + 9 * 90 + 450f
    LaunchedEffect(enter) { enter.animateTo(1f, tween(total.toInt(), easing = LinearEasing)) }
    Box(Modifier.fillMaxSize().background(l.base).drawBehind { radial(toneNow, toneNow.copy(alpha = 0f), .5f, .62f, .75f, .7f, .75f) }) {
        Column(Modifier.padding(start = u(112), top = u(112))) {
            Text("All of it, together.", Modifier.rise(0, calm), l.soft, style = Cap)
            Text(
                buildAnnotatedString { append(hoursLead(s.period)); withStyle(SpanStyle(color = accent)) { append("${amount(s.seconds)}.") } },
                Modifier.padding(top = 8.dp).rise(1, calm), l.ink, style = h(72f),
            )
        }
        val k = LocalK.current
        Box(Modifier.align(Alignment.TopCenter).padding(top = u(230)).size(u(1200), u(440))) {
            songs.forEachIndexed { i, t ->
                key(t.song.id) {
                    val at = Places[i]
                    val lift = i == picked
                    val lifted by animateFloatAsState(if (lift) 1f else 0f, if (calm) snap() else tween(450, easing = StoryEase), label = "lift")
                    val src = remember { MutableInteractionSource() }
                    val hovered by src.collectIsHoveredAsState()
                    val near by animateFloatAsState(if (hovered) 0f else 1f, tween(350), label = "far")
                    val farAlpha = (1f - maxOf(.45f, 1f + at.z / 700f)) * (1f - lifted) * near
                    val shape = RoundedCornerShape(10.dp)
                    val start = (8 - i) * 90 + 300
                    Box(
                        Modifier.offset(u(at.x - at.side / 2), u(at.y * .936f - at.side / 2)).size(u(at.side))
                            // the lifted one on top, and the one easing back above the rest until it has landed
                            .zIndex(at.z + 1000f * lifted + if (lift) 2000f else 0f)
                            .graphicsLayer {
                                val p = ((enter.value * total - start) / 450f).coerceIn(0f, 1f)
                                val z = at.z + 70f * lifted
                                val sc = nearness(z) * (1f + .08f * lifted)
                                // the float moves the far covers more than the near ones, so they slide past each other
                                translationX = (-drift.x * z * .08f * k).dp.toPx()
                                translationY = (-drift.y * z * .05f * k).dp.toPx()
                                scaleX = sc; scaleY = sc
                                rotationZ = at.turn * (1f - lifted)
                                alpha = p
                                shadowElevation = (10.dp + 14.dp * maxOf(lifted, if (hovered) .5f else 0f)).toPx(); this.shape = shape; clip = true
                                compositingStrategy = CompositingStrategy.Offscreen
                            }
                            .then(if (lift) Modifier.border(3.dp, l.ink, shape) else Modifier)
                            .press(src, role = Role.Button, tint = false, shape = shape) {
                                if (picked != i) { picked = i; if (chrome.playing != t.song.id) chrome.preview?.invoke(t.song) }
                                else chrome.preview?.invoke(t.song)
                            }
                            .semantics { contentDescription = t.song.title; if (lift) stateDescription = "Picked" },
                    ) {
                        Cover(
                            t.song,
                            Modifier.fillMaxSize().drawWithContent {
                                drawContent()
                                // the foil, as on the type card: a rainbow sheen that drifts with the float
                                val dir = Offset(.906f, .423f)
                                val shift = Offset(drift.x * size.width * .6f, drift.y * size.height * .6f)
                                drawRect(Brush.linearGradient(FoilColours, start = shift, end = shift + dir * size.maxDimension * 1.2f, tileMode = TileMode.Repeated), alpha = .35f, blendMode = BlendMode.Overlay)
                                drawRect(Color.Black, alpha = farAlpha)
                            },
                        )
                        if (lift && !still && chrome.playing == t.song.id) PlayingTag(calm, Modifier.align(Alignment.BottomStart).padding(10.dp))
                    }
                }
            }
        }
        val line = picked?.let { songs.getOrNull(it) }
        Text(
            if (line == null) AnnotatedString(stackHint(songs.size))
            else buildAnnotatedString {
                withStyle(SpanStyle(color = l.ink, fontWeight = FontWeight.Bold)) { append(line.song.title) }
                append(" · ${cleanArtist(line.song.artist)} · ")
                append(if (picked == 0) "${count(line.plays)} plays, ${songOfThe(s.period)}" else playsText(line.plays))
            },
            Modifier.align(Alignment.BottomStart).padding(start = u(112), end = 320.dp, bottom = u(84)).heightIn(min = 25.dp),
            l.soft, maxLines = 2, overflow = TextOverflow.Ellipsis, style = plain(18, 25),
        )
    }
}

// 5 SUN: the sky across the window

private val SkyKeys = listOf(
    0f to (0xFF070B1E to 0xFF1C2446), 4.5f to (0xFF141A3A to 0xFF3A3358), 6f to (0xFF41456E to 0xFFF0A37A),
    7.5f to (0xFF8FB7E3 to 0xFFF6D6B0), 11f to (0xFF6FB0EA to 0xFFD6EBF8), 14f to (0xFFE9A55A to 0xFFF8DCA6),
    17f to (0xFFD9774F to 0xFFF5C07F), 18.5f to (0xFF7A4058 to 0xFFE58B62), 20f to (0xFF1F2148 to 0xFF4A3550),
    22f to (0xFF0B0F28 to 0xFF1E2447), 24f to (0xFF070B1E to 0xFF1C2446),
)

/** The sky's top and bottom colour at hour [h] (0 to 24). */
internal fun skyAt(h: Float): Pair<Color, Color> {
    val i = SkyKeys.indexOfFirst { it.first > h }.let { if (it < 0) SkyKeys.lastIndex else it }.coerceAtLeast(1)
    val (a, ac) = SkyKeys[i - 1]
    val (b, bc) = SkyKeys[i]
    val t = ((h - a) / (b - a)).coerceIn(0f, 1f)
    return lerp(Color(ac.first), Color(bc.first), t) to lerp(Color(ac.second), Color(bc.second), t)
}

/** Dark ink in the bright hours, light ink at night. */
internal fun skyInk(h: Float) = if (h >= 7.2f && h < 18.3f) Color(0xFF1D1813) else Color(0xFFF2F3F5)

private fun isDay(h: Float) = h >= 6f && h < 18.5f
private fun mood(h: Int) = when { h < 5 -> "the small hours"; h < 9 -> "early morning"; h < 12 -> "the morning"; h < 18 -> "the afternoon"; h < 21 -> "the evening"; else -> "late at night" }

/** "25 minutes", "about an hour", "about 5 hours". */
internal fun aboutTime(minutes: Int) = when {
    minutes < 50 -> "${(minutes / 5f).roundToInt() * 5} minutes"
    minutes < 90 -> "about an hour"
    else -> "about ${(minutes / 60f).roundToInt()} hours"
}

private fun thisSpan(p: WrappedPeriod) = when { isYear(p) -> "this year"; p.label == "Last 12 months" -> "in twelve months"; else -> "in all" }

/** The line under the sky with the sun at hour [hr]. */
internal fun skyLine(s: MuvynWrappedStats, hr: Int, peak: Int): String {
    val minutes = minutesOf(s.hours[hr])
    return if (hr == peak) "${hourName(hr)} is your hour. ${aboutTime(minutes).replaceFirstChar { it.uppercase() }} of music landed right there."
    else "${hourName(hr)}, ${mood(hr)}: ${aboutTime(minutes)} of music ${thisSpan(s.period)}."
}

/** "an afternoon", "a morning": the part of the day of the busiest hour. */
internal fun personWord(peak: Int) = hourKind(peak).lowercase().let { (if (it[0] in "aeiou") "an" else "a") to it }

/** Where the sun (or the moon, at night) is at hour [h] in a [w] by [ht] sky: across the width, from the horizon up to under the words. */
internal fun skyArc(h: Float, w: Float, ht: Float): Offset {
    val t = if (isDay(h)) (h - 6) / 12.5f else ((h - 18.5f + 24) % 24) / 11.5f
    val pad = w * .07f
    val low = ht * .76f
    val high = ht * .45f
    return Offset(pad + (w - 2 * pad) * t, low - (low - high) * sin(PI.toFloat() * t))
}

/** How much the clouds show at hour [h]: in after sunrise, out before sunset, as the stars do the other way. */
internal fun cloudsAt(h: Float) = minOf((h - 6f) / 1.5f, (18.5f - h) / 1.5f).coerceIn(0f, 1f)

/** The sky's sun: a warm white core fading softly into a warm bloom, with a faint wide glow; oranger near sunrise and sunset. */
private fun DrawScope.glowSun(c: Offset, r: Float, hour: Float) {
    val low = (abs(hour - 12f) / 6f).coerceIn(0f, 1f).pow(2)
    val core = lerp(Color(0xFFFFFBF2), Color(0xFFFFE2B8), low)
    val bloom = lerp(Color(0xFFFFE9C4), Color(0xFFFF9E57), low)
    drawCircle(Brush.radialGradient(0f to bloom.copy(alpha = .22f), .5f to bloom.copy(alpha = .07f), 1f to Color.Transparent, center = c, radius = r * 7f), r * 7f, c)
    drawCircle(Brush.radialGradient(0f to bloom.copy(alpha = .75f), .35f to bloom.copy(alpha = .35f), 1f to Color.Transparent, center = c, radius = r * 3f), r * 3f, c)
    drawCircle(Brush.radialGradient(0f to Color.White, .55f to core, .8f to core.copy(alpha = .85f), 1f to core.copy(alpha = 0f), center = c, radius = r * 1.25f), r * 1.25f, c)
}

/** top %, left %, width and height in units, drift in units, seconds each way. */
private val Clouds = listOf(
    floatArrayOf(14f, 60f, 260f, 40f, -110f, 90f), floatArrayOf(31f, 50f, 180f, 30f, 80f, 75f),
    floatArrayOf(33f, 80f, 150f, 26f, -70f, 62f), floatArrayOf(47f, 8f, 210f, 32f, 90f, 84f),
)

@Composable
private fun Sky(s: MuvynWrappedStats, calm: Boolean, hour: Float?) {
    val peak = s.hours.indices.maxByOrNull { s.hours[it] } ?: 0
    var hf by remember { mutableFloatStateOf(hour ?: if (calm) peak.toFloat() else 9f) }
    // an hour every 0.9 s, resting 2.6 s each time it reaches the busiest hour
    if (!calm && hour == null) LaunchedEffect(Unit) {
        var last = withInfiniteAnimationFrameMillis { it }
        var pauseTill = 0L
        while (true) withInfiniteAnimationFrameMillis { now ->
            val dt = minOf(50L, now - last); last = now
            if (now > pauseTill) {
                val next = peak + 24 * (floor((hf - peak) / 24f) + 1)
                hf += dt / 900f
                if (hf >= next) { hf = next; pauseTill = now + 2600 }
            }
        }
    }
    val at = ((hf % 24) + 24) % 24
    val scene = LocalChrome.current.scene
    SideEffect { scene[CardId.SUN] = at }
    val (top, bottom) = skyAt(at)
    val ink = skyInk(at)
    Ink(CardId.SUN, ink)
    val starsOn by animateFloatAsState(if (isDay(at)) 0f else 1f, if (calm) snap() else tween(1000), label = "stars")
    val (article, kind) = personWord(peak)
    val k = LocalK.current
    BoxWithConstraints(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(top, bottom))).semantics { contentDescription = "The sun across your day"; stateDescription = hourName(at.toInt()) }) {
        val density = LocalDensity.current
        val w = with(density) { maxWidth.toPx() }
        val ht = with(density) { maxHeight.toPx() }
        val sun = skyArc(at, w, ht)
        val mark = skyArc(peak.toFloat(), w, ht)
        Canvas(Modifier.fillMaxSize()) {
            if (starsOn > 0f) {
                var seed = 3
                fun rnd(): Float { seed = (seed * 9301 + 49297) % 233280; return seed / 233280f }
                repeat(110) {
                    val x = rnd() * size.width; val y = rnd() * 600f / 800f * size.height; val r = (rnd() * 1.3f + .3f).dp.toPx(); val a = .3f + rnd() * .6f
                    drawCircle(Color.White, r, Offset(x, y), alpha = a * starsOn)
                }
            }
        }
        val clouds = cloudsAt(at)
        if (clouds > 0f) Clouds.forEach { c ->
            val dx = if (calm) 0f else rememberInfiniteTransition().animateFloat(0f, 1f, infiniteRepeatable(tween((c[5] * 1000).toInt(), easing = CubicBezierEasing(.42f, 0f, .58f, 1f)), RepeatMode.Reverse)).value
            Cloud(Modifier.offset(maxWidth * (c[1] / 100f) + u(c[4] * dx), maxHeight * (c[0] / 100f)).size(u(c[2]), u(c[3])).graphicsLayer { alpha = .5f * clouds })
        }
        Canvas(Modifier.fillMaxSize()) {
            drawRect(ink.copy(alpha = .2f), Offset(0f, size.height * .8f), Size(size.width, 1.dp.toPx()))
            drawCircle(ink.copy(alpha = .55f), 4.dp.toPx(), mark, style = Stroke(2.dp.toPx()))
            if (isDay(at)) glowSun(sun, 30 * k * this.density, at)
            else {
                drawCircle(Brush.radialGradient(.25f to Color(0x40DCE6FF), 1f to Color(0x00DCE6FF), center = sun, radius = 100.dp.toPx()), 100.dp.toPx(), sun)
                val disc = Path().apply { addOval(Rect(sun, 26.dp.toPx())) }
                val bite = Path().apply { addOval(Rect(sun + Offset(11.dp.toPx(), -7.dp.toPx()), 22.dp.toPx())) }
                drawPath(Path.combine(PathOperation.Difference, disc, bite), Color(0xFFEEF0F6))
            }
        }
        // "your hour" moves under the sun's glow while the sun is near its mark
        val near = hypot(sun.x - mark.x, sun.y - mark.y) < with(density) { 110.dp.toPx() }
        val below by animateDpAsState(if (near) maxOf(14.dp, with(density) { (sun.y - mark.y).toDp() } + 56.dp) else 14.dp, if (calm) snap() else tween(500, easing = StoryEase), label = "your hour")
        Text(
            "your hour", Modifier.offset(with(density) { mark.x.toDp() } - 60.dp, with(density) { mark.y.toDp() } + below - 5.dp).width(120.dp).graphicsLayer { alpha = .55f },
            ink, textAlign = TextAlign.Center, maxLines = 1, style = TextStyle(fontFamily = Marker, fontSize = 16.sp, lineHeight = 20.sp),
        )
        Column(Modifier.padding(start = u(112), top = u(112)).width(u(820))) {
            Text("Turns out, you've got your own rhythm.", Modifier.rise(0, calm).graphicsLayer { alpha = .75f }, ink, style = Cap)
            Text(
                buildAnnotatedString {
                    append("You're $article ")
                    withStyle(SpanStyle(fontFamily = Bodoni, fontStyle = FontStyle.Italic, fontWeight = FontWeight.Bold, letterSpacing = (-.02).em)) { append(kind) }
                    append(" person.")
                },
                Modifier.padding(top = 8.dp).rise(1, calm), ink, style = h(72f),
            )
        }
        Column(Modifier.align(Alignment.BottomStart).padding(start = u(112), bottom = 80.dp).width(u(720))) {
            Text(skyLine(s, at.toInt(), peak), Modifier.heightIn(min = 28.dp), ink, style = plain(21, 28, FontWeight.Bold))
            val night = (s.nightShare * 100).roundToInt()
            if (night >= 1) Text(
                "$night% of your plays started between midnight and 5 a.m. We see you.",
                Modifier.padding(top = 6.dp).graphicsLayer { alpha = .78f }, ink, style = plain(16, 22),
            )
        }
    }
}

/** A flat, soft cloud: a long base and two round tops. */
@Composable
private fun Cloud(modifier: Modifier) = Canvas(modifier.blur(2.dp)) {
    val w = size.width; val h = size.height
    drawRoundRect(Color.White, Offset(0f, h * .48f), Size(w, h * .52f), CornerRadius(h))
    drawOval(Color.White, Offset(w * .18f, h * (1 - .25f - .75f)), Size(w * .4f, h * .75f))
    drawOval(Color.White, Offset(w * .46f, h * (1 - .25f - .58f)), Size(w * .32f, h * .58f))
}

// 6 MONTHS: the months side by side, one open wide

/** Twelve months at most: the latest twelve that still hold [change]. */
internal fun shownMonths(m: List<MonthTop>, change: YearMonth?): List<MonthTop> {
    val i = m.indexOfFirst { it.month == change }.takeIf { it >= 0 } ?: m.size
    return m.drop(minOf(m.size - 12, i).coerceAtLeast(0)).take(12)
}

@Composable
private fun Months(s: MuvynWrappedStats, calm: Boolean) {
    val l = LocalLook.current
    Ink(CardId.MONTHS, l.ink)
    val rows = shownMonths(s.months, s.changeMonth)
    val years = rows.first().month.year != rows.last().month.year
    var open by remember { mutableIntStateOf(if (calm) rows.indexOfFirst { it.month == s.changeMonth }.coerceAtLeast(0) else 0) }
    var auto by remember { mutableStateOf(!calm) }
    // each month opens in turn by itself; a click opens one and stops the run
    LaunchedEffect(auto) { while (auto && open < rows.lastIndex) { delay(2200); if (auto) open++ } }
    val tint = rememberTint(rows[open].song)
    val bg by animateColorAsState(
        tint?.let { if (l.dark) lerp(it, l.base, if (l.black) .75f else .55f) else lerp(it, Color.White, .88f) } ?: l.pick(0xFF141414, 0xFF000000, 0xFFF0F0F0),
        if (calm) snap() else tween(700), label = "month",
    )
    Box(Modifier.fillMaxSize().background(bg)) {
        Column(Modifier.padding(start = u(112), top = u(112))) {
            Text("Zooming out, you had eras.", Modifier.rise(0, calm), l.soft, style = Cap)
            Text("Your ${storySpan(s.period)}, one month at a time.", Modifier.padding(top = 8.dp).rise(1, calm), l.ink, style = h(64f))
        }
        Row(Modifier.fillMaxSize().padding(start = u(112), end = u(112), top = u(240), bottom = u(100)), Arrangement.spacedBy(8.dp)) {
            rows.forEachIndexed { i, m ->
                val grow by animateFloatAsState(if (i == open) 5.4f else 1f, if (calm) snap() else tween(600, easing = StoryEase), label = "month")
                MonthStrip(m, i == open, m.month == s.changeMonth, years, calm, Modifier.weight(grow)) { auto = false; open = i }
            }
        }
    }
}

/** Lays out its content on its side, reading upwards. */
private fun Modifier.upward() = layout { m, _ ->
    val p = m.measure(Constraints())
    layout(p.height, p.width) { p.placeWithLayer((p.height - p.width) / 2, (p.width - p.height) / 2) { rotationZ = -90f } }
}

@Composable
private fun MonthStrip(m: MonthTop, isOpen: Boolean, turn: Boolean, years: Boolean, calm: Boolean, modifier: Modifier, onOpen: () -> Unit) {
    val name = m.month.format(DateTimeFormatter.ofPattern(if (years) "MMMM ’yy" else "MMMM", english))
    val shade = Color(0xFF0A080A)
    val src = remember { MutableInteractionSource() }
    val hovered by src.collectIsHoveredAsState()
    val hover = hovered && !isOpen
    val zoom by animateFloatAsState(if (hover) 1.04f else 1f, tween(500, easing = StoryEase), label = "zoom")
    val more by animateFloatAsState(if (isOpen) 1f else 0f, if (calm) snap() else tween(400, if (isOpen) 250 else 0), label = "more")
    val shape = RoundedCornerShape(16.dp)
    val k = LocalK.current
    Box(modifier.fillMaxHeight().clip(shape).press(src, enabled = !isOpen, role = Role.Button, tint = false, shape = shape, onClick = onOpen).semantics { contentDescription = "Open $name: ${m.song.title}" }) {
        Cover(m.song, Modifier.fillMaxSize().graphicsLayer { scaleX = zoom; scaleY = zoom })
        Box(
            Modifier.fillMaxSize().background(
                if (isOpen) Brush.verticalGradient(.4f to shade.copy(alpha = 0f), 1f to shade.copy(alpha = .72f))
                else if (hover) Brush.verticalGradient(listOf(shade.copy(alpha = .05f), shade.copy(alpha = .55f)))
                else Brush.verticalGradient(listOf(shade.copy(alpha = .25f), shade.copy(alpha = .7f))),
            ),
        )
        val month = TextStyle(fontFamily = Bodoni, fontStyle = FontStyle.Italic, fontWeight = FontWeight.Bold, color = Color.White)
        if (more < 1f) Text(name, Modifier.align(Alignment.BottomCenter).padding(bottom = 20.dp).upward().graphicsLayer { alpha = 1f - more }, maxLines = 1, softWrap = false, style = month.copy(fontSize = 24.sp, lineHeight = 28.sp))
        if (more > 0f) Column(Modifier.align(Alignment.BottomStart).padding(start = 26.dp, end = 26.dp, bottom = 24.dp).graphicsLayer { alpha = more }) {
            Text(name, maxLines = 1, softWrap = false, style = month.copy(fontSize = (52 * k).sp, lineHeight = (52 * 1.05f * k).sp))
            Text(m.song.title, Modifier.padding(top = 6.dp), Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis, style = TextStyle(fontFamily = Albert, fontWeight = FontWeight.ExtraBold, fontSize = (32 * k).sp, lineHeight = (32 * 1.08f * k).sp, letterSpacing = (-.02).em))
            Text(cleanArtist(m.song.artist), Modifier.padding(top = 4.dp).graphicsLayer { alpha = .85f }, Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis, style = plain(16, 21))
        }
        if (turn) {
            val note by animateFloatAsState(if (isOpen) 1f else 0f, if (calm) snap() else tween(400, if (isOpen) 500 else 0), label = "note")
            if (note > 0f) Text(
                "your taste flipped here", Modifier.align(Alignment.TopEnd).padding(end = 22.dp, top = 20.dp).rotate(-4f).graphicsLayer { alpha = note }, Color.White,
                maxLines = 1, softWrap = false, style = TextStyle(fontFamily = Marker, fontSize = 19.sp, lineHeight = 24.sp),
            )
        }
    }
}

// 7 AGE: the cream page, the words on the left and the certificate on the right

internal val Cream = Color(0xFFEFE6D6)
internal val CreamInk = Color(0xFF1D1813)
private val CreamSoft = Color(0xFF6D6256)

/** "90s", "2000s"; the 1900s keep all four digits. */
internal fun decadeName(d: Int) = if (d in 1910..1990) "${d % 100}s" else "${d}s"

internal fun topDecade(years: List<Int>): Int? = years.groupingBy { it / 10 * 10 }.eachCount().maxByOrNull { it.value }?.key

@Composable
private fun Age(s: MuvynWrappedStats, checked: Int, unchecked: Int, name: String, calm: Boolean) {
    Ink(CardId.AGE, CreamInk)
    val a = s.age
    val typical = a.typicalYear.takeIf { a.age != null }
    val k = LocalK.current
    val italic = SpanStyle(fontStyle = FontStyle.Italic)
    BoxWithConstraints(Modifier.fillMaxSize().background(Cream)) {
        Column(Modifier.padding(start = u(112), top = u(112), bottom = u(96)).width(u(520)).fillMaxHeight()) {
            Text("Last one.", Modifier.rise(0, calm), CreamSoft, style = Cap)
            Text(
                if (typical != null) buildAnnotatedString { append("Your music sounds like "); withStyle(italic) { append("$typical.") } }
                else buildAnnotatedString { append("How old is "); withStyle(italic) { append("your music?") } },
                Modifier.padding(top = 10.dp).rise(1, calm), CreamInk,
                style = TextStyle(fontFamily = Bodoni, fontWeight = FontWeight.Bold, fontSize = (92 * k).sp, lineHeight = (92 * 1.02f * k).sp, letterSpacing = (-.02).em),
            )
            Spacer(Modifier.weight(1f))
            Text("Song years from MusicBrainz", color = CreamSoft, style = plain(13, 17))
        }
        Box(Modifier.padding(start = u(720), top = u(96), bottom = u(70)).width(u(448)).fillMaxHeight(), Alignment.CenterStart) {
            if (typical != null) Certificate(a.age!!, typical, a.oldestYear, topDecade(a.years), name, calm)
            else Column(Modifier.rise(2, calm)) {
                val done = checked.toFloat() / (checked + unchecked).coerceAtLeast(1)
                Text(
                    "Checking song years: ${count(checked)} of ${count(checked + unchecked)}", color = CreamInk,
                    style = TextStyle(fontFamily = Albert, fontWeight = FontWeight.ExtraBold, fontSize = 24.sp, lineHeight = 28.sp, fontFeatureSettings = TABULAR),
                )
                Box(
                    Modifier.padding(top = 14.dp).fillMaxWidth().height(4.dp).drawBehind {
                        val r = CornerRadius(size.height / 2)
                        drawRoundRect(CreamInk.copy(alpha = .16f), cornerRadius = r)
                        drawRoundRect(CreamInk, size = Size(size.width * done, size.height), cornerRadius = r)
                    },
                )
                Text("Needs 20 songs with a year.", Modifier.padding(top = 12.dp), CreamSoft, style = plain(15, 21))
            }
        }
    }
}

@Composable
private fun Certificate(age: Int, typical: Int, oldest: Int?, decade: Int?, name: String, calm: Boolean) {
    val shown = countUp(age, calm, 300)
    val k = LocalK.current
    val shape = RoundedCornerShape(6.dp)
    val small = TextStyle(fontFamily = BodoniSmall, fontWeight = FontWeight.Bold, color = CreamInk)
    Column(
        Modifier.fillMaxWidth().rise(2, calm).shadow(30.dp, shape, ambientColor = Color(0x333C2814), spotColor = Color(0x333C2814))
            .background(Color(0xFFF8F1E3), shape)
            .drawBehind {
                val inset = 11.dp.toPx()
                drawRect(CreamInk.copy(alpha = .25f), Offset(inset, inset), Size(size.width - 2 * inset, size.height - 2 * inset), style = Stroke(1.5.dp.toPx()))
            }
            .padding(start = u(30), end = u(30), top = u(30), bottom = u(26)),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("CERTIFICATE OF LISTENING AGE", maxLines = 1, softWrap = false, style = small.copy(fontSize = (16 * k).sp, letterSpacing = .14.em, textAlign = TextAlign.Center))
        if (name.isNotEmpty()) Text(name, Modifier.padding(top = 12.dp), CreamInk, maxLines = 1, overflow = TextOverflow.Ellipsis, style = TextStyle(fontFamily = Bodoni, fontStyle = FontStyle.Italic, fontWeight = FontWeight.Bold, fontSize = (40 * k).sp, lineHeight = (46 * k).sp))
        Text("If your music were a person, it would be", Modifier.padding(top = 8.dp), CreamSoft, textAlign = TextAlign.Center, style = plain(16, 23))
        Text(count(shown), Modifier.padding(top = 10.dp), CreamInk, style = TextStyle(fontFamily = Bodoni, fontWeight = FontWeight.ExtraBold, fontSize = (116 * k).sp, lineHeight = (116 * .9f * k).sp, fontFeatureSettings = TABULAR))
        Text("years old.", Modifier.padding(top = 2.dp), CreamSoft, style = plain(16, 23))
        Row(
            Modifier.padding(top = 18.dp).fillMaxWidth().drawBehind { drawRect(CreamInk.copy(alpha = .16f), size = Size(size.width, 1.dp.toPx())) }.padding(top = 14.dp),
            Arrangement.spacedBy(8.dp),
        ) {
            listOf(oldest?.toString() to "oldest song", typical.toString() to "typical year", decade?.let(::decadeName) to "most songs").forEach { (v, label) ->
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(v ?: "–", style = small.copy(fontSize = (26 * k).sp, lineHeight = (30 * k).sp))
                    Text(label, color = CreamSoft, style = plain(12, 16))
                }
            }
        }
    }
}

// 8 TYPE: the card alone in the middle, the page in the top song's colours

private val Paper = Color(0xFFFBF6EE)
private val PaperInk = Color(0xFF1D1813)
private val PaperSoft = Color(0xFF6D6256)
private val Signed = Color(0xFF6D3A3A)

/** The card front's four colours, light to dark, from the top song's cover colour; the mockup's when there is none yet. */
internal fun cardColours(tint: Color?): List<Color> =
    tint?.let { listOf(lerp(it, Color.White, .62f), lerp(it, Color.White, .35f), it, lerp(it, Color.Black, .55f)) }
        ?: listOf(Color(0xFFE2A988), Color(0xFFB8665F), Color(0xFF6E3446), Color(0xFF24121C))

/** The page behind the card from the same colour: pale in light, deep in dark, darker in pure black. */
internal fun typePage(colours: List<Color>, look: Look): Color =
    if (!look.dark) lerp(colours[2], Color.White, .86f) else lerp(colours[2], Color.Black, if (look.black) .9f else .78f)

/** The facts on the card's back, each only when it is known. */
internal fun cardFacts(s: MuvynWrappedStats): List<Pair<String, String>> = listOfNotNull(
    s.topArtist?.let { "Top artist" to it.name },
    "Listened" to amount(s.seconds),
    s.age.age?.let { "Listening age" to "$it" },
    "Busiest hour" to hourName(s.hours.indices.maxByOrNull { s.hours[it] } ?: 0),
    "Songs played" to count(s.plays),
    "Longest run" to "${count(s.longestStreak)} ${if (s.longestStreak == 1) "day" else "days"}",
)

/** "Ali, this is you." */
internal fun typeLead(name: String) = if (name.isEmpty()) "This is you." else "$name, this is you."

@Composable
private fun TypeCard(s: MuvynWrappedStats, name: String, calm: Boolean, still: Boolean, back: Boolean) {
    val l = LocalLook.current
    val colours = cardColours(rememberTint(s.topSong?.song))
    val page by animateColorAsState(typePage(colours, l), if (calm) snap() else tween(600), label = "page")
    val a1 = if (!l.dark) colours[0].copy(alpha = .9f) else colours[1].copy(alpha = if (l.black) .32f else .42f)
    val a2 = if (!l.dark) colours[1].copy(alpha = .28f) else colours[3].copy(alpha = .5f)
    Ink(CardId.TYPE, l.ink)
    var flipped by remember { mutableStateOf(back) }
    // the side it shows or is turning to, for its picture
    val scene = LocalChrome.current.scene
    SideEffect { scene[CardId.TYPE] = if (flipped) 1f else 0f }
    var turnedByHand by remember { mutableStateOf(false) }
    var tilt by remember { mutableStateOf(Offset.Zero) }
    var over by remember { mutableStateOf(false) }
    var foilAt by remember { mutableStateOf(Offset.Zero) }
    var touched by remember { mutableLongStateOf(-10_000L) }
    val turn by animateFloatAsState(if (flipped) 180f else 0f, if (calm) snap() else tween(900, easing = StoryEase), label = "turn")
    val tx by animateFloatAsState(tilt.x, if (calm) snap() else tween(if (over) 150 else 900, easing = StoryEase), label = "tiltX")
    val ty by animateFloatAsState(tilt.y, if (calm) snap() else tween(if (over) 150 else 900, easing = StoryEase), label = "tiltY")
    // turns to the side not facing you now, so a click during a turn still shows a turn
    fun flip() { turnedByHand = true; flipped = turn < 90f }
    if (!calm) {
        // turns over once by itself, so the summary on the back is never missed
        LaunchedEffect(Unit) { delay(4200); if (!turnedByHand) flipped = true }
        // with the mouse away the foil drifts slowly, so the card always looks alive
        LaunchedEffect(Unit) {
            while (true) withInfiniteAnimationFrameMillis { t ->
                if (!over && System.currentTimeMillis() - touched > 1500 && !flipped) foilAt = Offset(sin(t / 2200f) * .35f, cos(t / 2900f) * .3f)
            }
        }
    }
    val bob = if (calm) null else rememberInfiniteTransition()
    val float = bob?.animateFloat(0f, 1f, infiniteRepeatable(tween(3000, easing = { (1 - cos(PI * it).toFloat()) / 2 }), RepeatMode.Reverse))
    val breathe = bob?.animateFloat(0f, 1f, infiniteRepeatable(tween(3500, easing = { (1 - cos(PI * it).toFloat()) / 2 }), RepeatMode.Reverse))
    Box(Modifier.fillMaxSize().background(page)) {
        // the aura: the card's colours glowing across the window, breathing slowly
        Canvas(Modifier.fillMaxSize().graphicsLayer { val b = breathe?.value ?: 0f; alpha = 1f - .35f * b; scaleX = 1f - .06f * b; scaleY = 1f - .06f * b }) {
            radial(a1, Color.Transparent, .5f, .55f, .5f, .64f, 1f, .55f to a2)
        }
        // the picture is the card alone
        if (!still) Text(typeLead(name), Modifier.fillMaxWidth().padding(top = u(100)), l.soft, textAlign = TextAlign.Center, style = Cap)
        Box(
            Modifier.align(Alignment.TopCenter).padding(top = u(140)).size(u(384), u(600))
                .graphicsLayer {
                    translationY = -8.dp.toPx() * (float?.value ?: 0f)
                    rotationY = turn + tx * 22
                    rotationX = -ty * 16
                    cameraDistance = 16 * density
                }
                .semantics { stateDescription = if (flipped) "Showing the back" else "Showing the front: ${typeTitle(s)}" }
                .pointerInput(calm) {
                    if (calm) return@pointerInput
                    awaitPointerEventScope {
                        while (true) {
                            val e = awaitPointerEvent()
                            val at = e.changes.first().position
                            when (e.type) {
                                PointerEventType.Exit -> { over = false; tilt = Offset.Zero }
                                PointerEventType.Move, PointerEventType.Enter -> {
                                    over = true; touched = System.currentTimeMillis()
                                    tilt = Offset((at.x / size.width - .5f).coerceIn(-.5f, .5f), (at.y / size.height - .5f).coerceIn(-.5f, .5f))
                                    foilAt = tilt
                                }
                            }
                        }
                    }
                }
                .then(if (still) Modifier else Modifier.press(role = Role.Button, tint = false, shape = RoundedCornerShape(20.dp), ring = false) { flip() }),
        ) {
            val angle = ((turn + tx * 22) % 360 + 360) % 360
            if (angle in 90f..270f) Back(s, Modifier.graphicsLayer { rotationY = 180f })
            else Front(s, name, colours, foilAt, Offset(tx, ty))
        }
    }
}

@Composable
private fun Front(s: MuvynWrappedStats, name: String, colours: List<Color>, foil: Offset, tilt: Offset) {
    val shape = RoundedCornerShape(20.dp)
    val k = LocalK.current
    Box(
        Modifier.fillMaxSize().shadow(40.dp, shape, ambientColor = Color.Black, spotColor = Color.Black).clip(shape).graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawBehind {
                // 160 degrees, as CSS draws it: the line runs from the top a little left to the bottom a little right
                val d = Offset(.342f, .94f)
                val len = size.width * d.x + size.height * d.y
                drawRect(Brush.linearGradient(0f to colours[0], .34f to colours[1], .66f to colours[2], 1f to colours[3], start = center - d * (len / 2), end = center + d * (len / 2)))
                // a soft dark band at the top keeps the small white labels readable on a light cover
                drawRect(Brush.verticalGradient(0f to Color(0x66000000), .2f to Color.Transparent))
                drawRect(Brush.verticalGradient(.4f to Color(0x00140A10), 1f to Color(0x9E140A10)))
            }
            .drawWithContent {
                drawContent()
                // foil: a repeating rainbow that slides with the mouse, laid over what is under it
                val dir = Offset(.906f, .423f)
                val shift = Offset(foil.x * size.width * 1.2f, foil.y * size.height * 1.2f)
                drawRect(Brush.linearGradient(FoilColours, start = shift, end = shift + dir * (size.maxDimension * .84f), tileMode = TileMode.Repeated), alpha = .5f, blendMode = BlendMode.Overlay)
                val g = Offset(size.width * (.5f + foil.x * .9f), size.height * (.3f + foil.y * .9f))
                val r = size.width * .7f
                scale(1f, size.height * .5f / r, g) { drawCircle(Brush.radialGradient(0f to Color.White.copy(alpha = .35f), .6f to Color.Transparent, center = g, radius = r), r, g, blendMode = BlendMode.Softlight) }
                val inset = 10.dp.toPx()
                drawRoundRect(Color(0x73FFF0E1), Offset(inset, inset), Size(size.width - 2 * inset, size.height - 2 * inset), CornerRadius(13.dp.toPx()), style = Stroke(1.dp.toPx()))
            },
    ) {
        val lift = Modifier.graphicsLayer { translationX = tilt.x * 24.dp.toPx(); translationY = tilt.y * 24.dp.toPx() }
        Print(s, colours, foil, Modifier.align(Alignment.TopCenter).padding(top = u(66)).fillMaxWidth(.55f).graphicsLayer { translationX = tilt.x * 12.dp.toPx(); translationY = tilt.y * 12.dp.toPx() })
        val label = TextStyle(fontFamily = Albert, fontWeight = FontWeight.Bold, fontSize = 12.sp, lineHeight = 16.sp, letterSpacing = .16.em, color = Color.White)
        Row(Modifier.align(Alignment.TopStart).fillMaxWidth().padding(28.dp).then(lift).graphicsLayer { alpha = .9f }, Arrangement.SpaceBetween) {
            Text("MUVYN WRAPPED", style = label)
            Text(s.period.label.uppercase(), style = label)
        }
        Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(28.dp).then(lift)) {
            Headline(
                typeTitle(s), color = Color.White,
                style = TextStyle(fontFamily = Bodoni, fontStyle = FontStyle.Italic, fontWeight = FontWeight.Bold, fontSize = (52 * k).sp, lineHeight = (52 * .98f * k).sp),
            )
            Row(Modifier.padding(top = 14.dp).fillMaxWidth().graphicsLayer { alpha = .85f }, Arrangement.SpaceBetween) {
                Text(name, Modifier.weight(1f, fill = false), Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis, style = plain(14, 18))
                Text("1 of 1", color = Color.White, style = plain(14, 18))
            }
        }
    }
}

/** The top song's cover set in like a small framed print: a thin light mat, a soft shadow, and the foil passing over it. */
@Composable
private fun Print(s: MuvynWrappedStats, colours: List<Color>, foil: Offset, modifier: Modifier) {
    val mat = RoundedCornerShape(4.dp)
    Box(modifier.aspectRatio(1f).shadow(14.dp, mat).background(Color(0xFFF4EFE7), mat).padding(7.dp)) {
        val art = Modifier.fillMaxSize().drawWithContent {
            drawContent()
            val dir = Offset(.906f, .423f)
            val shift = Offset(foil.x * size.width * 2f, foil.y * size.height * 2f)
            drawRect(Brush.linearGradient(FoilColours, start = shift, end = shift + dir * size.maxDimension * 1.4f, tileMode = TileMode.Repeated), alpha = .3f, blendMode = BlendMode.Overlay)
        }
        val song = s.topSong?.song
        if (song != null) Cover(song, art, RoundedCornerShape(2.dp))
        else Box(art.background(Brush.linearGradient(colours.take(3))))
    }
}

@Composable
private fun Back(s: MuvynWrappedStats, modifier: Modifier) {
    val k = LocalK.current
    val year = isYear(s.period)
    val label = TextStyle(fontFamily = Albert, fontWeight = FontWeight.Bold, fontSize = 14.sp, lineHeight = 18.sp, color = PaperSoft)
    val value = TextStyle(fontFamily = Albert, fontWeight = FontWeight.ExtraBold, fontSize = (23 * k).sp, lineHeight = (23 * 1.15f * k).sp, letterSpacing = (-.01).em, color = PaperInk)
    Column(
        modifier.fillMaxSize().shadow(40.dp, RoundedCornerShape(20.dp)).clip(RoundedCornerShape(20.dp)).background(Paper)
            .drawBehind {
                val inset = 10.dp.toPx()
                drawRoundRect(PaperInk.copy(alpha = .14f), Offset(inset, inset), Size(size.width - 2 * inset, size.height - 2 * inset), CornerRadius(13.dp.toPx()), style = Stroke(1.dp.toPx()))
            }
            .padding(start = 26.dp, end = 26.dp, top = u(30), bottom = 22.dp),
    ) {
        Text(
            if (year) "Your year" else "Your ${storySpan(s.period)}", Modifier.fillMaxWidth().padding(top = 6.dp), PaperInk, textAlign = TextAlign.Center,
            style = TextStyle(fontFamily = Bodoni, fontStyle = FontStyle.Italic, fontWeight = FontWeight.Bold, fontSize = (34 * k).sp, lineHeight = (34 * k).sp),
        )
        Text(typeTitle(s).uppercase(), Modifier.fillMaxWidth().padding(top = 10.dp), textAlign = TextAlign.Center, style = label.copy(fontSize = 13.sp, letterSpacing = .14.em))
        s.topSong?.let { t ->
            Row(Modifier.padding(top = u(38)), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                Cover(t.song, Modifier.size(u(72)), RoundedCornerShape(8.dp))
                Column {
                    Text(if (year) "Song of the year" else "Top song", style = label)
                    Text(t.song.title, Modifier.padding(top = 3.dp), maxLines = 2, overflow = TextOverflow.Ellipsis, style = value.copy(fontSize = (19 * k).sp, lineHeight = (19 * 1.15f * k).sp))
                }
            }
        }
        Column(Modifier.padding(top = u(40)), Arrangement.spacedBy(u(36))) {
            cardFacts(s).chunked(2).forEach { pair ->
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    pair.forEach { (key, v) ->
                        Column(Modifier.weight(1f)) {
                            Text(key, style = label)
                            Text(v, Modifier.padding(top = 3.dp), maxLines = 1, overflow = TextOverflow.Ellipsis, style = value)
                        }
                    }
                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
        Spacer(Modifier.weight(1f))
        Text("Same time next year?", Modifier.fillMaxWidth(), Signed, textAlign = TextAlign.Center, style = TextStyle(fontFamily = Marker, fontSize = 19.sp, lineHeight = 24.sp))
    }
}
