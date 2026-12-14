package com.volvasight.muvyn.desktop

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.volvasight.muvyn.data.DownloadState
import com.volvasight.muvyn.data.source.Song

/** A thin ring that fills clockwise to [part] (0..1). */
@Composable
fun SaveRing(part: Float, size: Dp = 16.dp, tint: Color = Palette.accent) {
    val track = Palette.ink.copy(alpha = 0.18f)
    Canvas(Modifier.size(size)) {
        val w = 2.dp.toPx()
        val box = Size(this.size.width - w, this.size.height - w)
        drawArc(track, 0f, 360f, false, Offset(w / 2, w / 2), box, style = Stroke(w))
        if (part > 0f) drawArc(tint, -90f, part.coerceAtMost(1f) * 360f, false, Offset(w / 2, w / 2), box, style = Stroke(w, cap = StrokeCap.Round))
    }
}

/** The repository's reason is an error message; the page shows one of three short words for it. */
internal fun shortReason(reason: String) = when {
    reason.contains("space", ignoreCase = true) -> "Not enough space"
    reason.startsWith("HTTP 4") -> "Not available"
    else -> "No connection"
}

/** The songs saving now, waiting, or that couldn't save, read from the shared queue. */
@Composable
fun SavingPage(services: Services, modifier: Modifier = Modifier) {
    val d = services.library.downloads
    val pending by d.pending.collectAsState()
    val failed by d.failed.collectAsState()
    val done by d.doneSinceIdle.collectAsState()
    val copy by services.library.bulkSave.toCopy.collectAsState()
    val saving = pending.map { s -> key(s.id) { s to d.state(s.id).collectAsState().value } }
    val bad = failed.map { s -> key(s.id) { s to shortReason((d.state(s.id).collectAsState().value as? DownloadState.Failed)?.reason.orEmpty()) } }
    SavingContent(saving, bad, done, d::cancel, d::cancelAll, d::retry, d::dismissFailed, modifier, copy)
}

@Composable
fun SavingContent(
    saving: List<Pair<Song, DownloadState>>, failed: List<Pair<Song, String>>, done: Int,
    onCancel: (String) -> Unit, onCancelAll: () -> Unit, onRetry: (Song) -> Unit, onDismiss: (String) -> Unit, modifier: Modifier = Modifier, copy: Set<String> = emptySet(),
) {
    var asking by remember { mutableStateOf(false) }
    // a song that just finished can still be listed for a moment: it belongs to neither section
    val now = saving.filter { it.second is DownloadState.Downloading }
    val waiting = saving.filter { it.second == DownloadState.Waiting }
    val total = done + saving.size + failed.size
    LazyColumn(modifier) {
        item {
            BackLink()
            Spacer(Modifier.height(14.dp))
            val line = if (total == 0) null else "$done of $total done" + if (failed.isEmpty()) "" else " · ${failed.size} couldn’t save"
            PageHeader("Saving", line) { if (saving.isNotEmpty()) Pill("Cancel all") { asking = true } }
            if (total > 0) Box(Modifier.padding(top = 18.dp).fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).background(Palette.ink.copy(alpha = 0.12f))) {
                Box(Modifier.fillMaxWidth(done.toFloat() / total).fillMaxHeight().background(Palette.accent))
            }
        }
        if (total == 0) item { EmptyState("Nothing saving", "Songs you save show here until they’re done. Your saved songs are in Library, Songs.", Modifier.testTag("nothing-saving")) }
        if (failed.isNotEmpty()) {
            item { SectionTitle("Couldn’t save · ${failed.size}") }
            items(failed, key = { "f" + it.first.id }) { (song, reason) ->
                QueueRow(song, reason, true, null, false, "Remove ${song.title} from the list", { onDismiss(song.id) }) { Pill("Try again") { onRetry(song) } }
            }
        }
        if (now.isNotEmpty()) {
            item { SectionTitle("Saving now · 3 at a time") }
            items(now, key = { "s" + it.first.id }) { (song, st) -> QueueRow(song, song.artist, false, st, song.id in copy, "Cancel saving ${song.title}", { onCancel(song.id) }) }
        }
        if (waiting.isNotEmpty()) {
            item { SectionTitle("Waiting · ${waiting.size}") }
            items(waiting, key = { "w" + it.first.id }) { (song, st) -> QueueRow(song, song.artist, false, st, song.id in copy, "Cancel saving ${song.title}", { onCancel(song.id) }) }
        }
        item { Spacer(Modifier.height(24.dp + LocalBottomInset.current)) }
    }
    if (asking && saving.isNotEmpty()) AlertDialog(
        onDismissRequest = { asking = false }, containerColor = Palette.surface,
        title = { Text("Cancel ${saving.size} ${if (saving.size == 1) "save" else "saves"}?", fontFamily = Heading, fontSize = 22.sp) },
        text = { Text(cancelBody(done, saving.size), color = Palette.ink2) },
        confirmButton = { TextButton({ asking = false; onCancelAll() }) { Text("Cancel saves", color = Palette.danger) } },
        dismissButton = { TextButton({ asking = false }) { Text("Keep saving", color = Palette.ink2) } },
    )
}

