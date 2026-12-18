package com.volvasight.muvyn.ui.nowplaying

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.volvasight.muvyn.data.CHORDS_AHEAD
import com.volvasight.muvyn.data.CHORDS_PAST
import com.volvasight.muvyn.data.ChordColumn
import com.volvasight.muvyn.data.ChordDiagram
import com.volvasight.muvyn.data.ChordLine
import com.volvasight.muvyn.data.ChordLineKind
import com.volvasight.muvyn.data.ChordSheet
import com.volvasight.muvyn.data.EasyChordVersion
import com.volvasight.muvyn.data.chordColumns
import com.volvasight.muvyn.data.chordDiagram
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
 * from, opening it in the browser. Under that, the version pill — "Versi mudah · Capo 2 · Kunci dasar: D" — and
 * the Mudah/Asli choice: the easy version plays shapes shifted down by the capo, so shape plus capo still sounds
 * the song's own key, which is what "Kunci dasar" names (the manual transpose moves that sounding key along).
 * Until a sheet is found a short status stands there instead — the synced lyrics above keep showing either way —
 * with try again and a web search when the lookup found nothing.
 */
@Composable
internal fun ChordControlsRow(
    chords: ChordUi, transpose: Int, onTranspose: (Int) -> Unit, onToggle: (Boolean) -> Unit,
    title: String = "", artist: String = "", onRetry: () -> Unit = {}, modifier: Modifier = Modifier,
    easy: EasyChordVersion? = null, easySelected: Boolean = false, onEasySelected: (Boolean) -> Unit = {},
    /** The picked chord provider (a [com.volvasight.muvyn.data.ChordProvider] name; null is the automatic rotation). */
    provider: String? = null, onProvider: (String?) -> Unit = {},
) {
    val context = LocalContext.current
    val sheet = (chords as? ChordUi.Ready)?.sheet
    var pickingProvider by remember { mutableStateOf(false) }
    Column(modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp), verticalAlignment = Alignment.CenterVertically) {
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
        // where chords are asked from, under the controls and clear of the sheet itself: the automatic
        // rotation, or one site alone. Shown while looking and after a miss too, so another site is one tap.
        Row(Modifier.fillMaxWidth().padding(bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            val picked = com.volvasight.muvyn.data.ChordProvider.entries.firstOrNull { it.name == provider }
            Box(
                Modifier.defaultMinSize(minHeight = 40.dp).clip(RoundedCornerShape(50))
                    .border(1.dp, Faint.copy(alpha = .45f), RoundedCornerShape(50))
                    .clickable(role = Role.Button) { pickingProvider = true }
                    .semantics { contentDescription = "Chord source: ${picked?.displayName ?: "Automatic"}" }
                    .padding(horizontal = 14.dp, vertical = 6.dp),
                Alignment.Center,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "Source: ${picked?.displayName ?: "Automatic"}",
                        style = MaterialTheme.typography.labelLarge.copy(fontSize = 13.sp, fontWeight = FontWeight.SemiBold),
                        color = if (picked == null) Faint else LocalContentColor.current, maxLines = 1,
                    )
                    Spacer(Modifier.width(4.dp))
                    Icon(
                        com.volvasight.muvyn.ui.Icons.Down, null, Modifier.size(16.dp), tint = Faint,
                    )
                }
            }
        }
        if (sheet != null && easy != null) Row(
            Modifier.fillMaxWidth().padding(bottom = 4.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            // the version in words: which shapes are shown, the capo they need, and the key that sounds
            Box(
                Modifier.clip(RoundedCornerShape(50)).background(Dim).padding(horizontal = 12.dp, vertical = 6.dp),
            ) {
                Text(
                    versionPill(sheet, transpose, easy, easySelected),
                    style = MaterialTheme.typography.labelLarge.copy(fontSize = 13.sp, fontWeight = FontWeight.SemiBold),
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.weight(1f))
            Row(Modifier.clip(RoundedCornerShape(50)).border(1.dp, Faint.copy(alpha = .45f), RoundedCornerShape(50))) {
                VersionChoice("Mudah", easySelected) { onEasySelected(true) }
                VersionChoice("Asli", !easySelected) { onEasySelected(false) }
            }
        }
    }
    if (pickingProvider) ChordProviderSheet(
        provider = provider,
        now = sheet?.sourceName,
        onPick = { onProvider(it); pickingProvider = false },
        onClose = { pickingProvider = false },
    )
}

