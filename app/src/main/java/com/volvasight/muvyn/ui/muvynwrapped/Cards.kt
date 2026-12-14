package com.volvasight.muvyn.ui.muvynwrapped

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
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.zIndex
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.isSpecified
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.volvasight.muvyn.R
import com.volvasight.muvyn.data.TopSong
import com.volvasight.muvyn.data.cleanArtist
import com.volvasight.muvyn.data.db.SongEntity
import com.volvasight.muvyn.data.hourKind
import com.volvasight.muvyn.data.hourName
import com.volvasight.muvyn.data.minutesOf
import com.volvasight.muvyn.data.muvynwrapped.CardId
import com.volvasight.muvyn.data.muvynwrapped.MonthTop
import com.volvasight.muvyn.data.muvynwrapped.ObsessionDay
import com.volvasight.muvyn.data.muvynwrapped.MuvynWrappedStats
import com.volvasight.muvyn.data.muvynwrapped.WrappedPeriod
import com.volvasight.muvyn.data.muvynwrapped.daySpan
import com.volvasight.muvyn.ui.Icons
import com.volvasight.muvyn.ui.components.CoverArt
import com.volvasight.muvyn.ui.components.LocalImageClient
import com.volvasight.muvyn.ui.components.LocalNowPlaying
import com.volvasight.muvyn.ui.components.cachedCover
import com.volvasight.muvyn.ui.components.coverTint
import com.volvasight.muvyn.ui.components.tintOf
import com.volvasight.muvyn.ui.listening.count
import com.volvasight.muvyn.ui.listening.rememberNoMotion
import com.volvasight.muvyn.ui.theme.Albert
import com.volvasight.muvyn.ui.theme.isDark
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
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

// The story's pages, drawn the way design/muvynwrapped-redesign/index.html is; sizes there in px are dp here.

internal val Ease = CubicBezierEasing(.2f, .8f, .2f, 1f)
private val english = Locale.ENGLISH
private const val TABULAR = "tnum"

@OptIn(ExperimentalTextApi::class)
private fun bodoni(opsz: Float) = FontFamily(
    listOf(700, 800).map { w -> Font(R.font.bodonimoda, FontWeight(w), variationSettings = FontVariation.Settings(FontVariation.weight(w), FontVariation.Setting("opsz", opsz))) },
)
/** Bodoni Moda cut for big type (hairline contrast), and for small type; the file has no italic, so italic is slanted, as in the mockup. */
internal val BodoniBig = bodoni(48f)
internal val BodoniSmall = bodoni(14f)
internal val Marker = FontFamily(Font(R.font.permanentmarker))

/** The mockup's `.h`: heavy, tight, lines a touch closer than the size. */
/**
 * [style] made smaller, if need be, so the widest word of [text] fits in [width] pixels on one line, and then, stepping down,
 * so the whole text fits in [height] pixels.
 */
internal fun fitWords(text: AnnotatedString, style: TextStyle, width: Int, measurer: TextMeasurer, height: Int = Int.MAX_VALUE): TextStyle {
    if (width <= 0) return style
    var fit = fitWidth(text, style, width, measurer)
    var steps = 0
    while (height < Int.MAX_VALUE && steps++ < 12 && measurer.measure(text, fit, constraints = Constraints(maxWidth = width)).size.height > height) fit = fit.scaled(.92f)
    return fit
}

private fun TextStyle.scaled(k: Float) = copy(
    fontSize = fontSize * k,
    lineHeight = if (lineHeight.isSpecified) lineHeight * k else lineHeight,
    letterSpacing = if (letterSpacing.isSpecified) letterSpacing * k else letterSpacing,
)

private fun fitWidth(text: AnnotatedString, style: TextStyle, width: Int, measurer: TextMeasurer): TextStyle {
    val widest = Regex("""\S+""").findAll(text.text).maxOfOrNull { w ->
        measurer.measure(text.subSequence(w.range.first, w.range.last + 1), style, softWrap = false, maxLines = 1).size.width
    } ?: return style
    if (widest <= width) return style
    // a hair under the exact fit, so rounding never tips the word over
    return style.scaled(width / widest.toFloat() * .98f)
}

/** A story headline: it breaks only between words, and shrinks when one word alone is wider than the page or the whole is taller than [maxHeight]. */
@Composable
internal fun Headline(
    text: AnnotatedString, modifier: Modifier = Modifier, color: Color = Color.Unspecified,
    maxLines: Int = Int.MAX_VALUE, overflow: TextOverflow = TextOverflow.Clip, style: TextStyle, maxHeight: Dp = Dp.Unspecified,
) {
    val measurer = rememberTextMeasurer()
    val tall = with(LocalDensity.current) { if (maxHeight.isSpecified) maxHeight.roundToPx() else Int.MAX_VALUE }
    BoxWithConstraints(modifier) {
        val room = constraints.maxWidth.takeIf { constraints.hasBoundedWidth } ?: 0
        val fit = remember(text, style, room, tall) { fitWords(text, style, room, measurer, tall) }
        Text(text, color = color, maxLines = maxLines, overflow = overflow, style = fit)
    }
}

@Composable
internal fun Headline(text: String, modifier: Modifier = Modifier, color: Color = Color.Unspecified, style: TextStyle) =
    Headline(AnnotatedString(text), modifier, color, style = style)

internal fun h(size: Float) = TextStyle(fontFamily = Albert, fontWeight = FontWeight.ExtraBold, fontSize = size.sp, lineHeight = (size * .98f).sp, letterSpacing = (-.035f * size).sp)
internal val Cap = TextStyle(fontFamily = Albert, fontSize = 16.sp, lineHeight = 22.sp)
internal fun plain(size: Int, line: Int, weight: FontWeight = FontWeight.Normal) = TextStyle(fontFamily = Albert, fontWeight = weight, fontSize = size.sp, lineHeight = line.sp)

/**
 * What the story around a page needs from it: the ink for the progress bar and Share row, and whether the Share row waits
 * for an answer. Kept per page, so a page still fading out can't speak for the one coming in.
 */
@Stable
internal class StoryChrome(
    val next: () -> Unit = {}, val preview: ((SongEntity) -> Unit)? = null,
    /** What a page shows right now, for its picture: the card's side facing up, the sky's hour. Not state: read only when saving. */
    val scene: MutableMap<CardId, Float> = HashMap(),
) {
    val ink = mutableStateMapOf<CardId, Color>()
    val waiting = mutableStateMapOf<CardId, Boolean>()
    private val ix = HashMap<Any, LayoutCoordinates>()
    fun mark(key: Any, at: LayoutCoordinates?) { if (at == null) ix.remove(key) else ix[key] = at }
    /** True on a part of a page that takes its own taps and drags, which the story must leave alone. */
    fun interactiveAt(root: Offset) = ix.values.any { it.isAttached && it.boundsInRoot().contains(root) }
}

internal val LocalChrome = staticCompositionLocalOf { StoryChrome() }

/** Room over a page that the story's own parts take: the progress bar above, the Share row below. */
internal class PageInsets(val top: Dp, val bottom: Dp)
internal val LocalPageInsets = staticCompositionLocalOf { PageInsets(20.dp, 28.dp) }

