package com.volvasight.muvyn.ui.nowplaying

import androidx.compose.animation.core.spring
import androidx.compose.animation.core.animateFloatAsState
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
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
 * style in use and opens the eight. The choice is kept in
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
            // eight styles do not fit every screen: the list scrolls inside the menu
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
 * so no style invents an active word from word times alone.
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

/**
 * The word a style singles out, whichever timing the line carries: real word times name
 * the sung word; a line-timed line walks one decoratively by [lineProgress], the same
 * walking word Pop/Kinetic/Drift/Wave/Glitch already follow. Impact read [activeWordIndex]
 * alone, so on a line-timed line every word shared one light fraction: part-lit together
 * at the line's start it boxed the first word, then fully lit it boxed none — Kyra saw
 * the accent box only ever on the first word. Decorative, never claimed as word sync.
 */
internal fun styledActiveIndex(fractions: List<Float>, wordTimed: Boolean, lineProgress: Float): Int {
    if (fractions.isEmpty()) return -1
    if (wordTimed) return activeWordIndex(fractions, wordTimed = true)
    return walkingWords(lineProgress, fractions.size).toInt().coerceIn(0, fractions.lastIndex)
}

/** What a styled view shows around the sung line: its words and light, the lines before and after, its translation. */
private data class StyledNow(
    val index: Int,
    val words: List<Pair<String, Float>>,
    val before: List<String>,
    val after: List<String>,
    /** The line carries real word times, so a sung word may be singled out from them. */
    val wordTimed: Boolean = false,
    /** 0..1 through this line's span to the next line; drives the decorative styles. */
    val lineProgress: Float = 0f,
    /** Milliseconds since this line started (negative before it), for staggered entrances. */
    val ageMs: Long = 0L,
)

/**
 * The styled lyrics over the one [sungWords] engine the Classic page and the Poster already
 * read — the same smoothed clock. Real word times light word by word; a line without them
 * still moves in Pop/Kinetic/Drift/Wave/Glitch, driven decoratively by [lineProgress]
 * (Kyra's line-timed video sat frozen when those styles waited for word times). That is
 * line progress, never claimed as word sync. [compact] is the Poster's smaller room; the
 * full page shows more lines around the sung one and tapping a line seeks to it ([onTapLine]).
 */
