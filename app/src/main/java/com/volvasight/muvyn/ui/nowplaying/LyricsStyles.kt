package com.volvasight.muvyn.ui.nowplaying

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.volvasight.muvyn.data.LyricLine
import com.volvasight.muvyn.data.Lyrics
import com.volvasight.muvyn.data.LyricsStyle
import com.volvasight.muvyn.ui.Icons
import kotlin.math.abs
import kotlin.math.sin

/**
 * The one lyrics-style button, the same in the Poster and on the full lyrics page: it names the
 * style in use and opens the ten. The choice is kept in
 * Settings, so both places always agree.
 */
@Composable
internal fun LyricsStyleButton(style: LyricsStyle, onStyle: (LyricsStyle) -> Unit, modifier: Modifier = Modifier, plain: Boolean = false) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        Row(
            Modifier.clip(CircleShape).let { if (plain) it else it.background(Dim) }.clickable(role = Role.Button, onClickLabel = "Change lyrics style") { open = true }
                .semantics { contentDescription = "Lyrics style: ${style.label}" }
                .padding(start = 10.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
            Arrangement.spacedBy(2.dp), Alignment.CenterVertically,
        ) {
            // just the style's name: with translate/share/more beside it, a longer pill
            // squeezes the small cover row's title to nothing on the lyrics page
            Text(style.label, style = MaterialTheme.typography.labelLarge.copy(fontSize = 13.sp, fontWeight = FontWeight.SemiBold), maxLines = 1)
            Icon(Icons.Down, null, Modifier.size(14.dp), tint = Faint)
        }
        DropdownMenu(open, { open = false }) {
            // ten styles no longer fit every screen: the list scrolls inside the menu
            Column(Modifier.heightIn(max = 340.dp).verticalScroll(rememberScrollState())) {
            LyricsStyle.entries.forEach { s ->
                DropdownMenuItem(
                    text = { Text(s.label, fontWeight = if (s == style) FontWeight.Bold else FontWeight.Normal) },
                    onClick = { open = false; onStyle(s) },
                    modifier = Modifier.semantics { selected = s == style },
                )
            }
            }
        }
    }
}

/**
 * The word being sung right now, from [sungWords] light fractions: the one part-lit, else the
 * last fully lit. -1 when the line has no word times (every word shares the whole-line light),
 * so no style invents an active word. Railway and Impact share this, so both light per word.
 */
internal fun activeWordIndex(fractions: List<Float>, wordTimed: Boolean = false): Int {
    // Fractions alone cannot tell a word-timed line in the gap after its last word (every
    // fraction 1) from a line-timed line lit as a whole (also every fraction 1) — Kyra's
    // screenshot had every word white and no active pill. The caller knows from the data.
    val timed = wordTimed || fractions.any { it in 0.01f..0.99f } || fractions.toSet().size > 1
    if (!timed) return -1
    return fractions.indexOfFirst { it in 0.01f..0.99f }.takeIf { it >= 0 }
        ?: fractions.indexOfLast { it >= 1f }
}

/** What a styled view shows around the sung line: its words and light, the lines before and after, its translation. */
private data class StyledNow(
    val index: Int,
    val words: List<Pair<String, Float>>,
    val before: List<String>,
    val after: List<String>,
    val beforeWords: List<String> = emptyList(),
    val afterWords: List<String> = emptyList(),
    /** Stations before this line in the whole song, so Railway's track never jumps back. */
    val wordOffset: Int = 0,
    /** The line carries real word times, so a sung word may be singled out; never invented. */
    val wordTimed: Boolean = false,
)

/**
 * Railway, Impact and Night Glass over the one [sungWords] engine the Classic page and the Poster
 * already read — the same smoothed clock, the same whole-line light when a line has no word times
 * (never words spread by invention). [compact] is the Poster's smaller room; the full page shows
 * more lines around the sung one and tapping a line seeks to it ([onTapLine]).
 */