/** A part of a page with taps or drags of its own: the story's tap left/right ignores any touch that starts on it. */
@Composable
internal fun Modifier.ix(): Modifier {
    val chrome = LocalChrome.current
    val key = remember { Any() }
    DisposableEffect(chrome) { onDispose { chrome.mark(key, null) } }
    return onGloballyPositioned { chrome.mark(key, it) }
}

@Composable
internal fun Ink(id: CardId, ink: Color, waiting: Boolean = false) {
    val c = LocalChrome.current
    SideEffect { c.ink[id] = ink; c.waiting[id] = waiting }
}

/** The theme a page is drawn for: [black] is the dark theme in pure black. */
internal class Look(val dark: Boolean, val black: Boolean) {
    fun base(dark: Long, light: Long) = if (!this.dark) Color(light) else if (black) Color.Black else Color(dark)
}

@Composable
internal fun look(): Look = isDark().let { Look(it, it && MaterialTheme.colorScheme.background == Color.Black) }

/** A CSS radial-gradient(w% h% at x% y%, inner, outer stop%): an ellipse [w] of the width by [h] of the height. */
private fun Modifier.glow(inner: Color, outer: Color, x: Float, y: Float, w: Float = 1.2f, h: Float = .7f, stop: Float = .7f) = drawBehind {
    drawRect(outer)
    val rx = size.width * w
    val c = Offset(size.width * x, size.height * y)
    scale(1f, size.height * h / rx, c) { drawCircle(Brush.radialGradient(0f to inner, stop to outer, center = c, radius = rx), rx, c) }
}

internal fun Look.glow(darkInner: Long, darkOuter: Long, lightInner: Long, lightOuter: Long, x: Float, y: Float, w: Float = 1.2f, h: Float = .7f, stop: Float = .7f) =
    if (dark) Modifier.glow(Color(darkInner), base(darkOuter, 0), x, y, w, h, stop) else Modifier.glow(Color(lightInner), Color(lightOuter), x, y, w, h, stop)

@Composable
internal fun pagePadding(): Modifier = LocalPageInsets.current.let { Modifier.padding(start = 24.dp, end = 24.dp, top = it.top, bottom = it.bottom) }

/** Fades in and lifts 14 dp as the page comes in, each line 90 ms after the one before. */
@Composable
private fun Modifier.rise(order: Int, calm: Boolean): Modifier {
    val p = remember { Animatable(if (calm) 1f else 0f) }
    LaunchedEffect(p) { p.animateTo(1f, tween(700, order * 90, Ease)) }
    val lift = with(LocalDensity.current) { 14.dp.toPx() }
    return graphicsLayer { alpha = p.value; translationY = (1 - p.value) * lift }
}

