package com.volvasight.muvyn.ui.saved

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.volvasight.muvyn.data.DownloadRepository
import com.volvasight.muvyn.data.DownloadState
import com.volvasight.muvyn.data.source.Song
import com.volvasight.muvyn.ui.Icons
import com.volvasight.muvyn.ui.components.EmptyState
import com.volvasight.muvyn.ui.components.SaveRing
import com.volvasight.muvyn.ui.components.ScreenHeader
import com.volvasight.muvyn.ui.components.SongRow

/** The songs saving now, waiting, or that couldn't save: each can be stopped, and all at once after a question. */
@Composable
fun SavingScreen(downloads: DownloadRepository, onBack: () -> Unit, bottomInset: Dp) {
    val pending by downloads.pending.collectAsStateWithLifecycle()
    val failed by downloads.failed.collectAsStateWithLifecycle()
    val done by downloads.doneSinceIdle.collectAsStateWithLifecycle()
    val saving = pending.map { s -> key(s.id) { s to downloads.state(s.id).collectAsStateWithLifecycle().value } }
    val failedRows = failed.map { s ->
        key(s.id) { s to shortReason((downloads.state(s.id).collectAsStateWithLifecycle().value as? DownloadState.Failed)?.reason.orEmpty()) }
    }
    SavingContent(saving, failedRows, done, onBack, downloads::cancel, downloads::cancelAll, downloads::retry, downloads::dismissFailed, bottomInset)
}

/** The repository's reason is an error message; the page shows one of three short words for it. */
internal fun shortReason(reason: String) = when {
    reason.contains("space", ignoreCase = true) -> "Not enough space" // "No space left on device"
    reason.startsWith("HTTP 4") -> "Not available"
    else -> "No connection"
}

@Composable
internal fun SavingContent(
    saving: List<Pair<Song, DownloadState>>, failed: List<Pair<Song, String>>, done: Int,
    onBack: () -> Unit, onCancel: (String) -> Unit, onCancelAll: () -> Unit, onRetry: (Song) -> Unit, onDismiss: (String) -> Unit,
    bottomInset: Dp = 0.dp,
) {
    var asking by rememberSaveable { mutableStateOf(false) }
    // a song that just finished can still be listed for a moment: it belongs to neither section
    val now = saving.filter { it.second is DownloadState.Downloading }
    val waiting = saving.filter { it.second == DownloadState.Waiting }
    val total = done + saving.size + failed.size
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = bottomInset + 16.dp)) {
        item {
            ScreenHeader("Saving", subtitle = if (total == 0) null else "$done of $total done", onBack = onBack, trailing = {
                if (saving.isNotEmpty()) TextButton({ asking = true }, Modifier.defaultMinSize(minHeight = 48.dp)) { Text("Cancel all") }
            })
        }
        if (total == 0) item { EmptyState("Nothing saving", "Songs you save show here until they’re done. Your saved songs are in Saved.") }
        if (now.isNotEmpty()) item { Section("Saving now", "3 at a time") }
        items(now, key = { "s" + it.first.id }) { (song, state) -> QueueRow(song, state, null, "Cancel saving ${song.title}", { onCancel(song.id) }) }
        if (waiting.isNotEmpty()) item { Section("Waiting", "${waiting.size}") }
        items(waiting, key = { "w" + it.first.id }) { (song, state) -> QueueRow(song, state, null, "Cancel saving ${song.title}", { onCancel(song.id) }) }
        if (failed.isNotEmpty()) item { Section("Couldn’t save", "${failed.size}") }
        items(failed, key = { "f" + it.first.id }) { (song, reason) ->
            QueueRow(song, null, reason, "Remove ${song.title} from the list", { onDismiss(song.id) }) {
                TextButton({ onRetry(song) }) { Text("Try again") }
            }
        }
    }
    if (asking && saving.isNotEmpty()) AlertDialog(
        onDismissRequest = { asking = false },
        title = { Text("Cancel ${saving.size} ${if (saving.size == 1) "save" else "saves"}?") },
        text = { Text(cancelBody(done, saving.size)) },
        confirmButton = {
            TextButton({ asking = false; onCancelAll() }, colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) { Text("Cancel saves") }
        },
        dismissButton = { TextButton({ asking = false }) { Text("Keep saving") } },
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

@Composable
private fun Section(name: String, note: String) {
    Row(
        Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp).padding(start = 20.dp, end = 20.dp, top = 18.dp, bottom = 4.dp),
        Arrangement.SpaceBetween, Alignment.CenterVertically,
    ) {
        Text(name, style = MaterialTheme.typography.titleMedium)
        Text(note, style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium), color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** A song row with × at the end, and room before it for "Try again". */
@Composable
private fun QueueRow(song: Song, state: DownloadState?, failure: String?, closeLabel: String, onClose: () -> Unit, extra: @Composable () -> Unit = {}) {
    Row(Modifier.padding(start = 20.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        SongRow(song, saved = false, onClick = {}, onMore = null, modifier = Modifier.weight(1f), saving = state, failure = failure, savingWithArtist = true)
        extra()
        IconButton(onClose, Modifier.size(48.dp)) { Icon(Icons.Close, closeLabel, tint = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

/** On Saved, while songs save or couldn't: how far the batch is. A tap opens the Saving page. */
@Composable
internal fun SavingStrip(saving: Int, done: Int, failed: Int, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val total = done + saving + failed
    val part = if (total == 0) 0f else done.toFloat() / total
    val songs = { n: Int -> "$n ${if (n == 1) "song" else "songs"}" }
    val title = if (saving > 0) "Saving ${songs(saving)}" else "${songs(failed)} couldn’t save"
    val line = when {
        saving == 0 -> "Tap to try again"
        failed > 0 -> "$done of $total done · $failed couldn’t save"
        else -> "$done of $total done"
    }
    Box(Modifier.padding(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 12.dp).fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(scheme.surface).clickable(onClick = onClick)) {
        Row(Modifier.padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 14.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
            SaveRing(part, diameter = 28.dp, width = 3.dp)
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(line, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
            }
            Icon(Icons.Chevron, null, Modifier.padding(12.dp), tint = scheme.onSurfaceVariant)
        }
        Box(Modifier.align(Alignment.BottomStart).padding(start = 16.dp, end = 16.dp, bottom = 8.dp).fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp)).background(scheme.surfaceContainerHigh)) {
            Box(Modifier.fillMaxWidth(part).fillMaxHeight().background(scheme.primary))
        }
    }
}
