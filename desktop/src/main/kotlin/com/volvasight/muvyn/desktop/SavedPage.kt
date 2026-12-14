package com.volvasight.muvyn.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.volvasight.muvyn.data.RestoreStatus
import com.volvasight.muvyn.ui.saved.SavedFilter
import kotlinx.coroutines.launch
import com.volvasight.muvyn.ui.saved.filterSaved

/** The chip picked on Saved; kept outside the page so it stays when you go to another page and back. */
internal var savedFilter by mutableStateOf(SavedFilter.All)

/** The phone's filters in the desktop's words. */
private val SavedFilter.desktopLabel get() = when (this) { SavedFilter.Phone -> "On this computer"; SavedFilter.Offline -> "Saved"; else -> label }
private val SavedFilter.desktopQueue get() = if (this == SavedFilter.Phone) "On this computer" else queueName

@Composable
/** Library's songs, or with [folder] the music folder's: the songs on this computer and where they come from. */
fun SavedPage(services: Services, folder: Boolean, go: (Route) -> Unit, modifier: Modifier = Modifier) {
    val lib = services.library
    val saved by lib.db.songs().observeSaved().collectAsState(emptyList())
    val files by lib.musicFolder.songs.collectAsState()
    val recent by lib.db.history().observeRecent().collectAsState(emptyList())
    val state by services.player.state.collectAsState()
    val filter = if (folder) SavedFilter.Phone else savedFilter
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { lib.musicFolder.refresh() }
    // saved songs whose copy isn't in the Music folder; looked at again when the folder's list changes (a copy was just made)
    val dir by lib.musicFolder.folder.collectAsState()
    // null until looked at: the Not copied list shows nothing rather than a wrong "Everything is copied"
    var uncopied by remember { mutableStateOf<Set<String>?>(null) }
    LaunchedEffect(saved, files, dir) {
        uncopied = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            saved.filter { e -> e.filePath?.let { copiedFile(dir, java.io.File(it), e.title, e.artist) == null } == true }.map { it.id }.toSet()
        }
    }
    val all = remember(filter, saved, files, recent) { filterSaved(filter, saved, files, recent) }
    val rows = if (filter != SavedFilter.NotCopied) all else uncopied?.let { u -> all.filter { it.song.id in u } }.orEmpty()
    val looking = filter == SavedFilter.NotCopied && uncopied == null
    val songs = rows.map { it.song }
    LazyColumn(modifier) {
        item {
            val n = if (folder) files.size else songs.size
            LibraryHeader(if (folder) LibraryView.Folder else LibraryView.Songs, if (n == 0) null else "$n ${if (folder) "file" else "song"}${if (n == 1) "" else "s"}", go) {
                if (songs.isNotEmpty()) {
                    Pill("Play all", Icons.Play, primary = true) { services.player.playList(songs, 0, filter.desktopQueue) }
                    Pill("Shuffle", Icons.Shuffle) { services.player.shuffleList(songs, filter.desktopQueue) }
                }
            }
            if (folder) FolderCard(services, files.size)
            else Row(Modifier.padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SavedFilter.entries.forEach { f -> Chip(f.desktopLabel, f == filter) { savedFilter = f } }
            }
            Spacer(Modifier.height(20.dp))
        }
        if (!folder) item { RestoreCard(services) }
        if (songs.isEmpty() && !looking) item {
            when (filter) {
                SavedFilter.NotCopied -> EmptyState("Everything is copied", "Every saved song has a copy in your Music folder.")
                SavedFilter.Phone -> EmptyState("No music files here", "MUVYN looks for songs in ${home(dir)} and every folder inside it.")
                SavedFilter.Lately -> EmptyState("Nothing played lately", "Songs you play from Saved show up here.")
                else -> EmptyState("Nothing saved yet", "Open any song's menu and choose Save. It plays here without internet.")
            }
        }
        itemsIndexed(rows, key = { _, r -> r.song.id }) { i, r ->
            SongLine(services, i + 1, r.song, state.current?.id == r.song.id, saved = r.saved, uncopied = !folder && uncopied?.contains(r.song.id) == true, copyMark = !folder, onClick = { services.player.playList(songs, i, filter.desktopQueue) })
        }
        item { Spacer(Modifier.height(24.dp + LocalBottomInset.current)) }
    }
}

/** The folder's path with ~ for the home folder. */
private fun home(dir: java.io.File) = dir.path.replaceFirst(System.getProperty("user.home"), "~")

/** Which folder the music folder is, how many songs it has, and a way to pick another. */
@Composable
private fun FolderCard(services: Services, count: Int) {
    val lib = services.library
    val dir by lib.musicFolder.folder.collectAsState()
    val scope = rememberCoroutineScope()
    Row(
        Modifier.padding(top = 18.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Palette.surface).border(1.dp, Palette.line, RoundedCornerShape(14.dp)).padding(horizontal = 18.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Icon(Icons.Folder, null, Modifier.size(22.dp), tint = Palette.ink)
        Column(Modifier.weight(1f)) {
            Text(home(dir), fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = Palette.ink, maxLines = 1)
            Text("$count ${if (count == 1) "song" else "songs"} on this computer", fontSize = 13.sp, color = Palette.ink2)
        }
        Text("Pick another folder", color = Palette.accent, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 1, softWrap = false,
            modifier = Modifier.clip(RoundedCornerShape(8.dp)).press(shape = RoundedCornerShape(8.dp)) { scope.launch { FilePicker.folder("Pick your music folder", dir)?.let { lib.musicFolder.choose(it); lib.musicFolder.refresh() } } }.padding(6.dp))
    }
}

/** After a backup is restored: the saved songs whose files didn't come with it, and what to do about them. */
@Composable
private fun RestoreCard(services: Services) {
    val queue = services.library.restoreQueue
    val ids by queue.ids.collectAsState()
    val status by queue.status.collectAsState()
    if (ids.isEmpty()) return
    val n = ids.size
    val (title, text) = when (val s = status) {
        RestoreStatus.Running -> "Downloading your saved songs" to "$n left. You can keep listening."
        RestoreStatus.NeedsWifi -> "$n waiting for Wi-Fi" to "Connect to Wi-Fi, then try again."
        is RestoreStatus.Failed -> "${s.count} ${if (s.count == 1) "song" else "songs"} didn't download" to "Check your connection, then try again."
        RestoreStatus.Idle -> "$n ${if (n == 1) "song was" else "songs were"} saved in your backup" to "Their music files didn't come with the backup. Download them to play without internet."
    }
    Row(
        Modifier.padding(top = 20.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Palette.surface).border(1.dp, Palette.line, RoundedCornerShape(16.dp)).padding(16.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(Modifier.size(46.dp).clip(RoundedCornerShape(14.dp)).background(Palette.accent.copy(alpha = 0.16f)), contentAlignment = Alignment.Center) { Icon(Icons.Download, null, Modifier.size(24.dp), tint = Palette.accent) }
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.Bold, fontSize = 16.sp)
            Text(text, color = Palette.ink2, fontSize = 14.sp)
        }
        if (status == RestoreStatus.Running) Pill("Stop") { queue.stop() }
        else {
            Pill("Forget them") { queue.forget() }
            Pill(if (n == 1) "Download 1 song" else "Download $n songs", primary = true) { queue.start(wifiOnly = false) }
        }
    }
}