/** Counts up to [to] on an ease-out after [delayMs]; already there when [calm]. */
@Composable
private fun countUp(to: Int, calm: Boolean, delayMs: Int, ms: Int = 900): Int {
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
    // "12 months" kept on one line
    else -> "Your ${p.label.replaceFirstChar { it.lowercase() }.replace("12 ", "12\u00A0")},"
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
private fun word(n: Long) = WORDS.getOrNull(n.toInt())?.takeIf { n < WORDS.size } ?: count(n.toInt())

/** The sky's sun: a warm white core fading softly into a warm bloom, with a faint wide glow; oranger near sunrise and sunset. */
internal fun DrawScope.glowSun(c: Offset, r: Float, hour: Float) {
    // 0 at noon, 1 at 6 a.m. and 6 p.m.
    val low = (abs(hour - 12f) / 6f).coerceIn(0f, 1f).pow(2)
    val core = lerp(Color(0xFFFFFBF2), Color(0xFFFFE2B8), low)
    val bloom = lerp(Color(0xFFFFE9C4), Color(0xFFFF9E57), low)
    drawCircle(Brush.radialGradient(0f to bloom.copy(alpha = .22f), .5f to bloom.copy(alpha = .07f), 1f to Color.Transparent, center = c, radius = r * 7f), r * 7f, c)
    drawCircle(Brush.radialGradient(0f to bloom.copy(alpha = .75f), .35f to bloom.copy(alpha = .35f), 1f to Color.Transparent, center = c, radius = r * 3f), r * 3f, c)
    drawCircle(Brush.radialGradient(0f to Color.White, .55f to core, .8f to core.copy(alpha = .85f), 1f to core.copy(alpha = 0f), center = c, radius = r * 1.25f), r * 1.25f, c)
}

/**
 * The intro's sun: a dark disc ringed by rays, one per five minutes, midnight at the top going clockwise, each as long as the
 * listening at that time of day. Every ray starts on the disc's edge, so the ring stays centred and only the lengths vary.
 */
internal fun DrawScope.sunRays(hours: List<Long>, c: Offset, r: Float, grow: Float = 1f, color: Color, alpha: Float = 1f) {
    val max = (hours.maxOrNull() ?: 0L).coerceAtLeast(1L).toFloat()
    drawCircle(Brush.radialGradient(.25f to color.copy(alpha = .33f), 1f to color.copy(alpha = 0f), center = c, radius = r * 2.4f), r * 2.4f, c, alpha)
    var seed = 7
    val n = 288
    val line = 1.6.dp.toPx()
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

/** The colour of a song's cover, as [coverTint] gives it; at once when the cover is in memory, else once it loads. */
@Composable
internal fun rememberTint(song: SongEntity?): Color? {
    val client = LocalImageClient.current
    val files = LocalContext.current.contentResolver
    val now = remember(song?.id) { song?.let { cachedCover(it.thumbnailUrl, it.thumbPath) }?.let { tintOf(it.asAndroidBitmap()) } }
    return produceState(now, song?.id, client) {
        if (value == null && song != null) value = coverTint(client, song.thumbnailUrl, song.thumbPath, files)
    }.value
}

// 1 INTRO

/** "Hi Ali. Let's unpack your year." */
internal fun greeting(name: String, p: WrappedPeriod) = (if (name.isEmpty()) "" else "Hi $name. ") + "Let's unpack your ${if (p.label == "All time") "listening" else "year"}."

@Composable
internal fun IntroCard(s: MuvynWrappedStats, name: String = "", still: Boolean = false) {
    val calm = still || rememberNoMotion()
    key(s.period, calm) { Intro(s, name, calm, still) }
}

@Composable
private fun Intro(s: MuvynWrappedStats, name: String, calm: Boolean, still: Boolean) {
    val l = look()
    val accent = MaterialTheme.colorScheme.primary
    val soft = MaterialTheme.colorScheme.onSurfaceVariant
    Ink(CardId.INTRO, MaterialTheme.colorScheme.onBackground)
    val chrome = LocalChrome.current
    var holding by remember { mutableStateOf(false) }
    var hold by remember { mutableFloatStateOf(0f) }
    // fills in 1.1 s of holding and drains in 0.6 s when let go; a full sun starts the story
    LaunchedEffect(holding) {
        if (still || (!holding && hold == 0f)) return@LaunchedEffect
        var last = withFrameMillis { it }
        while (holding || hold > 0f) withFrameMillis { now ->
            val dt = minOf(50L, now - last); last = now
            hold = (hold + if (holding) dt / 1100f else -dt / 600f).coerceIn(0f, 1f)
            if (hold >= 1f) { holding = false; hold = 0f; chrome.next() }
        }
    }
    Column(Modifier.fillMaxSize().background(l.base(0xFF0B0B0C, 0xFFF4F5F7)).clipToBounds().then(pagePadding())) {
        Row(Modifier.rise(0, calm), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            Canvas(Modifier.size(18.dp, 16.dp)) {
                val w = 3.4.dp.toPx()
                listOf(0f to 6f, 7f to 0f, 14f to 4f).forEach { (x, y) ->
                    drawRoundRect(accent, Offset(x.dp.toPx(), y.dp.toPx()), Size(w, size.height - y.dp.toPx()), CornerRadius(w / 2))
                }
            }
            Text("MUVYN", style = plain(17, 22, FontWeight.Bold))
        }
        Text(greeting(name, s.period), Modifier.padding(top = 40.dp).rise(1, calm), soft, style = Cap)
        // the words take what room is left once the sun has its least, 190 dp, 20 dp clear of the words
        // measured before the first frame, so the headline never resizes in view
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val below = maxHeight - 218.dp
            Column(Modifier.fillMaxSize()) {
                Headline(
                    buildAnnotatedString { append(introLead(s.period)); append("\nplayed\n"); withStyle(SpanStyle(color = accent)) { append("back.") } },
                    Modifier.padding(top = 8.dp).rise(2, calm), style = h(74f), maxHeight = below,
                )
                // the sun sits whole in the room left under the words, its rays and the hold ring included
                BoxWithConstraints(Modifier.padding(top = 20.dp).weight(1f).fillMaxWidth(), Alignment.Center) {
                    // the longest rays at rest reach 1.7 times the disc's radius
                    val r = minOf(minOf(maxWidth, maxHeight) / 3.5f, 105.dp)
                    Box(
                        Modifier.size(r * 3.4f).ix().testTag("hold_sun")
                            .semantics { contentDescription = "Hold the sun to start"; onClick { chrome.next(); true } }
                            .pointerInput(Unit) { awaitEachGesture { awaitFirstDown(); holding = true; waitForUpOrCancellation(); holding = false } },
                        Alignment.Center,
                    ) {
                        Canvas(Modifier.fillMaxSize()) {
                            sunRays(s.hours, center, r.toPx() * (1 + hold * .1f), .55f + hold * .75f, accent, .8f + hold * .2f)
                            if (hold > 0f) {
                                val ring = r.toPx() * .9f
                                drawArc(Color.White, -90f, hold * 360f, false, center - Offset(ring, ring), Size(ring * 2, ring * 2), style = Stroke(3.dp.toPx(), cap = StrokeCap.Round))
                            }
                        }
                        Text(
                            if (hold <= 0f) "Hold the sun to start" else if (hold < 1f) "Keep holding" else "Here we go",
                            Modifier.padding(horizontal = 12.dp), Color.White, textAlign = TextAlign.Center, style = plain(16, 22, FontWeight.ExtraBold),
                        )
                    }
                }
            }
        }
    }
}

// 2 TOP_SONG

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
internal fun TopSongCard(s: MuvynWrappedStats, still: Boolean = false) {
    val top = s.topSong ?: return
    val calm = still || rememberNoMotion()
    key(s.period, calm) { TopSongPage(s, top, calm, still) }
}

@Composable
private fun TopSongPage(s: MuvynWrappedStats, top: TopSong, calm: Boolean, still: Boolean) {
    val l = look()
    val ink = MaterialTheme.colorScheme.onBackground
    val soft = MaterialTheme.colorScheme.onSurfaceVariant
    var won by remember { mutableStateOf(still) }
    Ink(CardId.TOP_SONG, ink, waiting = !won)
    Column(Modifier.fillMaxSize().then(l.glow(0xFF4A2530, 0xFF170F12, 0xFFF2D3CB, 0xFFF7EFEC, .5f, 0f)).then(pagePadding())) {
        if (!won) {
            val options = remember(s) { picks(s) }
            val wrong = remember { mutableStateListOf<String>() }
            var verdict by remember { mutableStateOf("") }
            Text("One song ran your ${storySpan(s.period)}.", Modifier.rise(0, calm), soft, style = Cap)
            Headline("Which one\nwas it?", Modifier.padding(top = 6.dp).rise(1, calm), style = h(52f))
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), Alignment.BottomCenter) {
                val gap = 14.dp
                val rows = (options.size + 1) / 2
                // the grid fills the width; on a short screen it shrinks so two lines of title and the artist still fit under each cover
                val tile = minOf((maxWidth - gap) / 2, (maxHeight - gap * (rows - 1)) / rows - 72.dp).coerceAtLeast(56.dp)
                Column(Modifier.rise(2, calm), Arrangement.spacedBy(gap)) {
                    options.chunked(2).forEach { pair ->
                        Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                            pair.forEach { o ->
                                Pick(o, tile, o.song.id in wrong, calm) {
                                    if (o.song.id == top.song.id) won = true
                                    else { wrong += o.song.id; verdict = wrongLine(s, o, s.played.indexOfFirst { it.song.id == o.song.id }.coerceAtLeast(1) - 1) }
                                }
                            }
                        }
                    }
                }
            }
            Text(verdict, Modifier.padding(top = 16.dp).heightIn(min = 22.dp).semantics { liveRegion = LiveRegionMode.Polite }, ink, style = Cap)
        } else Reveal(s, top, calm, still)
    }
}

@Composable
private fun Pick(o: TopSong, tile: Dp, no: Boolean, calm: Boolean, onPick: () -> Unit) {
    val soft = MaterialTheme.colorScheme.onSurfaceVariant
    val press = remember { MutableInteractionSource() }
    val pressed by press.collectIsPressedAsState()
    val fade by animateFloatAsState(if (no) .28f else 1f, if (calm) snap() else tween(400), label = "pick")
    val shake = remember { Animatable(1f) }
    val scope = rememberCoroutineScope()
    val dp = LocalDensity.current.density
    Column(
        Modifier.width(tile).graphicsLayer {
            val t = shake.value
            // -6, 6, -3, 0 dp, a quarter of the 0.4 s each
            val x = when { t < .25f -> -6 * t / .25f; t < .5f -> -6 + 12 * (t - .25f) / .25f; t < .75f -> 6 - 9 * (t - .5f) / .25f; else -> -3 + 3 * (t - .75f) / .25f }
            translationX = x * dp; alpha = fade
        }.ix().clickable(press, null, enabled = !no, role = Role.Button) {
            onPick()
            if (!calm) scope.launch { shake.snapTo(0f); shake.animateTo(1f, tween(400, easing = LinearEasing)) }
        },
    ) {
        val k = if (pressed) .97f else 1f
        CoverArt(o.song.id, o.song.thumbnailUrl, o.song.thumbPath, Modifier.size(tile).graphicsLayer { scaleX = k; scaleY = k }, RoundedCornerShape(18.dp))
        Text(o.song.title, Modifier.padding(top = 9.dp), maxLines = 2, overflow = TextOverflow.Ellipsis, style = plain(15, 19, FontWeight.Bold))
        Text(cleanArtist(o.song.artist), Modifier.padding(top = 2.dp), soft, maxLines = 1, overflow = TextOverflow.Ellipsis, style = plain(13, 17))
    }
}

