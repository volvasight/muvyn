package com.volvasight.muvyn.ui.nowplaying

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.volvasight.muvyn.data.ChordLine
import com.volvasight.muvyn.data.ChordLineKind
import com.volvasight.muvyn.data.ChordSheet
import com.volvasight.muvyn.data.transposeChord

/** Opens [url] in the browser; quietly does nothing when no app can, rather than crashing the player. */
private fun openInBrowser(context: Context, url: String) {
    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
}

/**
 * The Chord switch in the lyrics panel: off (the usual state) shows the synced lyrics on their own, on adds the
 * song's chords in a small row over each synced line. Turning it on is what starts the chord lookup — nothing is
 * asked before that.
 */
@Composable
internal fun ChordToggle(on: Boolean, onToggle: (Boolean) -> Unit) {
    val pill = RoundedCornerShape(50)
    Row(
        Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp).clip(pill)
            .then(if (on) Modifier.background(Dim) else Modifier.border(1.dp, Faint.copy(alpha = .45f), pill))
            .toggleable(value = on, role = Role.Switch, onValueChange = onToggle)
            .semantics { contentDescription = "Chords" }
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "Chord",
            style = MaterialTheme.typography.labelLarge.copy(fontSize = 14.sp, fontWeight = FontWeight.SemiBold),
            color = if (on) LocalContentColor.current else Faint,
        )
    }
}

/** Searches the web for this song's chords, for when the lookup came back with none. */
private fun searchChordsOnWeb(context: Context, title: String, artist: String) {
    val query = Uri.encode(listOf(artist, title, "chord").filter { it.isNotBlank() }.joinToString(" "))
    openInBrowser(context, "https://www.google.com/search?q=$query")
}

/**
 * Over the progress bar while the Chord switch is on, in place of the lyrics timing row: the switch itself (so it
 * can always be turned back off) and, once a sheet is found, transposing by semitones and where the sheet came
 * from, opening it in the browser. Until then a short status stands there instead — the synced lyrics above keep
 * showing either way — with try again and a web search when the lookup found nothing.
 */