/**
 * Where chords come from, and a way to change it while the song plays: the automatic rotation (every site in
 * turn, the usual pick) or one site alone. The pick is kept in Settings and asked at once for this song.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChordProviderSheet(provider: String?, now: String?, onPick: (String?) -> Unit, onClose: () -> Unit) {
    ModalBottomSheet(
        onClose,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            Modifier.fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(bottom = 24.dp),
        ) {
            Text("Chord source", Modifier.padding(horizontal = 24.dp), style = SheetTitle)
            Text(
                "Automatic tries every source in turn. Picking one asks only that source, for every song.",
                Modifier.padding(start = 24.dp, end = 24.dp, top = 2.dp, bottom = 10.dp),
                fontSize = 13.sp, lineHeight = 18.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            ChordProviderItem(
                "Automatic",
                "Every source in turn." + (now?.let { " Now $it." } ?: ""),
                selected = provider == null,
            ) { onPick(null) }
            com.volvasight.muvyn.data.ChordProvider.entries.forEach { site ->
                ChordProviderItem(site.displayName, null, selected = provider == site.name) { onPick(site.name) }
            }
        }
    }
}

@Composable
private fun ChordProviderItem(title: String, note: String?, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().defaultMinSize(minHeight = 56.dp)
            .background(if (selected) MaterialTheme.colorScheme.surfaceContainerHigh else androidx.compose.ui.graphics.Color.Transparent)
            .clickable(role = Role.RadioButton, onClick = onClick)
            .semantics { this.selected = selected }
            .padding(horizontal = 24.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 16.sp, lineHeight = 21.sp, fontWeight = FontWeight.SemiBold)
            if (note != null) Text(note, fontSize = 13.sp, lineHeight = 18.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (selected) Icon(
            com.volvasight.muvyn.ui.Icons.Check, "Chosen", Modifier.size(22.dp), tint = MaterialTheme.colorScheme.primary,
        )
    }
}

@Composable
private fun VersionChoice(label: String, chosen: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.clip(RoundedCornerShape(50)).then(if (chosen) Modifier.background(Dim) else Modifier)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = "Versi $label"; selected = chosen }
            .padding(horizontal = 14.dp, vertical = 6.dp),
        Alignment.Center,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelLarge.copy(fontSize = 13.sp, fontWeight = FontWeight.SemiBold),
            color = if (chosen) LocalContentColor.current else Faint, maxLines = 1,
        )
    }
}

/**
 * The version pill's words. "Kunci dasar" is the key that sounds — the sheet's own key moved only by the manual
 * transpose, because the easy version's capo cancels its shape shift — and it is left out when the sheet never
 * named a key, rather than guessed.
 */