@Composable
private fun androidx.compose.foundation.layout.ColumnScope.Reveal(s: MuvynWrappedStats, top: TopSong, calm: Boolean, still: Boolean) {
    val accent = MaterialTheme.colorScheme.primary
    val soft = MaterialTheme.colorScheme.onSurfaceVariant
    val chrome = LocalChrome.current
    val playing = LocalNowPlaying.current?.let { it.id == top.song.id && it.playing } == true
    val grow = remember { Animatable(if (calm) 1f else 0f) }
    LaunchedEffect(grow) { grow.animateTo(1f, tween(600, easing = Ease)) }
    val shape = RoundedCornerShape(26.dp)
    Headline("You couldn't leave this one alone.", style = h(44f))
    Box(Modifier.weight(1f).fillMaxWidth().padding(top = 16.dp), Alignment.BottomCenter) {
        val preview = chrome.preview?.takeIf { !still }
        Box(
            Modifier.aspectRatio(1f, matchHeightConstraintsFirst = true).testTag("top_cover")
                .graphicsLayer { val k = .92f + .08f * grow.value; scaleX = k; scaleY = k; alpha = grow.value }
                .shadow(24.dp, shape, spotColor = Color(0xFF2E1A26), ambientColor = Color(0xFF2E1A26))
                .then(if (preview == null) Modifier else Modifier.ix().clickable(role = Role.Button, onClickLabel = if (playing) "Pause" else "Play") { preview(top.song) }),
        ) {
            CoverArt(top.song.id, top.song.thumbnailUrl, top.song.thumbPath, Modifier.fillMaxSize(), shape)
            if (preview != null) {
                if (playing && !calm) {
                    val p by rememberInfiniteTransition("preview").animateFloat(0f, 1f, infiniteRepeatable(tween(14_000, easing = LinearEasing), RepeatMode.Restart), "bar")
                    Box(
                        Modifier.align(Alignment.BottomStart).padding(start = 16.dp, end = 88.dp, bottom = 42.dp).fillMaxWidth().height(4.dp)
                            .clip(RoundedCornerShape(2.dp)).background(Color.White.copy(alpha = .3f)).drawBehind { drawRect(Color.White, size = Size(size.width * p, size.height)) },
                    )
                }
                Box(Modifier.align(Alignment.BottomEnd).padding(16.dp).size(56.dp).background(Color.White.copy(alpha = .92f), CircleShape), Alignment.Center) {
                    Icon(if (playing) Icons.Pause else Icons.Play, if (playing) "Pause ${top.song.title}" else "Play a preview of ${top.song.title}", Modifier.size(22.dp), Color(0xFF2E1A26))
                }
            }
        }
    }
    Column(Modifier.fillMaxWidth().padding(top = 18.dp)) {
        Text(top.song.title, maxLines = 2, overflow = TextOverflow.Ellipsis, style = plain(23, 26, FontWeight.ExtraBold).copy(letterSpacing = (-.46).sp))
        Text(cleanArtist(top.song.artist), color = soft, maxLines = 1, overflow = TextOverflow.Ellipsis, style = Cap)
    }
    val days = s.topSongSince?.let { ChronoUnit.DAYS.between(it, s.period.to).toInt() + 1 } ?: s.daySeconds.size
    Text(
        buildAnnotatedString {
            append("${plural(top.plays, "play")} in ${plural(days.coerceAtLeast(1), "day")}. ")
            withStyle(SpanStyle(color = accent, fontWeight = FontWeight.Bold)) { append(pace(top.plays, days.coerceAtLeast(1))) }
        },
        Modifier.padding(top = 14.dp), style = Cap,
    )
}

// 3 DAY: the cover holds the day

/** A title the way you'd say it: "So Easy (To Fall In Love)" is "So Easy". */
internal fun plainTitle(t: String): String = t.replace(Regex("""\s*[(\[].*$"""), "").substringBefore(" - ").trim().ifEmpty { t }

/** "You played it 16 times that day." */
internal fun dayTimes(n: Int) = "You played it ${when (n) { 1 -> "once"; 2 -> "twice"; else -> "${count(n)} times" }} that day."

@Composable
internal fun DayCard(s: MuvynWrappedStats, still: Boolean = false) {
    val day = s.obsession ?: return
    val calm = still || rememberNoMotion()
    key(s.period, calm) { Day(s, day, calm, still) }
}

@Composable
private fun Day(s: MuvynWrappedStats, day: ObsessionDay, calm: Boolean, still: Boolean) {
    val l = look()
    val accent = MaterialTheme.colorScheme.primary
    val ink = MaterialTheme.colorScheme.onBackground
    val soft = MaterialTheme.colorScheme.onSurfaceVariant
    Ink(CardId.DAY, ink)
    val preview = LocalChrome.current.preview?.takeIf { !still }
    val playing = LocalNowPlaying.current?.let { it.id == day.song.id && it.playing } == true
    // the evening light behind the words, from the mockup
    val light = if (l.dark) Color(0xFF1F2148).copy(alpha = .45f) else Color(0xFF6FB0EA).copy(alpha = .25f)
    val years = s.start.year != s.period.to.year
    val shape = RoundedCornerShape(16.dp)
    Column(
        Modifier.fillMaxSize().background(l.base(0xFF0B0B0C, 0xFFF4F5F7))
            .drawBehind {
                val c = Offset(size.width / 2, size.height * .62f)
                val r = size.width * 1.1f
                scale(1f, size.height * .6f / r, c) { drawCircle(Brush.radialGradient(0f to light, .72f to Color.Transparent, center = c, radius = r), r, c) }
            }
            .then(pagePadding()),
    ) {
        Headline(
            buildAnnotatedString {
                append(day.date.format(DateTimeFormatter.ofPattern(if (years) "d MMMM yyyy" else "d MMMM", english)) + " was your ")
                withStyle(SpanStyle(color = accent)) { append(plainTitle(day.song.title)) }
                append(" day.")
            },
            Modifier.rise(0, calm), maxLines = 4, overflow = TextOverflow.Ellipsis, style = h(40f),
        )
        Text(dayTimes(day.plays), Modifier.padding(top = 8.dp).rise(1, calm), soft, style = plain(18, 24))
        Box(Modifier.weight(1f).fillMaxWidth().padding(top = 16.dp), Alignment.BottomCenter) {
            Box(
                Modifier.aspectRatio(1f, matchHeightConstraintsFirst = true).rise(2, calm)
                    .shadow(30.dp, shape, ambientColor = Color.Black, spotColor = Color.Black).clip(shape).testTag("day_cover")
                    .then(if (preview == null) Modifier else Modifier.ix().clickable(role = Role.Button, onClickLabel = if (playing) "Pause" else "Play") { preview(day.song) }),
            ) {
                CoverArt(day.song.id, day.song.thumbnailUrl, day.song.thumbPath, Modifier.fillMaxSize())
                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color.Transparent, .5f to Color.Transparent, 1f to Color(0xB3000000))))
                Row(Modifier.align(Alignment.BottomStart).padding(start = 14.dp, bottom = 6.dp), Arrangement.spacedBy(8.dp)) {
                    Text(count(day.plays), Modifier.alignByBaseline(), accent, style = TextStyle(fontFamily = Albert, fontWeight = FontWeight.Black, fontSize = 104.sp, lineHeight = 94.sp, letterSpacing = (-5.2).sp, fontFeatureSettings = TABULAR))
                    Text(if (day.plays == 1) "play" else "plays", Modifier.alignByBaseline(), Color.White, style = plain(16, 22, FontWeight.Bold))
                }
                if (preview != null) Box(Modifier.align(Alignment.BottomEnd).padding(16.dp).size(56.dp).background(Color.White.copy(alpha = .92f), CircleShape), Alignment.Center) {
                    Icon(if (playing) Icons.Pause else Icons.Play, if (playing) "Pause ${day.song.title}" else "Play ${day.song.title}", Modifier.size(22.dp), Color(0xFF2E1A26))
                }
            }
        }
        Text(daySpan(day.startHours), Modifier.padding(top = 12.dp).heightIn(min = 44.dp), ink, style = plain(16, 22))
    }
}