@Composable
internal fun ChordControlsRow(
    chords: ChordUi, transpose: Int, onTranspose: (Int) -> Unit, onToggle: (Boolean) -> Unit,
    title: String = "", artist: String = "", onRetry: () -> Unit = {}, modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val sheet = (chords as? ChordUi.Ready)?.sheet
    Row(modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        ChordToggle(on = true, onToggle = onToggle)
        if (sheet == null) {
            Text(
                when (chords) {
                    ChordUi.NotFound -> "No chords found"
                    ChordUi.Failed -> "Couldn't load chords"
                    // Loading, and the brief Off while the screen tells the view model the toggle is on
                    else -> "Looking for chords…"
                },
                Modifier.weight(1f).padding(start = 12.dp),
                style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp), color = Faint,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            if (chords == ChordUi.NotFound || chords == ChordUi.Failed) {
                TextButton(onRetry, contentPadding = PaddingValues(horizontal = 8.dp)) { Text("Try again", color = LocalContentColor.current, maxLines = 1) }
                TextButton({ searchChordsOnWeb(context, title, artist) }, contentPadding = PaddingValues(horizontal = 8.dp)) { Text("Search the web", color = LocalContentColor.current, maxLines = 1) }
            }
        } else {
            ChordStepButton("−", "Transpose down") { onTranspose(transpose - 1) }
            Text(
                keyLabel(sheet, transpose),
                Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.labelLarge.copy(fontSize = 14.sp, fontWeight = FontWeight.SemiBold),
                color = if (transpose == 0) Faint else LocalContentColor.current, maxLines = 1,
            )
            ChordStepButton("+", "Transpose up") { onTranspose(transpose + 1) }
            Spacer(Modifier.weight(1f))
            // where the sheet came from; tapping opens the page it was read from
            Box(
                Modifier.defaultMinSize(minHeight = 48.dp).clip(RoundedCornerShape(12.dp))
                    .clickable(role = Role.Button, enabled = sheet.sourceUrl.isNotBlank()) { openInBrowser(context, sheet.sourceUrl) }
                    .semantics { contentDescription = "Open chords on ${sheet.sourceName}" }
                    .padding(horizontal = 8.dp),
                Alignment.CenterEnd,
            ) {
                Text(
                    "Chord: ${sheet.sourceName}",
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp), color = Faint,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun ChordStepButton(text: String, label: String, onClick: () -> Unit) {
    Box(
        Modifier.defaultMinSize(48.dp, 48.dp).clip(CircleShape)
            .clickable(role = Role.Button, onClick = onClick).semantics { contentDescription = label },
        Alignment.Center,
    ) { Text(text, style = MaterialTheme.typography.titleMedium.copy(fontSize = 20.sp, fontWeight = FontWeight.SemiBold), color = Faint) }
}

/** A plain chord name ("Am", "C#m7", "Bbsus4") that [transposeChord] can safely shift; anything else is shown as written. */
private val SimpleChord = Regex("^[A-G](#|b)?(m|maj|min|dim|aug)?(6|7|9|11|13)?(sus[24])?$")

/** The key between the transpose buttons: the sheet's own key, shifted along, or just the shift when it names none. */
private fun keyLabel(sheet: ChordSheet, transpose: Int): String {
    val tonality = sheet.tonality?.trim().orEmpty()
    if (tonality.isEmpty()) return if (transpose == 0) "0" else "%+d".format(transpose)
    if (transpose == 0) return tonality
    return if (SimpleChord.matches(tonality)) transposeChord(tonality, transpose)
    else "$tonality (%+d)".format(transpose)
}

/**
 * The chord sheet on its own, scrolled by hand — only while there are no lyrics to put the chords over; with
 * lyrics, the chords ride above the synced lines instead. While the sheet is being looked up, or when there is
 * none, a quiet line and the way out: try again, or search the web for this song's chords.
 */
@Composable
internal fun ChordSheetView(chords: ChordUi, transpose: Int, title: String, artist: String, onRetry: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    when (chords) {
        is ChordUi.Ready -> LazyColumn(
            modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 24.dp, end = 24.dp, top = 20.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            itemsIndexed(chords.sheet.lines) { _, line -> ChordLineView(line, transpose) }
        }
        ChordUi.NotFound, ChordUi.Failed -> Column(modifier.fillMaxWidth().padding(24.dp)) {
            Text(
                if (chords == ChordUi.Failed) "Couldn't load chords. Check your connection." else "No chords found for this song.",
                style = MaterialTheme.typography.titleMedium, color = Faint,
            )
            Row(Modifier.padding(top = 8.dp)) {
                TextButton(onRetry) { Text("Try again", color = LocalContentColor.current) }
                TextButton({ searchChordsOnWeb(context, title, artist) }) { Text("Search the web", color = LocalContentColor.current) }
            }
        }
        // Loading, and the brief Off while the screen tells the view model the toggle is on
        else -> Column(modifier.fillMaxWidth().padding(24.dp)) {
            Text("Looking for chords…", style = MaterialTheme.typography.titleMedium, color = Faint)
        }
    }
}

/**
 * A sheet was found but its words could not be matched onto the synced lyrics, so there is nowhere honest to put
 * its chords: say so, and offer the sheet at its source. Turning the Chord switch off brings the synced lyrics
 * back, exactly as they were.
 */
@Composable
internal fun ChordUnpairedView(sheet: ChordSheet, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    Column(modifier.fillMaxWidth().padding(24.dp)) {
        Text(
            "These chords couldn't be matched to the synced lyrics.",
            style = MaterialTheme.typography.titleMedium, color = Faint,
        )
        Text(
            "Turn Chord off to go back to the synced lyrics, or open the chord sheet where it came from.",
            Modifier.padding(top = 8.dp),
            style = MaterialTheme.typography.bodyMedium, color = Faint,
        )
        if (sheet.sourceUrl.isNotBlank()) TextButton(
            { openInBrowser(context, sheet.sourceUrl) },
            Modifier.padding(top = 8.dp),
        ) { Text("Open on ${sheet.sourceName}", color = LocalContentColor.current) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChordLineView(line: ChordLine, transpose: Int) {
    val textStyle = MaterialTheme.typography.bodyLarge.copy(fontSize = 17.sp, lineHeight = 23.sp)
    when (line.kind) {
        ChordLineKind.BLANK -> Spacer(Modifier.height(10.dp))
        // a section may carry its chords after the label ("Intro : F G C Am"); they follow the name, transposed along
        ChordLineKind.SECTION -> Text(
            buildString {
                append(line.segments.firstOrNull()?.text?.trim().orEmpty())
                line.segments.drop(1).forEach { seg ->
                    seg.chord?.let { append("  ").append(if (transpose == 0) it else transposeChord(it, transpose)) }
                    if (seg.text.isNotBlank()) append(" ").append(seg.text.trim())
                }
            }.trim(),
            Modifier.padding(top = 10.dp, bottom = 2.dp),
            style = MaterialTheme.typography.titleSmall.copy(fontSize = 15.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp),
            color = MaterialTheme.colorScheme.primary,
        )
        ChordLineKind.PLAIN -> Text(line.segments.joinToString("") { it.text }, style = textStyle)
        ChordLineKind.LYRIC -> {
            if (line.segments.none { it.chord != null }) {
                Text(line.segments.joinToString("") { it.text }, style = textStyle)
            } else {
                // each segment is a little column, its chord over the words it starts on, wrapping as a row
                // so the chords stay over their words on a narrow phone instead of in a fixed-width grid
                FlowRow(Modifier.fillMaxWidth()) {
                    line.segments.forEach { segment ->
                        val chordOnly = segment.text.isEmpty()
                        Column(if (chordOnly) Modifier.padding(end = 8.dp) else Modifier) {
                            Text(
                                segment.chord?.let { if (transpose == 0) it else transposeChord(it, transpose) } ?: " ",
                                style = MaterialTheme.typography.labelLarge.copy(fontSize = 15.sp, lineHeight = 19.sp, fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.primary, maxLines = 1,
                            )
                            Text(keepEdgeSpaces(segment.text), style = textStyle)
                        }
                    }
                }
            }
        }
    }
}

/**
 * A segment's words with their leading and trailing spaces kept as width: plain spaces at a text's edge are
 * trimmed when laid out, which would run "When the " and the next segment's "night" together. Non-breaking
 * spaces at the edges hold the gap; spaces inside still wrap.
 */
private fun keepEdgeSpaces(text: String): String {
    if (text.isEmpty()) return "\u00A0" // a chord on its own still needs the words' line under it, so rows line up
    val lead = text.takeWhile { it == ' ' }.length
    val trail = text.length - text.trimEnd(' ').length
    if (lead == 0 && trail == 0) return text
    if (lead == text.length) return "\u00A0".repeat(text.length)
    return "\u00A0".repeat(lead) + text.substring(lead, text.length - trail) + "\u00A0".repeat(trail)
}
