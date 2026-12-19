package com.volvasight.muvyn.ui.nowplaying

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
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

/**
 * The one lyrics-style button, the same in the Poster and on the full lyrics page: it names the
 * style in use and opens the four — Classic, Railway, Impact, Night Glass. The choice is kept in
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

/**
 * The word being sung right now, from [sungWords] light fractions: the one part-lit, else the
 * last fully lit. -1 when the line has no word times (every word shares the whole-line light),
 * so no style invents an active word. Railway and Impact share this, so both light per word.
 */
internal fun activeWordIndex(fractions: List<Float>): Int {
    val wordTimed = fractions.any { it in 0.01f..0.99f } || fractions.toSet().size > 1
    if (!wordTimed) return -1
    return fractions.indexOfFirst { it in 0.01f..0.99f }.takeIf { it >= 0 }
        ?: fractions.indexOfLast { it >= 1f }
}

/** What a styled view shows around the sung line: its words and light, the lines before and after, its translation. */
private data class StyledNow(
    val index: Int,
    val words: List<Pair<String, Float>>,
    val before: List<String>,
    val after: List<String>,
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
    val now by remember(timed, smooth, around) {
        derivedStateOf {
            val lines = timed ?: return@derivedStateOf null
            if (lines.isEmpty()) return@derivedStateOf null
            val sungNow = sungWords(lines, smooth.value) ?: return@derivedStateOf null
            StyledNow(
                sungNow.index, sungNow.words,
                lines.subList(maxOf(0, sungNow.index - around), sungNow.index).map { it.text.trim() }.filter { it.isNotEmpty() },
                lines.drop(sungNow.index + 1).map { it.text.trim() }.filter { it.isNotEmpty() }.take(if (short) 2 else if (compact) 3 else 4),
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
        LyricsStyle.Railway -> Row(modifier.fillMaxSize()) {
            // the rail down the left: a station per line shown, the glowing dot travelling
            // down it word by word with the sung line, like Impact's boxed word
            val active = activeWordIndex(current.words.map { it.second })
            val lit = if (current.words.isEmpty()) 0f
                else current.words.sumOf { it.second.toDouble() }.toFloat() / current.words.size
            val stations = current.before.size + 1 + current.after.size
            Canvas(Modifier.width(30.dp).fillMaxHeight()) {
                val x = size.width / 2
                drawLine(ink.copy(alpha = .25f), Offset(x, 8.dp.toPx()), Offset(x, size.height - 8.dp.toPx()), 3.dp.toPx())
                val span = size.height - 16.dp.toPx()
                fun stationY(k: Int) = 8.dp.toPx() + span * if (stations <= 1) 0f else k.toFloat() / (stations - 1)
                for (k in 0 until stations) {
                    val active = k == current.before.size
                    drawCircle(if (active) accent else ink.copy(alpha = .4f), if (active) 5.dp.toPx() else 3.5.dp.toPx(), Offset(x, stationY(k)))
                }
                val from = stationY(current.before.size)
                val to = stationY(minOf(current.before.size + 1, stations - 1))
                val y = from + (to - from) * lit
                drawCircle(accent.copy(alpha = .35f), 11.dp.toPx(), Offset(x, y))
                drawCircle(accent, 6.dp.toPx(), Offset(x, y))
                drawCircle(Color.White, 2.5.dp.toPx(), Offset(x, y))
            }
            Column(Modifier.weight(1f).fillMaxHeight().padding(start = 6.dp), verticalArrangement = if (short) Arrangement.Center else Arrangement.Top, horizontalAlignment = if (centered) Alignment.CenterHorizontally else Alignment.Start) {
                current.before.forEachIndexed { n, text ->
                    Text(text, tap(current.index - current.before.size + n).let { if (centered) it.fillMaxWidth() else it }, style = big, color = ink.copy(alpha = .35f),
                        maxLines = 3, overflow = TextOverflow.Ellipsis, textAlign = if (centered) androidx.compose.ui.text.style.TextAlign.Center else null)
                    Spacer(Modifier.height(12.dp))
                }
                Text(
                    androidx.compose.ui.text.buildAnnotatedString {
                        current.words.forEachIndexed { i, (word, light) ->
                            if (i > 0) append(" ")
                            // per word, unmistakably: the word being sung boxed in the full
                            // accent (Impact's box, on the rail), sung words full ink, words
                            // to come barely there — the old soft wash over a .32-alpha ramp
                            // still read as the whole line lighting at once on Kyra's phone
                            withStyle(
                                if (i == active) androidx.compose.ui.text.SpanStyle(
                                    color = MaterialTheme.colorScheme.onPrimary, background = accent,
                                ) else androidx.compose.ui.text.SpanStyle(
                                    color = lerp(ink.copy(alpha = .18f), ink, light),
                                )
                            ) { append(if (i == active) " $word " else word) }
                        }
                    },
                    tap(current.index).let { if (centered) it.fillMaxWidth() else it }, style = big, maxLines = 5, overflow = TextOverflow.Ellipsis, textAlign = if (centered) androidx.compose.ui.text.style.TextAlign.Center else null,
                )
                if (translation != null) Text(
                    translation, Modifier.padding(top = 10.dp),
                    style = MaterialTheme.typography.bodyLarge.copy(fontSize = 15.sp, lineHeight = 21.sp, fontStyle = FontStyle.Italic),
                    color = accent, maxLines = 3, overflow = TextOverflow.Ellipsis, textAlign = if (centered) androidx.compose.ui.text.style.TextAlign.Center else null,
                )
                current.after.forEachIndexed { n, text ->
                    Text(text, tap(current.index + 1 + n).padding(top = 12.dp).let { if (centered) it.fillMaxWidth() else it }, style = big,
                        color = ink.copy(alpha = listOf(.38f, .27f, .18f, .12f)[n]), maxLines = 3, overflow = TextOverflow.Ellipsis, textAlign = if (centered) androidx.compose.ui.text.style.TextAlign.Center else null)
                }
            }
        }
        LyricsStyle.Impact -> Column(
            modifier.fillMaxSize(),
            horizontalAlignment = if (centered) Alignment.CenterHorizontally else Alignment.Start,
            // Poster keeps its top-anchored block; the full lyrics page centres Impact vertically
            verticalArrangement = if (compact) Arrangement.Top else Arrangement.Center,
        ) {
            // condensed, slanted, mixed sizes; the word being sung boxed in the accent.
            // No word times, no box: the whole line lights together, honestly.
            val active = activeWordIndex(current.words.map { it.second })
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

private fun impactStyle(size: androidx.compose.ui.unit.TextUnit) = androidx.compose.ui.text.TextStyle(
    fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Black, fontStyle = FontStyle.Italic,
    fontSize = size, lineHeight = size * 1.12f, letterSpacing = (-0.5).sp,
)

/** Night Glass's distance blur: a step more for each line away from the sung one. */
private fun Modifier.nightBlur(steps: Int): Modifier = graphicsLayer {
    val px = steps.coerceIn(1, 4) * 5f * density
    renderEffect = BlurEffect(px, px, TileMode.Decal)
}