// 4 HOURS: the nine most played, floating at their own depths

/**
 * Where each cover floats, by rank: centre x and y on a 316 by 410 stage, side (0: by its plays), turn in degrees, and depth
 * (nearer is more). A loose collage: covers overlap at their edges, but each one shows most of itself.
 */
private val Depths = listOf(
    Place(158f, 205f, 140f, 0f, 60f), Place(66f, 90f, 0f, -3f, 20f), Place(250f, 100f, 0f, 3f, 0f), Place(60f, 300f, 0f, 2f, -30f),
    Place(256f, 310f, 0f, -2f, -60f), Place(160f, 40f, 0f, 0f, -90f), Place(40f, 200f, 0f, 4f, -120f), Place(280f, 205f, 0f, -4f, -150f),
    Place(160f, 380f, 0f, 1f, -180f),
)

private class Place(val x: Float, val y: Float, val side: Float, val turn: Float, val z: Float)

/** "Your nine most played. Tap one." */
internal fun stackHint(n: Int) = if (n == 1) "Your most played. Tap it." else "Your ${word(n.toLong())} most played. Tap one."

private fun playsText(n: Int) = when (n) { 1 -> "played once"; 2 -> "played twice"; else -> "${count(n)} plays" }

@Composable
internal fun HoursCard(s: MuvynWrappedStats, still: Boolean = false) {
    val calm = still || rememberNoMotion()
    key(s.period, calm) { Hours(s, calm) }
}

@Composable
private fun Hours(s: MuvynWrappedStats, calm: Boolean) {
    val l = look()
    val accent = MaterialTheme.colorScheme.primary
    val ink = MaterialTheme.colorScheme.onBackground
    val soft = MaterialTheme.colorScheme.onSurfaceVariant
    Ink(CardId.HOURS, ink)
    val hours = (s.seconds / 3600.0).roundToInt()
    val total = if (hours >= 1) plural(hours, "hour") else plural(minutesOf(s.seconds), "minute")
    val songs = remember(s) { s.played.take(Depths.size) }
    var picked by remember { mutableStateOf<Int?>(null) }
    // the page takes its colour from the top song's cover
    val tint = rememberTint(s.topSong?.song)
    val dark = l.base(0xFF0B0B0C, 0xFFF4F5F7).luminance() < .5f
    val tone = tint?.let { if (dark) lerp(it, Color.Black, .45f) else lerp(it, Color.White, .55f) } ?: l.base(0xFF2E1A1C, 0xFFF5DFD8)
    val toneNow by animateColorAsState(tone, if (calm) snap() else tween(1200), label = "tone")
    Column(
        Modifier.fillMaxSize().background(l.base(0xFF0B0B0C, 0xFFF4F5F7))
            .drawBehind {
                val c = Offset(size.width / 2, size.height * .62f)
                val r = size.width * 1.2f
                scale(1f, size.height * .7f / r, c) { drawCircle(Brush.radialGradient(0f to toneNow, .75f to toneNow.copy(alpha = 0f), center = c, radius = r), r, c) }
            }
            .then(pagePadding()),
    ) {
        Text("All of it, together.", Modifier.rise(0, calm), soft, style = Cap)
        Headline(buildAnnotatedString { append(hoursLead(s.period)); withStyle(SpanStyle(color = accent)) { append("$total.") } }, Modifier.padding(top = 6.dp).rise(1, calm), style = h(46f))
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().padding(top = 12.dp), Alignment.Center) {
            if (songs.isNotEmpty()) DepthStack(songs, maxWidth, maxHeight, calm, picked) { picked = it }
        }
        val line = picked?.let { songs.getOrNull(it) }
        Text(
            if (line == null) AnnotatedString(stackHint(songs.size))
            else buildAnnotatedString {
                withStyle(SpanStyle(color = ink, fontWeight = FontWeight.Bold)) { append(line.song.title) }
                append(" · ${cleanArtist(line.song.artist)} · ")
                append(if (picked == 0) "${count(line.plays)} plays, ${songOfThe(s.period)}" else playsText(line.plays))
            },
            Modifier.padding(top = 12.dp).heightIn(min = 44.dp).semantics { liveRegion = LiveRegionMode.Polite }, soft, maxLines = 2, overflow = TextOverflow.Ellipsis, style = plain(16, 22),
        )
    }
}

/** How much bigger a layer at depth [z] looks to a camera 700 units away. */
private fun nearness(z: Float) = (700f / (700f - z)).coerceIn(.3f, 3f)

/**
 * The covers at their depths, drawn as a camera 700 units away sees them: the nearer, the bigger and brighter. The stack
 * floats slowly by itself; a tap lifts a cover out, and the one lifted before eases back.
 */