private fun versionPill(sheet: ChordSheet, transpose: Int, easy: EasyChordVersion, easySelected: Boolean): String {
    val parts = mutableListOf(if (easySelected) "Versi mudah" else "Versi asli")
    if (easySelected && easy.capo > 0) parts += "Capo ${easy.capo}"
    soundingKey(sheet, transpose)?.let { parts += "Kunci dasar: $it" }
    return parts.joinToString(" · ")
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

/** The key that sounds: the sheet's own key shifted by the manual transpose, or null when the sheet names none. */
private fun soundingKey(sheet: ChordSheet, transpose: Int): String? {
    val tonality = sheet.tonality?.trim().orEmpty()
    if (tonality.isEmpty()) return null
    if (transpose == 0) return tonality
    return if (SimpleChord.matches(tonality)) transposeChord(tonality, transpose)
    else "$tonality (%+d)".format(transpose)
}

/** The key between the transpose buttons: the sounding key, or just the shift when the sheet names no key. */
private fun keyLabel(sheet: ChordSheet, transpose: Int): String =
    soundingKey(sheet, transpose) ?: if (transpose == 0) "0" else "%+d".format(transpose)

/**
 * The chord sheet on its own, scrolled by hand — only while there are no lyrics to put the chords over; with
 * lyrics, the chords ride above the synced lines instead. While the sheet is being looked up, or when there is
 * none, a quiet line and the way out: try again, or search the web for this song's chords.
 */
@Composable
internal fun ChordSheetView(chords: ChordUi, transpose: Int, title: String, artist: String, onRetry: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var diagramChord by remember { mutableStateOf<String?>(null) }
    when (chords) {
        is ChordUi.Ready -> LazyColumn(
            modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 24.dp, end = 24.dp, top = 20.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            itemsIndexed(chords.sheet.lines) { _, line -> ChordLineView(line, transpose) { diagramChord = it } }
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
    diagramChord?.let { chord -> ChordDiagramDialog(chord) { diagramChord = null } }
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
private fun ChordLineView(line: ChordLine, transpose: Int, onChordTap: (String) -> Unit) {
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
        ChordLineKind.PLAIN, ChordLineKind.LYRIC -> {
            if (line.segments.none { it.chord != null }) {
                Text(line.segments.joinToString("") { it.text }, style = textStyle)
            } else {
                // each word is a little column, its chord over the word it starts on, wrapping as a row
                // so the chords stay over their words on a narrow phone instead of in a fixed-width grid
                ChordColumnsView(chordColumns(line.segments), transpose, CHORDS_AHEAD, onChordTap, Modifier.fillMaxWidth()) { column ->
                    Text(keepEdgeSpaces(column.text), style = textStyle)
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
internal fun keepEdgeSpaces(text: String): String {
    if (text.isEmpty()) return "\u00A0" // a chord on its own still needs the words' line under it, so rows line up
    val lead = text.takeWhile { it == ' ' }.length
    val trail = text.length - text.trimEnd(' ').length
    if (lead == 0 && trail == 0) return text
    if (lead == text.length) return "\u00A0".repeat(text.length)
    return "\u00A0".repeat(lead) + text.substring(lead, text.length - trail) + "\u00A0".repeat(trail)
}

/**
 * A lyric line as columns that flow and wrap like words: each column is its chord (when one starts there) over
 * its word, so the chord sits exactly over the word it changes on, wherever the line wraps. [chordState] says
 * how the line's chords stand against the song (see [com.volvasight.muvyn.data.lineChordState]): the sounding
 * chord is circled, chords already played are dimmer than the ones still to come. Tapping a chord asks for its
 * fingering diagram, by the name shown — transposed and capo-shifted along with the line. The words themselves
 * are drawn by [pieceText], so the synced page keeps its own lighting and the plain page its plain text.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ChordColumnsView(
    columns: List<ChordColumn>, transpose: Int, chordState: Int, onChordTap: (String) -> Unit,
    modifier: Modifier = Modifier, pieceText: @Composable (ChordColumn) -> Unit,
) {
    // intro and outro chords keep a row of their own, before and after the words, so the lyric itself always
    // starts at the same left margin as a line without chords and is never shoved sideways by them
    val firstWord = columns.indexOfFirst { !it.ownRow }.takeIf { it >= 0 } ?: columns.size
    val lastWord = columns.indexOfLast { !it.ownRow }
    Column(modifier) {
        if (firstWord > 0) FlowRow {
            for (index in 0 until firstWord) {
                ChordColumnView(columns[index], index, transpose, chordState, onChordTap, pieceText)
            }
        }
        if (lastWord >= firstWord) FlowRow {
            for (index in firstWord..lastWord) {
                ChordColumnView(columns[index], index, transpose, chordState, onChordTap, pieceText)
            }
        }
        if (lastWord + 1 < columns.size) FlowRow {
            for (index in lastWord + 1 until columns.size) {
                ChordColumnView(columns[index], index, transpose, chordState, onChordTap, pieceText)
            }
        }
    }
}

/** One column: its chord labels (several when changes share a word) over its word, or alone on an own row. */
@Composable
private fun ChordColumnView(
    column: ChordColumn, index: Int, transpose: Int, chordState: Int, onChordTap: (String) -> Unit,
    pieceText: @Composable (ChordColumn) -> Unit,
) {
    Column(if (column.ownRow) Modifier.padding(end = 10.dp) else Modifier) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (column.chords.isEmpty()) {
                ChordLabel(null, transpose, active = false, past = false, onTap = onChordTap)
            } else {
                column.chords.forEach { chord ->
                    ChordLabel(
                        chord = chord, transpose = transpose,
                        active = chordState == index,
                        past = chordState == CHORDS_PAST || (chordState >= 0 && index < chordState),
                        onTap = onChordTap,
                    )
                }
            }
        }
        if (!column.ownRow) pieceText(column)
    }
}

/** One column's chord, in the accent colour; a column with no chord keeps the same height, so the words line up. */
@Composable
private fun ChordLabel(chord: String?, transpose: Int, active: Boolean, past: Boolean, onTap: (String) -> Unit) {
    val style = MaterialTheme.typography.labelLarge.copy(fontSize = 15.sp, lineHeight = 19.sp, fontWeight = FontWeight.Bold)
    if (chord == null) {
        Text(" ", Modifier.padding(vertical = 2.dp), style = style, maxLines = 1)
        return
    }
    val shown = if (transpose == 0) chord else transposeChord(chord, transpose)
    val accent = MaterialTheme.colorScheme.primary
    Text(
        shown,
        Modifier
            // the sounding chord is circled; the ring is drawn around the text, so nothing moves when it arrives
            .then(if (active) Modifier.drawBehind {
                drawRoundRect(
                    color = accent,
                    topLeft = Offset(-6.dp.toPx(), -1.dp.toPx()),
                    size = Size(size.width + 12.dp.toPx(), size.height + 2.dp.toPx()),
                    cornerRadius = CornerRadius(size.height / 2 + 2.dp.toPx()),
                    style = Stroke(width = 1.5.dp.toPx()),
                )
            } else Modifier)
            .clickable(role = Role.Button) { onTap(shown) }
            .semantics { contentDescription = "Diagram chord $shown" }
            .padding(vertical = 2.dp),
        style = style,
        color = accent.copy(alpha = if (past) .38f else if (active) 1f else .88f),
        maxLines = 1,
    )
}

/** A tapped chord's fingering, or an honest "no diagram" for a chord the local table does not know. */
@Composable
internal fun ChordDiagramDialog(chord: String, onDismiss: () -> Unit) {
    val diagram = remember(chord) { chordDiagram(chord) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(chord) },
        text = {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                if (diagram == null) Text("Tidak ada diagram untuk chord ini.", color = Faint)
                else ChordDiagramView(chord, diagram)
            }
        },
        confirmButton = { TextButton(onDismiss) { Text("Tutup", color = LocalContentColor.current) } },
    )
}

/** Six strings, the fret rows, a dot where a finger presses, a bar where one finger holds several strings. */
@Composable
private fun ChordDiagramView(chord: String, diagram: ChordDiagram) {
    val cellW = 28.dp
    val cellH = 32.dp
    val line = Faint
    val accent = MaterialTheme.colorScheme.primary
    val fretLabel = if (diagram.baseFret > 1) "${diagram.baseFret}fr" else ""
    Row(
        Modifier.semantics {
            contentDescription = "Diagram gitar $chord: " +
                diagram.frets.joinToString("") { if (it < 0) "x" else it.toString() } +
                if (diagram.baseFret > 1) ", mulai fret ${diagram.baseFret}" else ""
        },
        verticalAlignment = Alignment.Top,
    ) {
        Text(fretLabel, Modifier.width(34.dp).padding(top = 22.dp), style = MaterialTheme.typography.bodySmall, color = Faint)
        Column {
            // open and muted strings, over their string
            Row {
                diagram.frets.forEach { fret ->
                    Box(Modifier.width(cellW), Alignment.Center) {
                        Text(
                            when (fret) { -1 -> "×"; 0 -> "○"; else -> " " },
                            style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp), color = Faint,
                        )
                    }
                }
            }
            Box(Modifier.size(cellW * 6, cellH * diagram.rows)) {
                Canvas(Modifier.fillMaxSize()) {
                    for (string in 0..5) {
                        val x = (cellW / 2 + cellW * string).toPx()
                        drawLine(line, Offset(x, 0f), Offset(x, size.height), strokeWidth = 1.5.dp.toPx())
                    }
                    for (row in 0..diagram.rows) {
                        val y = (cellH * row).toPx()
                        // the nut, when the diagram starts at the first fret, is the thick line
                        val nut = row == 0 && diagram.baseFret == 1
                        drawLine(line, Offset((cellW / 2).toPx(), y), Offset(size.width - (cellW / 2).toPx(), y),
                            strokeWidth = if (nut) 4.dp.toPx() else 1.5.dp.toPx())
                    }
                }
                diagram.barreFret?.let { barre ->
                    val held = diagram.frets.indices.filter { diagram.frets[it] == barre }
                    Box(
                        Modifier.offset(
                            x = cellW / 2 + cellW * held.first() - 9.dp,
                            y = cellH * (barre - diagram.baseFret) + cellH / 2 - 9.dp,
                        ).size(cellW * (held.last() - held.first()) + 18.dp, 18.dp)
                            .clip(RoundedCornerShape(50)).background(accent),
                    )
                }
                diagram.frets.forEachIndexed { string, fret ->
                    if (fret > 0 && fret != diagram.barreFret) Box(
                        Modifier.offset(
                            x = cellW / 2 + cellW * string - 9.dp,
                            y = cellH * (fret - diagram.baseFret) + cellH / 2 - 9.dp,
                        ).size(18.dp).clip(CircleShape).background(accent),
                    )
                }
            }
            Row {
                listOf("E", "A", "D", "G", "B", "e").forEach { name ->
                    Box(Modifier.width(cellW), Alignment.Center) {
                        Text(name, style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp), color = Faint)
                    }
                }
            }
        }
    }
}
