package com.volvasight.muvyn.desktop

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.volvasight.muvyn.data.PlaylistLink
import com.volvasight.muvyn.data.ShareText
import com.volvasight.muvyn.data.db.toEntity
import com.volvasight.muvyn.ui.playlists.ImportState
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import com.volvasight.muvyn.ui.playlists.isPlaylistLink
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor

/** Bring in a Spotify or YouTube playlist: the same steps and words as the phone, in a small window over the page. */
@Composable
fun ImportDialog(services: Services, onOpenPlaylist: (Long) -> Unit) {
    val importer = services.importer
    val state by importer.state.collectAsState()
    val scope = rememberCoroutineScope()
    var linkOpening by remember { mutableStateOf(false) }
    var linkJob by remember { mutableStateOf<Job?>(null) }
    var linkError by remember { mutableStateOf<String?>(null) }
    // a MUVYN link is one fetch, no search: it saves as a playlist the way the album page's "Save as playlist" does
    fun start(text: String) {
        val code = PlaylistLink.codeIn(text)
        if (code == null || isPlaylistLink(text)) { linkError = null; importer.start(text); return }
        linkError = null
        linkOpening = true
        linkJob = scope.launch {
            try {
                val shared = services.linkOpen(code)
                if (shared == null) linkError = "Couldn't open that playlist."
                else {
                    val lib = services.library
                    val name = ShareText.freeName(shared.title, lib.db.playlists().observePlaylists().first().map { it.name })
                    val id = lib.db.playlists().create(name)
                    shared.songs.forEach { s -> lib.db.songs().upsert(s.toEntity()); lib.db.playlists().addSong(id, s.id) }
                    importer.close(); onOpenPlaylist(id)
                }
            } finally { linkOpening = false }
        }
    }
    if (linkOpening && state is ImportState.Input) {
        Shell("Bring a playlist", onDismiss = { linkJob?.cancel() }, confirm = {}) { Text("Opening the playlist…", color = Palette.ink2) }
        return
    }
    when (val s = state) {
        ImportState.Closed -> Unit
        is ImportState.Input -> InputStep(linkError ?: s.error, onStart = ::start, onClose = importer::close)
        ImportState.Opening -> Shell("Bring a playlist", onDismiss = importer::cancel, confirm = {}) { Text("Opening the playlist…", color = Palette.ink2) }
        is ImportState.Running -> Shell(s.name, onDismiss = importer::cancel, confirm = {}, dismissText = "Cancel import") {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("${s.done} of ${s.total} songs" + (s.secondsLeft?.let { " · about ${if (it >= 60) "${it / 60} min" else "$it s"} left" } ?: ""), color = Palette.ink2, fontSize = 14.sp)
                LinearProgressIndicator(progress = { if (s.total == 0) 0f else s.done.toFloat() / s.total }, color = Palette.accent, trackColor = Palette.high, modifier = Modifier.fillMaxWidth())
                s.recent.forEach { (track, found) ->
                    Text("${when (found) { true -> "✓"; false -> "✗"; null -> "…" }}  ${track.title} · ${track.artist}", color = if (found == false) Palette.ink2 else Palette.ink, fontSize = 13.sp, maxLines = 1)
                }
            }
        }
        is ImportState.Done -> Shell(s.name, onDismiss = importer::close, dismissText = "Close", confirm = { TextButton({ onOpenPlaylist(s.playlistId); importer.close() }) { Text("Open the playlist", color = Palette.accent) } }) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Added ${s.added} of ${s.total} songs.", fontWeight = FontWeight.SemiBold)
                if (s.missing.isNotEmpty()) {
                    Text("${s.missing.size} ${if (s.missing.size == 1) "song wasn't" else "songs weren't"} found on YouTube:", color = Palette.ink2, fontSize = 14.sp)
                    s.missing.take(8).forEach { Text("${it.title} · ${it.artist}", color = Palette.ink2, fontSize = 13.sp, maxLines = 1) }
                    if (s.missing.size > 8) Text("and ${s.missing.size - 8} more", color = Palette.ink2, fontSize = 13.sp)
                }
                s.note?.let { Text(it, color = Palette.ink2, fontSize = 14.sp) }
            }
        }
        is ImportState.Failed -> Shell("Couldn't bring the playlist", onDismiss = importer::close, dismissText = "Close", confirm = { TextButton(importer::retry) { Text("Try again", color = Palette.accent) } }) {
            Text(s.message, color = Palette.ink2)
        }
    }
}

@Composable
private fun InputStep(error: String?, onStart: (String) -> Unit, onClose: () -> Unit) {
    // a playlist link already copied is filled in, as on the phone
    val clip = remember { runCatching { Toolkit.getDefaultToolkit().systemClipboard.getData(DataFlavor.stringFlavor) as? String }.getOrNull()?.trim()?.takeIf { isPlaylistLink(it) || PlaylistLink.codeIn(it) != null } }
    var link by remember { mutableStateOf(clip.orEmpty()) }
    Shell("Bring a playlist", onDismiss = onClose, confirm = { TextButton({ if (link.isNotBlank()) onStart(link.trim()) }) { Text("Open the playlist", color = Palette.accent) } }) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Paste a link from Spotify, YouTube or MUVYN.", color = Palette.ink2, fontSize = 14.sp)
            Text("Spotify songs are found on YouTube Music. Public playlists only, up to 100 songs.", color = Palette.ink2, fontSize = 14.sp)
            OutlinedTextField(
                link, { link = it }, singleLine = true, label = { Text("Spotify, YouTube or MUVYN link") }, shape = RoundedCornerShape(14.dp), isError = error != null,
                modifier = Modifier.fillMaxWidth().onEnter { if (link.isNotBlank()) onStart(link.trim()) },
            )
            if (error != null) Text(error, color = Palette.danger, fontSize = 13.sp)
            else if (clip != null && link == clip) Text("Link found on the clipboard, filled in for you.", color = Palette.accent, fontSize = 13.sp)
        }
    }
}

@Composable
private fun Shell(title: String, onDismiss: () -> Unit, dismissText: String = "Cancel", confirm: @Composable () -> Unit, content: @Composable () -> Unit) = AlertDialog(
    onDismissRequest = onDismiss, containerColor = Palette.surface, title = { Text(title, fontFamily = Heading, fontSize = 22.sp, maxLines = 2) },
    text = { Box(Modifier.widthIn(min = 420.dp)) { content() } }, confirmButton = confirm,
    dismissButton = { TextButton(onDismiss) { Text(dismissText, color = Palette.ink2) } },
)