@Composable
private fun DepthStack(songs: List<TopSong>, width: Dp, height: Dp, calm: Boolean, picked: Int?, onPick: (Int) -> Unit) {
    val ink = MaterialTheme.colorScheme.onBackground
    val most = songs.first().plays.coerceAtLeast(1)
    val sides = songs.mapIndexed { i, t -> Depths[i].side.takeIf { it > 0f } ?: (80f + t.plays.toFloat() / most * 40f) }
    // where each cover rests as seen, so the whole stack is fitted between the words above and the buttons below
    val box = remember(songs) {
        var l = Float.MAX_VALUE; var t = Float.MAX_VALUE; var r = -Float.MAX_VALUE; var b = -Float.MAX_VALUE
        songs.indices.forEach { i ->
            val at = Depths[i]
            val k = nearness(at.z)
            val cx = at.x + (at.x - 158f) * (k - 1f)
            val cy = at.y + (at.y - 232f) * (k - 1f) * .5f
            val half = sides[i] * k / 2 + 12f
            l = minOf(l, cx - half); r = maxOf(r, cx + half); t = minOf(t, cy - half); b = maxOf(b, cy + half)
        }
        floatArrayOf(l, t, r - l, b - t)
    }
    val unit = minOf(width / box[2], height / box[3])
    // a slow float, a few degrees each way
    var drift by remember { mutableStateOf(Offset.Zero) }
    if (!calm) LaunchedEffect(Unit) {
        while (true) withInfiniteAnimationFrameMillis { t -> drift = Offset(sin(t / 3400f), cos(t / 4300f)) }
    }
    val enter = remember { Animatable(if (calm) 1f else 0f) }
    val total = 300 + 9 * 90 + 450f
    LaunchedEffect(enter) { enter.animateTo(1f, tween(total.toInt(), easing = LinearEasing)) }
    Box(Modifier.size(unit * box[2], unit * box[3]).testTag("depth_stack")) {
        songs.forEachIndexed { i, t ->
            key(t.song.id) {
                val at = Depths[i]
                val lift = i == picked
                val lifted by animateFloatAsState(if (lift) 1f else 0f, if (calm) snap() else tween(450, easing = Ease), label = "lift")
                val side = sides[i]
                val shape = RoundedCornerShape(10.dp)
                val far = maxOf(.45f, 1f + at.z / 700f)
                val start = (8 - i) * 90 + 300
                Box(
                    Modifier.offset(unit * (at.x - box[0] - side / 2), unit * (at.y - box[1] - side / 2)).size(unit * side)
                        // the lifted one on top, and the one easing back above the rest until it has landed
                        .zIndex(at.z + 1000f * lifted + if (lift) 2000f else 0f)
                        .graphicsLayer {
                            val p = ((enter.value * total - start) / 450f).coerceIn(0f, 1f)
                            val z = at.z + 70f * lifted
                            val k = nearness(z) * (.7f + .3f * Ease.transform(p)) * (1f + .08f * lifted)
                            // the float moves the far covers more than the near ones, so they slide past each other
                            translationX = ((at.x - 158f) * (nearness(z) - 1f) - drift.x * z * .05f) * unit.toPx()
                            translationY = ((at.y - 232f) * (nearness(z) - 1f) * .5f - drift.y * z * .03f) * unit.toPx()
                            scaleX = k; scaleY = k
                            rotationZ = at.turn * (1f - lifted)
                            alpha = p
                            shadowElevation = (8.dp + 14.dp * lifted).toPx(); this.shape = shape; clip = true
                            compositingStrategy = CompositingStrategy.Offscreen
                        }
                        .then(if (lift) Modifier.border(3.dp, ink, shape) else Modifier)
                        .ix().clickable(role = Role.Button, onClickLabel = "Name this song") { onPick(i) }
                        .testTag("hours_cover")
                        .semantics { contentDescription = t.song.title; if (lift) stateDescription = "Picked" },
                ) {
                    CoverArt(
                        t.song.id, t.song.thumbnailUrl, t.song.thumbPath,
                        Modifier.fillMaxSize().drawWithContent {
                            drawContent()
                            // the foil, as on the type card: a rainbow sheen that drifts with the float
                            val dir = Offset(.906f, .423f)
                            val shift = Offset(drift.x * size.width * .6f, drift.y * size.height * .6f)
                            drawRect(Brush.linearGradient(FoilColours, start = shift, end = shift + dir * size.maxDimension * 1.2f, tileMode = TileMode.Repeated), alpha = .35f, blendMode = BlendMode.Overlay)
                            drawRect(Color.Black, alpha = (1f - far) * (1f - lifted))
                        },
                        RoundedCornerShape(0.dp), large = i == 0,
                    )
                }
            }
        }
    }
}

// 5 SUN: the sky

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

/** Where the sun (or the moon, at night) is at hour [h], across a sky [w] by [ht], [pad] in from each side. */
private fun arcAt(h: Float, w: Float, ht: Float, pad: Float): Offset {
    val t = if (isDay(h)) (h - 6) / 12.5f else ((h - 18.5f + 24) % 24) / 11.5f
    // the low end stays a disc's width above the bottom, so the moon at 5 a.m. never dips into the words below
    val low = minOf(ht * .84f, ht - pad * .8f)
    val high = minOf(maxOf(ht * .24f, pad * .8f), low)
    return Offset(pad + (w - 2 * pad) * t, low - (low - high) * sin(PI.toFloat() * t))
}

@Composable
internal fun SunCard(s: MuvynWrappedStats, still: Boolean = false, hour: Float? = null) {
    val calm = still || rememberNoMotion()
    key(s.period, calm) { Sky(s, calm, hour) }
}

@Composable
private fun Sky(s: MuvynWrappedStats, calm: Boolean, hour: Float?) {
    val peak = s.hours.indices.maxByOrNull { s.hours[it] } ?: 0
    var hf by remember { mutableFloatStateOf(hour ?: if (calm) peak.toFloat() else 9f) }
    // an hour every 0.9 s, resting 2.6 s each time it reaches the busiest hour
    if (!calm) LaunchedEffect(Unit) {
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
    val ins = LocalPageInsets.current
    CompositionLocalProvider(LocalContentColor provides ink) {
        Column(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(top, bottom))).padding(top = ins.top, bottom = ins.bottom)) {
            Column(Modifier.padding(horizontal = 24.dp)) {
                Text("Turns out, you've got your own rhythm.", Modifier.rise(0, calm).graphicsLayer { alpha = .75f }, style = Cap)
                Headline(
                    buildAnnotatedString {
                        append("You're $article ")
                        withStyle(SpanStyle(fontFamily = BodoniBig, fontStyle = FontStyle.Italic, fontWeight = FontWeight.Bold, letterSpacing = (-1).sp)) { append(kind) }
                        append(" person.")
                    },
                    Modifier.padding(top = 6.dp).rise(1, calm), style = h(52f),
                )
            }
            BoxWithConstraints(
                // clipped and set a little lower, so the rays at noon stay clear of the headline
                // no taps of its own: a tap here moves the story on or back like on any page
                Modifier.padding(top = 14.dp).weight(1f).fillMaxWidth().clipToBounds().testTag("sky")
                    .semantics { contentDescription = "The sun across your day"; stateDescription = hourName(at.toInt()) },
            ) {
                val density = LocalDensity.current
                val w = with(density) { maxWidth.toPx() }
                val ht = with(density) { maxHeight.toPx() }
                val pad = with(density) { 40.dp.toPx() }
                val mark = arcAt(peak.toFloat(), w, ht, pad)
                val sun = arcAt(at, w, ht, pad)
                // "your hour" sits under its mark, or under the sun's rays while the sun is near it
                val clear = with(density) { 90.dp.toPx() }
                val below = with(density) { if ((sun - mark).getDistance() < clear) maxOf(mark.y + 9.dp.toPx(), sun.y + 48.dp.toPx()) else mark.y + 9.dp.toPx() }
                val labelY by animateFloatAsState(minOf(below, ht - with(density) { 22.dp.toPx() }), if (calm) snap() else tween(500, easing = Ease), label = "your hour")
                Canvas(Modifier.fillMaxSize()) {
                    if (starsOn > 0f) {
                        var seed = 3
                        fun rnd(): Float { seed = (seed * 9301 + 49297) % 233280; return seed / 233280f }
                        repeat(60) {
                            val a = .3f + rnd() * .6f
                            val x = rnd() * size.width; val y = rnd() * size.height * .8f; val r = (rnd() * 1.3f + .3f).dp.toPx()
                            drawCircle(Color.White, r, Offset(x, y), alpha = a * starsOn)
                        }
                    }
                    drawRect(ink.copy(alpha = .2f), Offset(0f, size.height * .84f), Size(size.width, 1.dp.toPx()))
                    drawCircle(ink.copy(alpha = .55f), 4.dp.toPx(), mark, style = Stroke(2.dp.toPx()))
                    val c = sun
                    if (isDay(at)) {
                        glowSun(c, 24.dp.toPx(), at)
                    } else {
                        drawCircle(Brush.radialGradient(.25f to Color(0x40DCE6FF), 1f to Color(0x00DCE6FF), center = c, radius = 80.dp.toPx()), 80.dp.toPx(), c)
                        val disc = Path().apply { addOval(androidx.compose.ui.geometry.Rect(c, 26.dp.toPx())) }
                        val bite = Path().apply { addOval(androidx.compose.ui.geometry.Rect(c + Offset(11.dp.toPx(), -7.dp.toPx()), 22.dp.toPx())) }
                        drawPath(Path.combine(PathOperation.Difference, disc, bite), Color(0xFFEEF0F6))
                    }
                }
                Text(
                    "your hour", Modifier.offset(with(density) { mark.x.toDp() } - 40.dp, with(density) { labelY.toDp() }).width(80.dp)
                        .graphicsLayer { alpha = .55f },
                    textAlign = TextAlign.Center, style = TextStyle(fontFamily = Marker, fontSize = 15.sp, lineHeight = 20.sp),
                )
            }
            Column(Modifier.padding(horizontal = 24.dp)) {
                Text(skyLine(s, at.toInt(), peak), Modifier.heightIn(min = 50.dp), style = plain(19, 25, FontWeight.Bold))
                val night = (s.nightShare * 100).roundToInt()
                if (night >= 1) Text(
                    "$night% of your plays started between midnight and 5 a.m. We see you.",
                    Modifier.padding(top = 8.dp).graphicsLayer { alpha = .78f }, style = plain(15, 21),
                )
            }
        }
    }
}