@Composable
internal fun StyledLyrics(
    style: LyricsStyle, lyrics: Lyrics, sung: () -> Long, playing: Boolean, speed: Float,
    translate: Boolean, compact: Boolean, modifier: Modifier = Modifier,
    centered: Boolean = false,
    onTapLine: ((LyricLine) -> Unit)? = null,
) {
    // a short room (the phone turned sideways) shows fewer, smaller lines around the sung
    // one, centred, instead of the portrait stack running off the top and bottom
    BoxWithConstraints(modifier) {
        StyledBody(style, lyrics, sung, playing, speed, translate, compact, centered, short = maxWidth > maxHeight || (!compact && maxHeight < 520.dp),
            modifier = Modifier.fillMaxSize(), onTapLine = onTapLine)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StyledBody(
    style: LyricsStyle, lyrics: Lyrics, sung: () -> Long, playing: Boolean, speed: Float,
    translate: Boolean, compact: Boolean, centered: Boolean, short: Boolean, modifier: Modifier = Modifier,
    onTapLine: ((LyricLine) -> Unit)? = null,
) {
    val timed = (lyrics as? Lyrics.Timed)?.lines
    val smooth = smoothPosition(sung, playing && timed != null, speed)
    val around = if (compact || short) 1 else 2
    // cumulative station counts, once per song: Railway's camera reads these every frame
    val wordOffsets = remember(timed) { var n = 0; timed?.map { val at = n; n += joinedWords(it).size; at }.orEmpty() }
    val now by remember(timed, smooth, around) {
        derivedStateOf {
            val lines = timed ?: return@derivedStateOf null
            if (lines.isEmpty()) return@derivedStateOf null
            val sungNow = sungWords(lines, smooth.value) ?: return@derivedStateOf null
            StyledNow(
                sungNow.index, sungNow.words,
                lines.subList(maxOf(0, sungNow.index - around), sungNow.index).map { it.text.trim() }.filter { it.isNotEmpty() },
                lines.drop(sungNow.index + 1).map { it.text.trim() }.filter { it.isNotEmpty() }.take(if (short) 2 else if (compact) 3 else 4),
                lines.getOrNull(sungNow.index - 1)?.let { joinedWords(it) }.orEmpty(),
                lines.getOrNull(sungNow.index + 1)?.let { joinedWords(it) }.orEmpty(),
                wordOffsets.getOrElse(sungNow.index) { 0 },
                lines[sungNow.index].words.isNotEmpty(),
            )
        }
    }
    val lineTexts = remember(timed) { timed?.map { it.text } }
    val translationState = remember(lineTexts, translate) { mutableStateOf<List<String>?>(null) }
    LaunchedEffect(lineTexts, translate) {
        translationState.value = if (translate && lineTexts != null) com.volvasight.muvyn.data.LyricsTranslate.translate(lineTexts) else null
    }
    val translation = now?.let { translationState.value?.getOrNull(it.index) }?.takeIf { it.isNotBlank() }
    val ink = LocalContentColor.current
    val accent = MaterialTheme.colorScheme.primary
    val big = MaterialTheme.typography.headlineMedium.copy(
        fontSize = if (short) 32.sp else if (compact) 36.sp else 40.sp,
        lineHeight = if (short) 40.sp else if (compact) 44.sp else 48.sp,
        fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.5).sp,
    )
    fun tap(index: Int): Modifier =
        if (onTapLine != null && timed != null) Modifier.clickable(role = Role.Button, onClickLabel = "Play from here") {
            timed.getOrNull(index)?.let(onTapLine)
        } else Modifier

    if (timed == null || now == null) {
        // plain lyrics have no sung line to style; they read as themselves, dimming down the page
        val plain = (lyrics as? Lyrics.Plain)?.lines?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()
        Column(modifier.fillMaxSize(), horizontalAlignment = if (centered) Alignment.CenterHorizontally else Alignment.Start) {
            plain.take(6).forEachIndexed { n, text ->
                Text(text, Modifier.padding(top = if (n == 0) 0.dp else 10.dp), style = big, textAlign = if (centered) androidx.compose.ui.text.style.TextAlign.Center else null,
                    color = ink.copy(alpha = if (n == 0) 1f else listOf(.5f, .38f, .27f, .18f, .12f)[n - 1]),
                    maxLines = 4, overflow = TextOverflow.Ellipsis)
            }
        }
        return
    }
    val current = now!!
    when (style) {
        LyricsStyle.Railway -> RailwayMetro(current, translation, ink, accent, compact, short, modifier.fillMaxSize(), tap(current.index))
        LyricsStyle.Impact -> Column(
            modifier.fillMaxSize(),
            horizontalAlignment = if (centered) Alignment.CenterHorizontally else Alignment.Start,
            // Poster keeps its top-anchored block; the full lyrics page centres Impact vertically
            verticalArrangement = if (compact) Arrangement.Top else Arrangement.Center,
        ) {
            // condensed, slanted, mixed sizes; the word being sung boxed in the accent.
            // No word times, no box: the whole line lights together, honestly.
            val active = activeWordIndex(current.words.map { it.second }, current.wordTimed)
            current.before.lastOrNull()?.let {
                Text(it.uppercase(), tap(current.index - 1).let { if (centered) it.fillMaxWidth() else it }, style = impactStyle(20.sp), color = ink.copy(alpha = .35f),
                    maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = if (centered) androidx.compose.ui.text.style.TextAlign.Center else null)
                Spacer(Modifier.height(14.dp))
            }
            FlowRow(
                tap(current.index).fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp, if (centered) Alignment.CenterHorizontally else Alignment.Start), verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                current.words.forEachIndexed { i, (word, light) ->
                    val size = if ((i + word.length) % 3 == 0) 40.sp else 30.sp
                    Box(
                        Modifier.graphicsLayer { rotationZ = if (i == active) -2f else 0f; scaleX = .88f }
                            .then(if (i == active) Modifier.clip(RoundedCornerShape(6.dp)).background(accent).padding(horizontal = 8.dp, vertical = 2.dp) else Modifier),
                    ) {
                        Text(
                            word.uppercase(), style = impactStyle(size),
                            color = if (i == active) MaterialTheme.colorScheme.onPrimary else lerp(ink.copy(alpha = .42f), ink, light),
                            maxLines = 1,
                        )
                    }
                }
            }
            // the translation sits well below the words, as Kyra asked
            if (translation != null) Text(
                translation, Modifier.padding(top = if (short) 16.dp else 40.dp),
                style = MaterialTheme.typography.bodyLarge.copy(fontSize = 16.sp, lineHeight = 22.sp, fontStyle = FontStyle.Italic),
                color = accent, maxLines = 3, overflow = TextOverflow.Ellipsis, textAlign = if (centered) androidx.compose.ui.text.style.TextAlign.Center else null,
            )
            current.after.take(if (short) 1 else 2).forEachIndexed { n, text ->
                Text(text.uppercase(), tap(current.index + 1 + n).padding(top = 16.dp).let { if (centered) it.fillMaxWidth() else it }, style = impactStyle(22.sp),
                    color = ink.copy(alpha = listOf(.38f, .22f)[n]), maxLines = 3, overflow = TextOverflow.Ellipsis, textAlign = if (centered) androidx.compose.ui.text.style.TextAlign.Center else null)
            }
        }
        LyricsStyle.Pop, LyricsStyle.Kinetic, LyricsStyle.Wave, LyricsStyle.Glitch ->
            WordStyle(style, current, translation, ink, accent, compact, short, centered, modifier.fillMaxSize(), ::tap)
        LyricsStyle.Drift -> DriftStyle(timed.orEmpty(), current, translation, ink, accent, compact, short, centered, modifier.fillMaxSize(), ::tap)
        LyricsStyle.Subtitle -> SubtitleStyle(current, translation, ink, accent, compact, short, modifier.fillMaxSize(), ::tap)
        else -> Column(modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = if (centered) Alignment.CenterHorizontally else Alignment.Start) {
            // Night Glass, to Kyra's sketch: the glass panel sits in the middle of the page
            // with the sung line sharp inside it, and the lines above and below are blurred
            // hard and dimmed almost away — one line in focus, not every line on show.
            val aroundStyle = big.copy(
                fontSize = if (compact || short) 28.sp else 32.sp,
                lineHeight = if (compact || short) 36.sp else 40.sp,
            )
            current.before.takeLast(2).forEachIndexed { n, text ->
                val steps = current.before.takeLast(2).size - n
                Text(text, tap(current.index - steps).padding(start = if (centered) 0.dp else 26.dp).nightBlur(steps).let { if (centered) it.fillMaxWidth() else it },
                    style = aroundStyle, color = ink.copy(alpha = if (steps == 1) .22f else .12f),
                    maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = if (centered) androidx.compose.ui.text.style.TextAlign.Center else null)
                Spacer(Modifier.height(16.dp))
            }
            Row(
                tap(current.index).fillMaxWidth().height(IntrinsicSize.Min)
                    .clip(RoundedCornerShape(18.dp))
                    .background(ink.copy(alpha = .07f))
                    .drawBehind {
                        drawRect(Brush.radialGradient(listOf(accent.copy(alpha = .26f), Color.Transparent),
                            Offset(size.width * .3f, size.height / 2), size.maxDimension * .7f))
                    }
                    .padding(horizontal = 16.dp, vertical = 18.dp),
            ) {
                // intrinsic row height: the accent bar follows the sung line inside the glass
                Box(Modifier.width(4.dp).fillMaxHeight().clip(RoundedCornerShape(2.dp)).background(accent))
                Column(Modifier.weight(1f).padding(start = 14.dp), horizontalAlignment = if (centered) Alignment.CenterHorizontally else Alignment.Start) {
                    Text(
                        androidx.compose.ui.text.buildAnnotatedString {
                            current.words.forEachIndexed { i, (word, light) ->
                                if (i > 0) append(" ")
                                withStyle(androidx.compose.ui.text.SpanStyle(color = lerp(ink.copy(alpha = .45f), ink, light))) { append(word) }
                            }
                        },
                        style = big.copy(
                            fontSize = if (short) 34.sp else if (compact) 36.sp else 38.sp,
                            lineHeight = if (short) 42.sp else if (compact) 44.sp else 46.sp,
                        ),
                        maxLines = 5, overflow = TextOverflow.Ellipsis, textAlign = if (centered) androidx.compose.ui.text.style.TextAlign.Center else null,
                        modifier = if (centered) Modifier.fillMaxWidth() else Modifier,
                    )
                    if (translation != null) Text(
                        translation, Modifier.padding(top = 10.dp),
                        style = MaterialTheme.typography.bodyLarge.copy(fontSize = 15.sp, lineHeight = 21.sp, fontStyle = FontStyle.Italic),
                        color = accent, maxLines = 3, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            current.after.take(2).forEachIndexed { n, text ->
                Text(text, tap(current.index + 1 + n).padding(top = 16.dp, start = if (centered) 0.dp else 26.dp).nightBlur(n + 1).let { if (centered) it.fillMaxWidth() else it },
                    style = aroundStyle, color = ink.copy(alpha = listOf(.22f, .12f)[n]),
                    maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = if (centered) androidx.compose.ui.text.style.TextAlign.Center else null)
            }
        }
    }
}

/**
 * Pop, Kinetic, Wave and Glitch: four word-at-a-time looks over the same [sungWords] light.
 * The sung word is the one [activeWordIndex] names; a line without word times has none, so
 * the whole line rests lit together and no word is singled out by invention.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WordStyle(
    style: LyricsStyle, current: StyledNow, translation: String?, ink: Color, accent: Color,
    compact: Boolean, short: Boolean, centered: Boolean, modifier: Modifier, tap: (Int) -> Modifier,
) {
    val active = activeWordIndex(current.words.map { it.second }, current.wordTimed)
    // continuous sung position in words, so Wave's crest travels instead of stepping
    val progress = if (active >= 0) active + smooth01(current.words[active].second) else -1f
    val base = if (short) 30.sp else if (compact) 34.sp else 38.sp
    Column(
        modifier, verticalArrangement = if (compact) Arrangement.Top else Arrangement.Center,
        horizontalAlignment = if (centered) Alignment.CenterHorizontally else Alignment.Start,
    ) {
        current.before.lastOrNull()?.let {
            Text(it, tap(current.index - 1).let { m -> if (centered) m.fillMaxWidth() else m },
                style = MaterialTheme.typography.headlineSmall.copy(fontSize = 20.sp, fontWeight = FontWeight.Bold),
                color = ink.copy(alpha = .32f), maxLines = 2, overflow = TextOverflow.Ellipsis,
                textAlign = if (centered) androidx.compose.ui.text.style.TextAlign.Center else null)
            Spacer(Modifier.height(16.dp))
        }
        FlowRow(
            tap(current.index).fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp, if (centered) Alignment.CenterHorizontally else Alignment.Start),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            current.words.forEachIndexed { i, (word, light) ->
                key(current.index, i) {
                    StyledWord(style, word, light, i == active, active < 0 || i < active, i, progress, ink, accent, base)
                }
            }
        }
        if (translation != null) Text(
            translation, Modifier.padding(top = if (short) 14.dp else 28.dp),
            style = MaterialTheme.typography.bodyLarge.copy(fontSize = 16.sp, lineHeight = 22.sp, fontStyle = FontStyle.Italic),
            color = accent, maxLines = 3, overflow = TextOverflow.Ellipsis,
            textAlign = if (centered) androidx.compose.ui.text.style.TextAlign.Center else null,
        )
        current.after.take(if (short) 1 else 2).forEachIndexed { n, text ->
            Text(text, tap(current.index + 1 + n).padding(top = 16.dp).let { m -> if (centered) m.fillMaxWidth() else m },
                style = MaterialTheme.typography.headlineSmall.copy(fontSize = 21.sp, fontWeight = FontWeight.Bold),
                color = ink.copy(alpha = listOf(.36f, .2f)[n]), maxLines = 2, overflow = TextOverflow.Ellipsis,
                textAlign = if (centered) androidx.compose.ui.text.style.TextAlign.Center else null)
        }
    }
}

/** One word in Pop/Kinetic/Wave/Glitch; [pop] springs when the word becomes the sung one. */
@Composable
private fun StyledWord(
    style: LyricsStyle, word: String, light: Float, active: Boolean, sung: Boolean,
    index: Int, progress: Float, ink: Color, accent: Color, base: androidx.compose.ui.unit.TextUnit,
) {
    // a soft spring overshoots a little, so Pop bounces and Kinetic lands with a wobble;
    // words whose source gives no end time switch light 0 to 1, and this is what flows them
    val pop by animateFloatAsState(
        if (active) 1f else 0f,
        spring(dampingRatio = .42f, stiffness = 320f), label = "word pop",
    )
    val colour = when {
        active && style != LyricsStyle.Pop -> accent
        sung -> ink
        else -> lerp(ink.copy(alpha = .28f), ink, light)
    }
    val textStyle = MaterialTheme.typography.headlineMedium.copy(
        fontSize = base, lineHeight = base * 1.18f, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.5).sp,
    )
    when (style) {
        LyricsStyle.Pop -> Box(
            Modifier.graphicsLayer {
                val k = (if (sung && !active) .92f else .82f) + .42f * pop
                scaleX = k; scaleY = k
            }.clip(RoundedCornerShape(50))
                .background(accent.copy(alpha = pop.coerceIn(0f, 1f)))
                .padding(horizontal = 12.dp, vertical = 3.dp),
        ) {
            Text(word, style = textStyle,
                color = if (active) MaterialTheme.colorScheme.onPrimary else colour, maxLines = 1)
        }
        LyricsStyle.Kinetic -> {
            // longer words carry more weight; each lands tilted, then straightens as it is sung
            val emphasis = .82f + minOf(word.length, 10) * .045f
            Text(
                word, style = textStyle.copy(fontSize = base * emphasis, lineHeight = base * emphasis * 1.18f),
                color = colour, maxLines = 1,
                modifier = Modifier.graphicsLayer {
                    val k = (if (sung) .94f else .72f) + .34f * pop
                    scaleX = k; scaleY = k
                    rotationZ = (if (index % 2 == 0) -5f else 4f) * (1f - pop.coerceIn(0f, 1f) * .75f)
                    translationY = -14f * pop * (1f - pop.coerceIn(0f, 1f)) * density
                },
            )
        }
        LyricsStyle.Wave -> Text(
            word, style = textStyle, color = colour, maxLines = 1,
            modifier = Modifier.graphicsLayer {
                // a crest centred on the sung word, travelling with the continuous progress
                val d = index - progress
                val envelope = if (progress < 0f) 0f else (1f - abs(d) / 4f).coerceIn(0f, 1f)
                translationY = (sin(d * 1.15f) * 11f * envelope).dp.toPx()
                val k = 1f + .16f * pop
                scaleX = k; scaleY = k
            },
        )
        else -> {
            // Glitch: red/cyan ghosts split off the sung word for its first moments, then settle
            val split = if (active) (1f - light * 2.2f).coerceIn(0f, 1f) else 0f
            val phase = (light * 24f).toInt()
            val dx = (if (phase % 2 == 0) 3.5f else -3.5f) * split
            Box {
                if (split > 0f) {
                    Text(word, style = textStyle, color = Color(0xFFFF3B5C).copy(alpha = .75f * split), maxLines = 1,
                        modifier = Modifier.offset(x = dx.dp))
                    Text(word, style = textStyle, color = Color(0xFF22D3EE).copy(alpha = .75f * split), maxLines = 1,
                        modifier = Modifier.offset(x = (-dx).dp))
                }
                Text(word, style = textStyle, color = colour, maxLines = 1,
                    modifier = Modifier.graphicsLayer {
                        translationX = dx * .4f * density
                        val k = 1f + .08f * pop
                        scaleX = k; scaleY = k
                    })
            }
        }
    }
}

/**
 * Drift: the sung line slides in from below while fading, the old one leaves upward —
 * whole lines moving, words lighting inside them from the same engine.
 */
@Composable
private fun DriftStyle(
    lines: List<LyricLine>, current: StyledNow, translation: String?, ink: Color, accent: Color,
    compact: Boolean, short: Boolean, centered: Boolean, modifier: Modifier, tap: (Int) -> Modifier,
) {
    val align = if (centered) Alignment.CenterHorizontally else Alignment.Start
    val textAlign = if (centered) androidx.compose.ui.text.style.TextAlign.Center else null
    Column(modifier, verticalArrangement = Arrangement.Center, horizontalAlignment = align) {
        AnimatedContent(
            targetState = current.index, label = "drift line",
            transitionSpec = {
                (slideInVertically(tween(520, easing = FastOutSlowInEasing)) { it / 3 } + fadeIn(tween(420))) togetherWith
                    (slideOutVertically(tween(420, easing = FastOutSlowInEasing)) { -it / 3 } + fadeOut(tween(300)))
            },
        ) { index ->
            // the leaving line keeps its own words while it slides out, fully lit behind
            val words = if (index == current.index) current.words
                else lines.getOrNull(index)?.let { line -> joinedWords(line).map { it to if (index < current.index) 1f else 0f } }.orEmpty()
            Text(
                androidx.compose.ui.text.buildAnnotatedString {
                    words.forEachIndexed { i, (word, light) ->
                        if (i > 0) append(" ")
                        withStyle(androidx.compose.ui.text.SpanStyle(color = lerp(ink.copy(alpha = .4f), ink, light))) { append(word) }
                    }
                },
                tap(index).fillMaxWidth(),
                style = MaterialTheme.typography.headlineMedium.copy(
                    fontSize = if (short) 32.sp else if (compact) 36.sp else 40.sp,
                    lineHeight = if (short) 40.sp else if (compact) 44.sp else 48.sp,
                    fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.5).sp,
                ),
                maxLines = 5, overflow = TextOverflow.Ellipsis, textAlign = textAlign,
            )
        }
        if (translation != null) Text(
            translation, Modifier.padding(top = 14.dp),
            style = MaterialTheme.typography.bodyLarge.copy(fontSize = 16.sp, lineHeight = 22.sp, fontStyle = FontStyle.Italic),
            color = accent, maxLines = 3, overflow = TextOverflow.Ellipsis, textAlign = textAlign,
        )
        current.after.take(if (short) 1 else 2).forEachIndexed { n, text ->
            Text(text, tap(current.index + 1 + n).padding(top = 18.dp).fillMaxWidth(),
                style = MaterialTheme.typography.headlineSmall.copy(fontSize = 21.sp, fontWeight = FontWeight.Bold),
                color = ink.copy(alpha = listOf(.34f, .18f)[n]), maxLines = 2, overflow = TextOverflow.Ellipsis,
                textAlign = textAlign)
        }
    }
}

/**
 * Subtitle: caption-style words appearing one by one in a dark pill low on the page, the
 * sung word in the accent. Words not reached yet hold their space invisibly, so the caption
 * never reflows; a line without word times appears whole, honestly.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SubtitleStyle(
    current: StyledNow, translation: String?, ink: Color, accent: Color,
    compact: Boolean, short: Boolean, modifier: Modifier, tap: (Int) -> Modifier,
) {
    val active = activeWordIndex(current.words.map { it.second }, current.wordTimed)
    Column(modifier, verticalArrangement = Arrangement.Bottom, horizontalAlignment = Alignment.CenterHorizontally) {
        current.after.firstOrNull()?.let {
            Text(it, tap(current.index + 1).padding(bottom = 14.dp),
                style = MaterialTheme.typography.bodyLarge.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold),
                color = ink.copy(alpha = .34f), maxLines = 2, overflow = TextOverflow.Ellipsis,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        }
        FlowRow(
            tap(current.index).clip(RoundedCornerShape(14.dp)).background(Color.Black.copy(alpha = .62f))
                .padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            current.words.forEachIndexed { i, (word, light) ->
                key(current.index, i) {
                    val shown = active < 0 || i <= active
                    val appear by animateFloatAsState(
                        if (shown) 1f else 0f, tween(180, easing = FastOutSlowInEasing), label = "subtitle word",
                    )
                    Text(
                        word,
                        style = MaterialTheme.typography.headlineSmall.copy(
                            fontSize = if (short) 24.sp else if (compact) 26.sp else 29.sp,
                            lineHeight = if (short) 30.sp else if (compact) 32.sp else 36.sp,
                            fontWeight = FontWeight.ExtraBold,
                        ),
                        color = (if (i == active) accent else Color.White).copy(alpha = appear),
                        maxLines = 1,
                        modifier = Modifier.graphicsLayer {
                            val k = .8f + .2f * appear
                            scaleX = k; scaleY = k
                            translationY = (1f - appear) * 8f * density
                        },
                    )
                }
            }
        }
        if (translation != null) Text(
            translation, Modifier.padding(top = 12.dp, start = 16.dp, end = 16.dp),
            style = MaterialTheme.typography.bodyLarge.copy(fontSize = 15.sp, lineHeight = 21.sp, fontStyle = FontStyle.Italic),
            color = accent, maxLines = 2, overflow = TextOverflow.Ellipsis,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
        Spacer(Modifier.height(if (short) 6.dp else 22.dp))
    }
}

private fun impactStyle(size: androidx.compose.ui.unit.TextUnit) = androidx.compose.ui.text.TextStyle(
    fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Black, fontStyle = FontStyle.Italic,
    fontSize = size, lineHeight = size * 1.12f, letterSpacing = (-0.5).sp,
)

/** Night Glass's distance blur: a step more for each line away from the sung one. */
private fun Modifier.nightBlur(steps: Int): Modifier = graphicsLayer {
    val px = steps.coerceIn(1, 4) * 5f * density
    renderEffect = BlurEffect(px, px, TileMode.Decal)
}


/** A line's whole words, syllables joined back as [sungWords] joins them; plain split without word times. */
internal fun joinedWords(line: com.volvasight.muvyn.data.LyricLine): List<String> {
    if (line.text.isBlank()) return listOf("♪")
    if (line.words.isEmpty()) return line.text.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
    val out = ArrayList<String>(); val text = StringBuilder()
    fun flush() { val t = text.toString().trim(); if (t.isNotEmpty()) out += t; text.clear() }
    for (w in line.words) { text.append(w.text); if (w.text.endsWith(' ') || w.text.endsWith('\n')) flush() }
    flush()
    return out.ifEmpty { line.text.trim().split(Regex("\\s+")).filter { it.isNotEmpty() } }
}

/**
 * Railway, MUVYN's own: a double rail with sleepers flowing through the whole song on one
 * continuous track — stations are diamonds, the sung word rides in a lime pill, and the line
 * snakes between two levels instead of resetting at every lyric line, so it stays and flows
 * on at a line's end rather than jumping back to its start. Neon-lime throughout; no rainbow
 * line colours. Clipped to its own pane, so in landscape it never spills over the artwork.
 * No word times, no lit station: the whole line rests centred, honestly.
 */
@Composable
private fun RailwayMetro(
    current: StyledNow, translation: String?, ink: Color, accent: Color,
    compact: Boolean, short: Boolean, modifier: Modifier = Modifier, tap: Modifier = Modifier,
) {
    val active = activeWordIndex(current.words.map { it.second }, current.wordTimed)
    // One global station count for the whole song: the camera target follows the fraction
    // of time inside the sung word, eased so it glides station to station instead of
    // stepping, and stays continuous across line changes. The animated value low-passes
    // the target, so even words whose source gives no end time (light switching 0 to 1)
    // flow instead of jumping; a seek far away snaps rather than travelling the song.
    val target = current.wordOffset + if (active >= 0) active + smooth01(current.words[active].second)
        else (current.words.size - 1).coerceAtLeast(0) / 2f
    val lastTarget = remember { mutableStateOf(target) }
    val camera by animateFloatAsState(
        target,
        if (abs(target - lastTarget.value) > 8f) snap() else tween(if (active >= 0) 240 else 650, easing = FastOutSlowInEasing),
        label = "railway camera",
    )
    androidx.compose.runtime.SideEffect { lastTarget.value = target }
    val rest = camera
    BoxWithConstraints(modifier.then(tap).clipToBounds()) {
        val w = maxWidth; val h = maxHeight
        // fixed spacing, never a function of this line's word count — that reset the track
        val spacing = if (short) 78.dp else if (compact) 84.dp else 96.dp
        val offscreen = -spacing
        val midY = h * if (short) .44f else .46f
        val rise = if (short) 54.dp else 70.dp
        // each line keeps its own level for the whole song, alternating, so nothing jumps
        fun levelY(line: Int) = if (((line % 2) + 2) % 2 == 0) midY - rise / 2 else midY + rise / 2
        data class Station(val x: androidx.compose.ui.unit.Dp, val y: androidx.compose.ui.unit.Dp, val word: String, val line: Int, val light: Float, val sung: Boolean)
        fun station(global: Int, word: String, line: Int, light: Float, sung: Boolean) =
            Station(w / 2 + spacing * (global - rest), levelY(line), word, line, light, sung)
        val stations = buildList {
            current.beforeWords.forEachIndexed { i, word ->
                add(station(current.wordOffset - current.beforeWords.size + i, word, current.index - 1, 1f, false))
            }
            current.words.forEachIndexed { i, (word, light) ->
                add(station(current.wordOffset + i, word, current.index, light, i == active))
            }
            current.afterWords.forEachIndexed { i, word ->
                add(station(current.wordOffset + current.words.size + i, word, current.index + 1, 0f, false))
            }
        }
        Canvas(Modifier.fillMaxSize()) {
            val px = { d: androidx.compose.ui.unit.Dp -> d.toPx() }
            fun segment(a: Station, b: Station, dy: Float): Path = Path().apply {
                moveTo(px(a.x), px(a.y) + dy)
                val bend = px(spacing) * .55f
                cubicTo(px(a.x) + bend, px(a.y) + dy, px(b.x) - bend, px(b.y) + dy, px(b.x), px(b.y) + dy)
            }
            for (i in 0 until stations.size - 1) {
                val a = stations[i]; val b = stations[i + 1]
                if (b.x < offscreen || a.x > w + spacing) continue
                // past rail rests half-lit, the rail ahead stays faint, and the segment
                // out of the sung word fills as that word is sung, so the flow is visible
                val lit = if (b.line == current.index) maxOf(b.light, if (a.sung) a.light else 0f) else 0f
                val colour = accent.copy(alpha = when {
                    b.line < current.index -> .45f
                    b.line > current.index -> .16f
                    current.wordTimed -> .16f + .84f * lit
                    else -> .40f
                })
                // the double rail
                drawPath(segment(a, b, -4.dp.toPx()), colour, style = Stroke(2.6.dp.toPx(), cap = StrokeCap.Round))
                drawPath(segment(a, b, 4.dp.toPx()), colour, style = Stroke(2.6.dp.toPx(), cap = StrokeCap.Round))
            }
            stations.forEach { st ->
                if (st.x < offscreen || st.x > w + spacing) return@forEach
                val c = Offset(px(st.x), px(st.y))
                // a sleeper under every station
                drawLine(ink.copy(alpha = .30f), Offset(c.x, c.y - 9.dp.toPx()), Offset(c.x, c.y + 9.dp.toPx()), 3.dp.toPx(), StrokeCap.Round)
                fun diamond(r: Float) = Path().apply {
                    moveTo(c.x, c.y - r); lineTo(c.x + r, c.y); lineTo(c.x, c.y + r); lineTo(c.x - r, c.y); close()
                }
                if (st.sung) {
                    // the glow swells as the word is sung, so the active station breathes
                    drawCircle(accent.copy(alpha = .18f + .22f * st.light), (20f + 10f * smooth01(st.light)).dp.toPx(), c)
                    drawCircle(accent.copy(alpha = .35f), 15.dp.toPx(), c)
                    drawPath(diamond(12.dp.toPx()), accent)
                    drawCircle(Color(0xFF101014), 3.5.dp.toPx(), c)
                } else {
                    val alpha = if (st.line == current.index) .30f + .70f * st.light else .38f
                    drawPath(diamond(7.dp.toPx()), Color.Black.copy(alpha = .55f))
                    drawPath(diamond(7.dp.toPx()), accent.copy(alpha = alpha), style = Stroke(2.4.dp.toPx()))
                    if (st.light >= 1f && st.line == current.index) drawCircle(accent, 2.2.dp.toPx(), c)
                }
            }
        }
        stations.forEach { st ->
            if (st.x < offscreen || st.x > w + spacing) return@forEach
            if (st.sung) {
                Box(
                    Modifier.offset(x = st.x - 60.dp, y = st.y + 16.dp).width(120.dp),
                    Alignment.Center,
                ) {
                    Text(
                        st.word,
                        Modifier.graphicsLayer { val k = 1f + .10f * smooth01(st.light); scaleX = k; scaleY = k }
                            .clip(RoundedCornerShape(50)).background(accent).padding(horizontal = 14.dp, vertical = 4.dp),
                        style = MaterialTheme.typography.titleMedium.copy(fontSize = 20.sp, fontWeight = FontWeight.ExtraBold),
                        color = MaterialTheme.colorScheme.onPrimary,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
            } else Text(
                st.word,
                Modifier.offset(x = st.x - 60.dp, y = st.y + 16.dp).width(120.dp),
                style = MaterialTheme.typography.titleMedium.copy(fontSize = 16.sp, fontWeight = FontWeight.SemiBold),
                color = when {
                    // not yet sung stays clearly dim; sung words come up to full ink
                    st.line == current.index && current.wordTimed -> lerp(ink.copy(alpha = .22f), ink, st.light)
                    st.line == current.index -> ink.copy(alpha = .92f)
                    else -> ink.copy(alpha = .32f)
                },
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
        }
        if (translation != null) Text(
            translation,
            Modifier.align(Alignment.BottomCenter).padding(horizontal = 24.dp, vertical = if (short) 4.dp else 14.dp),
            style = MaterialTheme.typography.bodyLarge.copy(fontSize = 15.sp, lineHeight = 21.sp, fontStyle = FontStyle.Italic),
            color = accent, maxLines = 2, overflow = TextOverflow.Ellipsis,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
    }
}