@Composable
internal fun StyledLyrics(
    style: LyricsStyle, lyrics: Lyrics, sung: () -> Long, playing: Boolean, speed: Float,
    translate: Boolean, compact: Boolean, modifier: Modifier = Modifier,
    /** Landscape with every button hidden: the words drop to the middle of their room,
     *  above the seekbar, instead of hugging the title (Kyra's red box). */
    cleanCenter: Boolean = false,
    onTapLine: ((LyricLine) -> Unit)? = null,
) {
    // a short room (the phone turned sideways) shows fewer, smaller lines around the sung
    // one, centred, instead of the portrait stack running off the top and bottom
    BoxWithConstraints(modifier) {
        StyledBody(style, lyrics, sung, playing, speed, translate, compact, style.centered, cleanCenter, short = maxWidth > maxHeight || (!compact && maxHeight < 520.dp),
            modifier = Modifier.fillMaxSize(), onTapLine = onTapLine)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StyledBody(
    style: LyricsStyle, lyrics: Lyrics, sung: () -> Long, playing: Boolean, speed: Float,
    translate: Boolean, compact: Boolean, centered: Boolean, cleanCenter: Boolean, short: Boolean, modifier: Modifier = Modifier,
    onTapLine: ((LyricLine) -> Unit)? = null,
) {
    val timed = (lyrics as? Lyrics.Timed)?.lines
    val smooth = smoothPosition(sung, playing && timed != null, speed)
    val around = if (compact || short) 1 else 2
    val now by remember(timed, smooth, around) {
        derivedStateOf {
            val lines = timed ?: return@derivedStateOf null
            if (lines.isEmpty()) return@derivedStateOf null
            val sungNow = sungWords(lines, smooth.value) ?: return@derivedStateOf null
            StyledNow(
                sungNow.index, sungNow.words,
                lines.subList(maxOf(0, sungNow.index - around), sungNow.index).map { it.text.trim() }.filter { it.isNotEmpty() },
                lines.drop(sungNow.index + 1).map { it.text.trim() }.filter { it.isNotEmpty() }.take(if (short) 2 else if (compact) 3 else 4),
                lines[sungNow.index].words.isNotEmpty(),
                lineProgress(lines, sungNow.index, smooth.value),
                smooth.value - lines[sungNow.index].atMs,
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
        Column(modifier.fillMaxSize(), verticalArrangement = if (cleanCenter) Arrangement.Center else Arrangement.Top, horizontalAlignment = if (centered) Alignment.CenterHorizontally else Alignment.Start) {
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
        LyricsStyle.Impact -> Column(
            modifier.fillMaxSize(),
            horizontalAlignment = if (centered) Alignment.CenterHorizontally else Alignment.Start,
            // Poster keeps its top-anchored block; the full lyrics page centres Impact vertically
            verticalArrangement = if (compact && !cleanCenter) Arrangement.Top else Arrangement.Center,
        ) {
            // condensed, slanted, mixed sizes; the word being sung boxed in the accent.
            // Line-timed lines walk the box by line progress like the other styles, so it
            // visits every word instead of flashing on the first and vanishing.
            val active = styledActiveIndex(current.words.map { it.second }, current.wordTimed, current.lineProgress)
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
            WordStyle(style, current, translation, ink, accent, compact, short, centered, cleanCenter, modifier.fillMaxSize(), ::tap)
        LyricsStyle.Drift -> DriftStyle(current, translation, ink, accent, compact, short, centered, modifier.fillMaxSize(), ::tap)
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
 * Pop, Kinetic, Wave and Glitch: four word-at-a-time looks. Real word times name the sung
 * word ([activeWordIndex]); a line-timed line instead walks a decorative word through the
 * line by [StyledNow.lineProgress], with staggered entrances from the line's age — Kyra's
 * line-timed video sat frozen when these styles waited for word times that were not there.
 * Decorative, never claimed as word sync.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WordStyle(
    style: LyricsStyle, current: StyledNow, translation: String?, ink: Color, accent: Color,
    compact: Boolean, short: Boolean, centered: Boolean, cleanCenter: Boolean, modifier: Modifier, tap: (Int) -> Modifier,
) {
    // word times only: on a line-timed line every fraction is one shared light, which
    // activeWordIndex would read as the first word part-lit at the line's start
    val timedActive = if (current.wordTimed) activeWordIndex(current.words.map { it.second }, wordTimed = true) else -1
    // continuous position in words: real word times when they exist, else the line's
    // progress walked across its words, so every style keeps moving either way
    val progress = when {
        timedActive >= 0 -> timedActive + smooth01(current.words[timedActive].second)
        current.wordTimed -> -1f
        else -> walkingWords(current.lineProgress, current.words.size)
    }
    val active = when {
        timedActive >= 0 -> timedActive
        current.wordTimed -> -1
        else -> progress.toInt().coerceIn(0, (current.words.size - 1).coerceAtLeast(0))
    }
    val local = if (active >= 0) (progress - active).coerceIn(0f, 1f) else 0f
    val base = if (short) 30.sp else if (compact) 34.sp else 38.sp
    Column(
        modifier, verticalArrangement = if (compact && !cleanCenter) Arrangement.Top else Arrangement.Center,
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
                    StyledWord(style, word, light, i == active, active >= 0 && i < active, i, progress, local,
                        current.ageMs, current.wordTimed, ink, accent, base)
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

/**
 * One word in Pop/Kinetic/Wave/Glitch. Word-timed lines spring on the sung word as before;
 * line-timed lines bounce each word in staggered from the line's age and grow the walking
 * word by its local progress, so the line is visibly alive for its whole span.
 */
@Composable
private fun StyledWord(
    style: LyricsStyle, word: String, light: Float, active: Boolean, sung: Boolean,
    index: Int, progress: Float, local: Float, ageMs: Long, wordTimed: Boolean,
    ink: Color, accent: Color, base: androidx.compose.ui.unit.TextUnit,
) {
    val pop by animateFloatAsState(
        if (active) 1f else 0f,
        spring(dampingRatio = .42f, stiffness = 320f), label = "word pop",
    )
    // staggered bounce-in on line-timed lines; word-timed lines keep their spring alone
    // before the first line (age negative) the words simply rest visible, not invisible
    val enter = if (wordTimed || ageMs < 0) 1f else bounce01(entranceFraction(ageMs, index))
    val enterAlpha = if (wordTimed || ageMs < 0) 1f else entranceFraction(ageMs, index)
    // the walking word swells through its slice of the line, then hands over
    val swell = if (active && !wordTimed) sin(local * 3.14159f) else 0f
    val colour = when {
        active -> accent
        sung -> ink
        wordTimed -> lerp(ink.copy(alpha = .28f), ink, light)
        else -> ink.copy(alpha = .34f)
    }
    val textStyle = MaterialTheme.typography.headlineMedium.copy(
        fontSize = base, lineHeight = base * 1.18f, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.5).sp,
    )
    when (style) {
        // no pill behind the word, at Kyra's word: the active word stands out by accent
        // colour and a bigger zoom instead
        LyricsStyle.Pop -> Text(
            word, style = textStyle, color = colour, maxLines = 1,
            modifier = Modifier.graphicsLayer {
                val k = ((if (sung && !active) .92f else .82f) + .58f * pop + .22f * swell) * (.55f + .45f * enter)
                scaleX = k; scaleY = k
                alpha = enterAlpha
                translationY = (1f - enter) * 16f * density
            },
        )
        LyricsStyle.Kinetic -> {
            // longer words carry more weight; each bounces in tilted, straightens as it is walked
            val emphasis = .82f + minOf(word.length, 10) * .045f
            Text(
                word, style = textStyle.copy(fontSize = base * emphasis, lineHeight = base * emphasis * 1.18f),
                color = colour, maxLines = 1,
                modifier = Modifier.graphicsLayer {
                    val k = ((if (sung) .94f else .72f) + .34f * pop + .14f * swell) * (.5f + .5f * enter)
                    scaleX = k; scaleY = k
                    alpha = enterAlpha
                    rotationZ = (if (index % 2 == 0) -5f else 4f) * (1f - maxOf(pop, enterAlpha) * .75f)
                    translationY = ((1f - enter) * 26f - 14f * pop * (1f - pop.coerceIn(0f, 1f))) * density
                },
            )
        }
        LyricsStyle.Wave -> Text(
            word, style = textStyle, color = colour, maxLines = 1,
            modifier = Modifier.graphicsLayer {
                // a crest centred on the walking/sung word, travelling with the continuous
                // progress; on line-timed lines the progress walks the whole span, so the
                // wave never rests
                val d = index - progress
                val envelope = if (progress < 0f) 0f else (1f - abs(d) / 4f).coerceIn(0f, 1f)
                translationY = (sin(d * 1.15f) * 11f * envelope + (1f - enter) * 14f).dp.toPx()
                alpha = enterAlpha
                val k = (1f + .16f * pop + .10f * swell) * (.7f + .3f * enter)
                scaleX = k; scaleY = k
            },
        )
        else -> {
            // Glitch: red/cyan ghosts split off the walking word as it turns over, with a
            // short pulse every 900 ms on line-timed lines so long lines keep twitching
            val split = if (!active) 0f
                else if (wordTimed) (1f - light * 2.2f).coerceIn(0f, 1f)
                else glitchSplit(local, ageMs)
            val phase = if (wordTimed) (light * 24f).toInt() else (ageMs / 70L).toInt()
            val dx = (if (phase % 2 == 0) 3.5f else -3.5f) * split
            Box(Modifier.graphicsLayer { alpha = enterAlpha; translationY = (1f - enter) * 10f * density }) {
                if (split > 0f) {
                    Text(word, style = textStyle, color = Color(0xFFFF3B5C).copy(alpha = .75f * split), maxLines = 1,
                        modifier = Modifier.offset(x = dx.dp))
                    Text(word, style = textStyle, color = Color(0xFF22D3EE).copy(alpha = .75f * split), maxLines = 1,
                        modifier = Modifier.offset(x = (-dx).dp))
                }
                Text(word, style = textStyle, color = colour, maxLines = 1,
                    modifier = Modifier.graphicsLayer {
                        translationX = dx * .4f * density
                        val k = 1f + .08f * pop + .06f * swell
                        scaleX = k; scaleY = k
                    })
            }
        }
    }
}

/**
 * Drift: the sung line rises in word by word, staggered, the walking word in the accent.
 * Only the current line is ever drawn — the old AnimatedContent kept the leaving line on
 * screen under the new one, and Kyra's video showed the two overlapping.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DriftStyle(
    current: StyledNow, translation: String?, ink: Color, accent: Color,
    compact: Boolean, short: Boolean, centered: Boolean, modifier: Modifier, tap: (Int) -> Modifier,
) {
    val align = if (centered) Alignment.CenterHorizontally else Alignment.Start
    val textAlign = if (centered) androidx.compose.ui.text.style.TextAlign.Center else null
    // word times only: on a line-timed line every fraction is one shared light, which
    // activeWordIndex would read as the first word part-lit at the line's start
    val timedActive = if (current.wordTimed) activeWordIndex(current.words.map { it.second }, wordTimed = true) else -1
    val progress = when {
        timedActive >= 0 -> timedActive + smooth01(current.words[timedActive].second)
        current.wordTimed -> -1f
        else -> walkingWords(current.lineProgress, current.words.size)
    }
    val active = when {
        timedActive >= 0 -> timedActive
        current.wordTimed -> -1
        else -> progress.toInt().coerceIn(0, (current.words.size - 1).coerceAtLeast(0))
    }
    val local = if (active >= 0) (progress - active).coerceIn(0f, 1f) else 0f
    val base = if (short) 32.sp else if (compact) 36.sp else 40.sp
    Column(modifier, verticalArrangement = Arrangement.Center, horizontalAlignment = align) {
        current.before.lastOrNull()?.let {
            Text(it, tap(current.index - 1).fillMaxWidth(),
                style = MaterialTheme.typography.headlineSmall.copy(fontSize = 20.sp, fontWeight = FontWeight.Bold),
                color = ink.copy(alpha = .30f), maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = textAlign)
            Spacer(Modifier.height(16.dp))
        }
        FlowRow(
            tap(current.index).fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp, if (centered) Alignment.CenterHorizontally else Alignment.Start),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            current.words.forEachIndexed { i, (word, light) ->
                key(current.index, i) {
                    val enter = if (current.ageMs < 0) 1f else bounce01(entranceFraction(current.ageMs, i))
                    val enterAlpha = if (current.ageMs < 0) 1f else entranceFraction(current.ageMs, i)
                    val swell = if (i == active && !current.wordTimed) sin(local * 3.14159f) else 0f
                    Text(
                        word,
                        style = MaterialTheme.typography.headlineMedium.copy(
                            fontSize = base, lineHeight = base * 1.2f,
                            fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.5).sp,
                        ),
                        color = when {
                            i == active -> accent
                            current.wordTimed -> lerp(ink.copy(alpha = .4f), ink, light)
                            active >= 0 && i < active -> ink
                            else -> ink.copy(alpha = .42f)
                        },
                        maxLines = 1,
                        modifier = Modifier.graphicsLayer {
                            alpha = enterAlpha
                            translationY = (1f - enter) * 28f * density
                            val k = 1f + .12f * swell
                            scaleX = k; scaleY = k
                        },
                    )
                }
            }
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