/** Lays its content out at full height and, when that is taller than the room, shrinks it to fit rather than cutting it off. */
internal fun Modifier.fitHeight() = layout { m, c ->
    val p = m.measure(c.copy(minHeight = 0, maxHeight = Constraints.Infinity))
    val h = if (c.hasBoundedHeight) minOf(p.height, c.maxHeight) else p.height
    val k = h.toFloat() / p.height.coerceAtLeast(1)
    layout(p.width, h) { p.placeWithLayer(0, (h - p.height) / 2) { scaleX = k; scaleY = k } }
}

// 6 MONTHS

/** Twelve months at most: the latest twelve that still hold [change]. */
internal fun shownMonths(m: List<MonthTop>, change: YearMonth?): List<MonthTop> {
    val i = m.indexOfFirst { it.month == change }.takeIf { it >= 0 } ?: m.size
    return m.drop(minOf(m.size - 12, i).coerceAtLeast(0)).take(12)
}

@Composable
internal fun MonthsCard(s: MuvynWrappedStats, still: Boolean = false) {
    if (s.months.isEmpty()) return
    val calm = still || rememberNoMotion()
    key(s.period, calm) { Months(s, calm) }
}

@Composable
private fun Months(s: MuvynWrappedStats, calm: Boolean) {
    val l = look()
    val soft = MaterialTheme.colorScheme.onSurfaceVariant
    Ink(CardId.MONTHS, MaterialTheme.colorScheme.onBackground)
    val rows = shownMonths(s.months, s.changeMonth)
    val years = rows.first().month.year != rows.last().month.year
    var open by remember { mutableIntStateOf(if (calm) rows.indexOfFirst { it.month == s.changeMonth }.coerceAtLeast(0) else 0) }
    var auto by remember { mutableStateOf(!calm) }
    // each month opens in turn by itself; a tap opens one and stops the run
    LaunchedEffect(auto) { while (auto && open < rows.lastIndex) { delay(2200); if (auto) open++ } }
    val tint = rememberTint(rows[open].song)
    val base = l.base(0xFF0B0B0C, 0xFFFFFFFF)
    val bg by animateColorAsState(
        tint?.let { if (l.dark) lerp(it, base, if (l.black) .75f else .55f) else lerp(it, Color.White, .88f) } ?: l.base(0xFF170F12, 0xFFF7ECE8),
        if (calm) snap() else tween(700), label = "month",
    )
    Column(Modifier.fillMaxSize().background(bg).then(pagePadding())) {
        Text("Zooming out, you had eras.", Modifier.rise(0, calm), soft, style = Cap)
        Headline("Your ${storySpan(s.period)}, one month at a time.", Modifier.padding(top = 6.dp).rise(1, calm), style = h(40f))
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().padding(top = 18.dp)) {
            val gap = 6.dp
            val n = rows.size
            val closed = minOf(48.dp, (maxHeight - gap * (n - 1)) / (n + 3))
            val wide = maxHeight - gap * (n - 1) - closed * (n - 1)
            Column(verticalArrangement = Arrangement.spacedBy(gap)) {
                rows.forEachIndexed { i, m ->
                    val height by animateDpAsState(if (i == open) wide else closed, if (calm) snap() else tween(600, easing = Ease), label = "strip")
                    MonthStrip(m, i == open, m.month == s.changeMonth, years, height, closed, calm) { auto = false; open = i }
                }
            }
        }
    }
}