private fun cancelBody(done: Int, left: Int): String {
    val kept = when (done) { 0 -> ""; 1 -> "The 1 song already saved stays saved. "; else -> "The $done songs already saved stay saved. " }
    val stopped = when {
        done == 0 && left == 1 -> "It stops and won’t be saved."
        done == 0 -> "All $left stop and won’t be saved."
        left == 1 -> "The other 1 stops and won’t be saved."
        else -> "The other $left stop and won’t be saved."
    }
    return kept + stopped
}

/** A song with its bar (or reason), an optional button, and × at the end. */
@Composable
private fun QueueRow(song: Song, line: String, bad: Boolean, state: DownloadState?, copied: Boolean, closeLabel: String, onClose: () -> Unit, extra: @Composable () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().height(62.dp).padding(start = 10.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Cover(song.thumbnailUrl ?: song.localThumbPath, 44.dp, RoundedCornerShape(6.dp))
        Column(Modifier.weight(1f)) {
            Text(song.title, fontFamily = Display, fontSize = 18.sp, maxLines = 1, color = Palette.ink)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(line, color = if (bad) Palette.danger else Palette.ink2, fontSize = 13.sp, maxLines = 1)
                if (copied) {
                    Text(" · ", color = Palette.ink2, fontSize = 13.sp)
                    Icon(Icons.Folder, null, Modifier.size(14.dp), tint = Palette.ink2)
                    Text("Then copied to Music folder", color = Palette.ink2, fontSize = 13.sp, maxLines = 1, modifier = Modifier.padding(start = 4.dp))
                }
            }
        }
        when (state) {
            is DownloadState.Downloading -> {
                val pc = (state.progress * 100).toInt()
                Row(Modifier.width(200.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(Modifier.weight(1f).height(4.dp).clip(RoundedCornerShape(2.dp)).background(Palette.ink.copy(alpha = 0.12f))) {
                        Box(Modifier.fillMaxWidth(state.progress.coerceIn(0f, 1f)).fillMaxHeight().background(Palette.accent))
                    }
                    Text("$pc%", color = Palette.ink, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
            }
            DownloadState.Waiting -> Row(Modifier.width(200.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SaveRing(0f); Text("Waiting", color = Palette.ink2, fontSize = 13.sp)
            }
            else -> {}
        }
        extra()
        Tip(if (bad) "Take it off the list" else "Stop saving this song") {
            Box(Modifier.size(34.dp).clip(CircleShape).press(shape = CircleShape, onClick = onClose), contentAlignment = Alignment.Center) {
                Icon(Icons.Close, closeLabel, Modifier.size(18.dp), tint = Palette.ink2)
            }
        }
    }
}

/** Top right while songs save, or in red while some couldn't: how many, and a way into the Saving page. Nothing when idle. */
@Composable
fun SavingButton(services: Services, onClick: () -> Unit) {
    val d = services.library.downloads
    val pending by d.pending.collectAsState()
    val failed by d.failed.collectAsState()
    val done by d.doneSinceIdle.collectAsState()
    SavingChip(pending.size, failed.size, done, onClick)
}

@Composable
fun SavingChip(saving: Int, failed: Int, done: Int, onClick: () -> Unit) {
    if (saving == 0 && failed == 0) return
    val total = done + saving + failed
    val label = if (saving > 0) "Saving $saving" else "$failed didn’t save"
    val tint = if (saving > 0) Palette.ink else Palette.danger
    Tip(if (saving > 0) "$saving ${if (saving == 1) "song" else "songs"} left. Open the list." else "Open the list to try again") {
        Row(
            Modifier.height(40.dp).clip(RoundedCornerShape(12.dp)).control().press(shape = RoundedCornerShape(12.dp), onClick = onClick).padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (saving > 0) SaveRing(done.toFloat() / total) else Icon(Icons.Info, null, Modifier.size(16.dp), tint = tint)
            Text(label, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = tint)
        }
    }
}
