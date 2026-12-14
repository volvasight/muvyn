package com.volvasight.muvyn.desktop

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusTarget
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.volvasight.muvyn.data.estimateMb
import com.volvasight.muvyn.data.plan
import com.volvasight.muvyn.data.shouldWarn
import com.volvasight.muvyn.data.source.Song
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** A message over the player bar; [action] is a button label and what it does. */
class Toast(val text: String, val action: Pair<String, () -> Unit>? = null)

/** A bulk save waiting on the Lossless question. */
class LosslessAsk(val songs: List<Song>, val export: Boolean, val toSave: List<Song>, val done: () -> Unit = {})

fun Services.showToast(text: String, action: Pair<String, () -> Unit>? = null) {
    val t = Toast(text, action)
    toast = t
    scope.launch { delay(if (action != null) 8000 else 5000); if (toast === t) toast = null }
}

/** Saves many songs together (and copies them to the Music folder when [export]); asks first while Lossless is on. */
fun Services.saveMany(songs: List<Song>, export: Boolean, done: () -> Unit = {}) {
    scope.launch {
        val toSave = plan(songs, library.db.songs().savedSongs().map { it.id }.toSet()).toSave
        if (shouldWarn(library.settings.losslessOn(), toSave.size)) losslessAsk = LosslessAsk(songs, export, toSave, done)
        else { startBulk(songs, export, normalQuality = false); done() }
    }
}

private suspend fun Services.startBulk(songs: List<Song>, export: Boolean, normalQuality: Boolean) {
    showToast(library.bulkSave.start(songs, library.db.songs().savedSongs().map { it.id }.toSet(), export, normalQuality), "View" to { openSaving() })
}

/** One message when a batch ends; "Try again" saves the failed ones again. Runs for the life of the window. */
suspend fun Services.showBatchEnds() {
    library.bulkSave.batchDone.collect { d ->
        showToast(d.text, if (d.retry.isEmpty()) null else "Try again" to { saveMany(d.retry, export = false) })
    }
}

/** The Lossless question: Enter saves in Lossless, Esc cancels and the picks stay. */
@Composable
fun LosslessDialog(services: Services) {
    val ask = services.losslessAsk ?: return
    val close = { services.losslessAsk = null }
    fun go(normal: Boolean) { close(); services.scope.launch { services.startBulk(ask.songs, ask.export, normal); ask.done() } }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    AlertDialog(
        onDismissRequest = close, containerColor = Palette.surface,
        title = { Text("Lossless is on", fontFamily = Heading, fontSize = 22.sp) },
        text = {
            Column(Modifier.widthIn(min = 420.dp).focusRequester(focus).focusTarget().onEnter { go(false) }, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("These ${ask.toSave.size} songs will save as large lossless files.", color = Palette.ink2)
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Palette.high).padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    SizeRow("In Lossless", "about ${estimateMb(ask.toSave, true)} MB")
                    SizeRow("Normal quality", "about ${estimateMb(ask.toSave, false)} MB")
                }
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(close) { Text("Cancel", color = Palette.ink2) }
                Pill("Save in normal quality") { go(true) }
                Pill("Save in Lossless", accent = true) { go(false) }
            }
        },
    )
}

@Composable
private fun SizeRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, color = Palette.ink, fontSize = 14.sp)
        Text(value, color = Palette.ink, fontSize = 14.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold)
    }
}