@Composable
private fun MonthStrip(m: MonthTop, isOpen: Boolean, turn: Boolean, years: Boolean, height: Dp, closed: Dp, calm: Boolean, onOpen: () -> Unit) {
    val name = m.month.format(DateTimeFormatter.ofPattern(if (years) "MMMM ’yy" else "MMMM", english))
    val shade = Color(0xFF0A080A)
    Box(
        Modifier.fillMaxWidth().height(height).clip(RoundedCornerShape(14.dp)).ix().testTag(if (turn) "change_month" else "month")
            .clickable(role = Role.Button, onClickLabel = "Open $name", onClick = onOpen),
    ) {
        CoverArt(m.song.id, m.song.thumbnailUrl, m.song.thumbPath, Modifier.matchParentSize(), large = isOpen)
        Box(
            Modifier.matchParentSize().background(
                if (isOpen) Brush.verticalGradient(.35f to shade.copy(alpha = 0f), 1f to shade.copy(alpha = .7f))
                else Brush.horizontalGradient(listOf(shade.copy(alpha = .55f), shade.copy(alpha = .1f))),
            ),
        )
        val month = TextStyle(fontFamily = BodoniBig, fontStyle = FontStyle.Italic, fontWeight = FontWeight.Bold, color = Color.White)
        if (isOpen) {
            Column(Modifier.align(Alignment.BottomStart).padding(start = 16.dp, end = 16.dp, bottom = 18.dp)) {
                Text(name, style = month.copy(fontSize = 40.sp, lineHeight = 44.sp))
                Text(m.song.title, Modifier.padding(top = 4.dp), Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis, style = plain(26, 28, FontWeight.Black).copy(letterSpacing = (-.52).sp))
                Text(cleanArtist(m.song.artist), Modifier.graphicsLayer { alpha = .85f }, Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis, style = plain(15, 20))
            }
            if (turn) {
                val note by animateFloatAsState(1f, if (calm) snap() else tween(400, 300), label = "note")
                Text(
                    "your taste flipped here", Modifier.align(Alignment.TopEnd).padding(16.dp).rotate(-4f).graphicsLayer { alpha = note }, Color.White,
                    style = TextStyle(fontFamily = Marker, fontSize = 17.sp, lineHeight = 22.sp),
                )
            }
        } else {
            val size = minOf(24f, closed.value * .5f)
            Row(Modifier.align(Alignment.CenterStart).fillMaxWidth().padding(horizontal = 16.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                Text(name, maxLines = 1, style = month.copy(fontSize = size.sp, lineHeight = (size * 1.2f).sp))
                Text(
                    m.song.title, Modifier.weight(1f).graphicsLayer { alpha = .9f }, Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.End, style = plain(14, 18, FontWeight.Bold),
                )
            }
        }
    }
}

// 7 AGE: a cream page and a certificate

internal val Cream = Color(0xFFEFE6D6)
internal val CreamInk = Color(0xFF1D1813)
private val CreamSoft = Color(0xFF6D6256)

/** "90s", "2000s"; the 1900s keep all four digits. */
internal fun decadeName(d: Int) = if (d in 1910..1990) "${d % 100}s" else "${d}s"

internal fun topDecade(years: List<Int>): Int? = years.groupingBy { it / 10 * 10 }.eachCount().maxByOrNull { it.value }?.key

@Composable
internal fun AgeCard(s: MuvynWrappedStats, checked: Int, unchecked: Int, name: String = "", still: Boolean = false) {
    val calm = still || rememberNoMotion()
    // the age can arrive while the page is open, mid-lookup; it starts again then, so the age still counts up
    key(s.period, calm, s.age.age != null) { Age(s, checked, unchecked, name, calm) }
}

@Composable
private fun Age(s: MuvynWrappedStats, checked: Int, unchecked: Int, name: String, calm: Boolean) {
    Ink(CardId.AGE, CreamInk)
    val a = s.age
    val typical = a.typicalYear.takeIf { a.age != null }
    val serif = TextStyle(fontFamily = BodoniBig, fontWeight = FontWeight.Bold, fontSize = 44.sp, lineHeight = 45.sp, letterSpacing = (-.88).sp)
    val italic = SpanStyle(fontStyle = FontStyle.Italic)
    CompositionLocalProvider(LocalContentColor provides CreamInk) {
        Column(Modifier.fillMaxSize().background(Cream).then(pagePadding())) {
            Text("Last one.", Modifier.rise(0, calm), CreamSoft, style = Cap)
            Headline(
                if (typical != null) buildAnnotatedString { append("Your music sounds like "); withStyle(italic) { append("$typical.") } }
                else buildAnnotatedString { append("How old is "); withStyle(italic) { append("your music?") } },
                Modifier.padding(top = 6.dp).rise(1, calm), style = serif,
            )
            Box(Modifier.weight(1f).fillMaxWidth().padding(top = 10.dp), Alignment.BottomStart) {
                if (typical != null) Certificate(a.age!!, typical, a.oldestYear, topDecade(a.years), name, calm)
                else Column {
                    val done = checked.toFloat() / (checked + unchecked).coerceAtLeast(1)
                    Text(
                        "Checking song years: ${count(checked)} of ${count(checked + unchecked)}",
                        style = TextStyle(fontFamily = Albert, fontWeight = FontWeight.ExtraBold, fontSize = 24.sp, lineHeight = 28.sp, fontFeatureSettings = TABULAR),
                    )
                    Box(
                        Modifier.padding(top = 14.dp).fillMaxWidth().height(4.dp).testTag("years_progress").drawBehind {
                            val r = CornerRadius(size.height / 2)
                            drawRoundRect(CreamInk.copy(alpha = .16f), cornerRadius = r)
                            drawRoundRect(CreamInk, size = Size(size.width * done, size.height), cornerRadius = r)
                        },
                    )
                    Text("Needs 20 songs with a year.", Modifier.padding(top = 12.dp), CreamSoft, style = plain(15, 21))
                }
            }
            Text("Song years from MusicBrainz", Modifier.padding(top = 10.dp), CreamSoft, style = plain(12, 16))
        }
    }
}

@Composable
private fun Certificate(age: Int, typical: Int, oldest: Int?, decade: Int?, name: String, calm: Boolean) {
    val shown = countUp(age, calm, 300, 800)
    val shape = RoundedCornerShape(6.dp)
    val small = TextStyle(fontFamily = BodoniSmall, fontWeight = FontWeight.Bold)
    Column(
        Modifier.fitHeight().fillMaxWidth().rise(2, calm).shadow(16.dp, shape, ambientColor = Color(0x2E3C2814), spotColor = Color(0x2E3C2814))
            .background(Color(0xFFF8F1E3), shape)
            .drawBehind {
                val inset = 10.dp.toPx()
                drawRect(CreamInk.copy(alpha = .25f), Offset(inset, inset), Size(size.width - 2 * inset, size.height - 2 * inset), style = Stroke(1.5.dp.toPx()))
            }
            .padding(start = 22.dp, end = 22.dp, top = 22.dp, bottom = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // one line on any width: the letters shrink before the line would break
        BasicText(
            "CERTIFICATE OF LISTENING AGE", style = small.copy(color = CreamInk, fontSize = 15.sp, lineHeight = 20.sp, letterSpacing = 1.4.sp, textAlign = TextAlign.Center),
            maxLines = 1, autoSize = TextAutoSize.StepBased(minFontSize = 9.sp, maxFontSize = 15.sp, stepSize = .5.sp),
        )
        if (name.isNotEmpty()) Text(name, Modifier.padding(top = 10.dp), maxLines = 1, overflow = TextOverflow.Ellipsis, style = TextStyle(fontFamily = BodoniBig, fontStyle = FontStyle.Italic, fontSize = 34.sp, lineHeight = 40.sp))
        Text("If your music were a person, it would be", Modifier.padding(top = 8.dp), CreamSoft, textAlign = TextAlign.Center, style = plain(15, 22))
        Text(count(shown), Modifier.padding(top = 10.dp), style = TextStyle(fontFamily = BodoniBig, fontWeight = FontWeight.ExtraBold, fontSize = 96.sp, lineHeight = 86.sp, fontFeatureSettings = TABULAR))
        Text("years old.", color = CreamSoft, style = plain(15, 22))
        Row(
            Modifier.padding(top = 14.dp).fillMaxWidth().drawBehind { drawRect(CreamInk.copy(alpha = .16f), size = Size(size.width, 1.dp.toPx())) }.padding(top = 12.dp),
            Arrangement.spacedBy(8.dp),
        ) {
            listOf(oldest?.toString() to "oldest song", typical.toString() to "typical year", decade?.let(::decadeName) to "most songs").forEach { (v, label) ->
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(v ?: "–", style = small.copy(fontSize = 22.sp, lineHeight = 26.sp))
                    Text(label, color = CreamSoft, style = plain(12, 16))
                }
            }
        }
    }
}
