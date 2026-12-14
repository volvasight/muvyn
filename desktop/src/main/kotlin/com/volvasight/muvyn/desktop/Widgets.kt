package com.volvasight.muvyn.desktop

import dev.chrisbanes.haze.hazeEffect
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.focusRequester
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.ui.composed
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.volvasight.muvyn.data.db.toEntity
import com.volvasight.muvyn.data.source.Song
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
import com.volvasight.muvyn.data.NOTE_MAX
import com.volvasight.muvyn.data.Settings
import com.volvasight.muvyn.data.cleanNote
import com.volvasight.muvyn.data.cutName
import com.volvasight.muvyn.data.db.SongNoteEntity
import com.volvasight.muvyn.data.source.isLocal
import com.volvasight.muvyn.data.speedPitchLabel
import com.volvasight.muvyn.player.SleepState
import com.volvasight.muvyn.player.Trim
import com.volvasight.muvyn.player.canEndAt
import com.volvasight.muvyn.player.canStartAt
import com.volvasight.muvyn.player.clipText
import com.volvasight.muvyn.player.clockText
import com.volvasight.muvyn.data.DownloadState
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.roundToInt

/** Page heading with a quiet line under it and the page's buttons on the right. */
@Composable
fun PageHeader(title: String, subtitle: String? = null, actions: @Composable RowScope.() -> Unit = {}) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
        Column(Modifier.weight(1f)) {
            Text(title, fontFamily = Heading, fontSize = 44.sp, lineHeight = 46.sp, letterSpacing = (-1).sp, color = Palette.ink)
            if (subtitle != null) Text(subtitle, color = Palette.ink2, fontSize = 14.sp, modifier = Modifier.padding(top = 4.dp))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), content = actions)
    }
}

@Composable
fun Pill(text: String, icon: ImageVector? = null, primary: Boolean = false, accent: Boolean = false, glass: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    // accent: filled with the accent colour; glass: a dark see-through fill, for buttons over a picture
    // in the light theme the glass is white frost, so its dark text reads over the picture
    val fill = when { accent -> Palette.accent; primary -> Palette.ink; glass && !Palette.dark -> Color.White.copy(alpha = 0.82f); glass -> Color.Black.copy(alpha = 0.35f); else -> Color.Transparent }
    val ink = when { accent -> Color.White; primary -> Palette.bg; else -> Palette.ink }
    Row(
        Modifier.height(44.dp).alpha(if (enabled) 1f else 0.4f).focusRing(RoundedCornerShape(22.dp)).clip(RoundedCornerShape(22.dp)).background(fill)
            .then(if (primary || accent) Modifier else Modifier.border(1.dp, if (glass && !Palette.dark) Color.White.copy(alpha = 0.95f) else Palette.ink.copy(alpha = 0.2f), RoundedCornerShape(22.dp))).press(enabled = enabled, ring = false, onClick = onClick).padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (icon != null) Icon(icon, null, Modifier.size(20.dp), tint = ink)
        Text(text, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = ink)
    }
}

/** The window's background and Home's picture, for frosted glass over them (Home's rotation card). */
val LocalBannerHaze = androidx.compose.runtime.compositionLocalOf<dev.chrisbanes.haze.HazeState?> { null }

/**
 * Frosted glass: what is behind is blurred, then darkened. No fill colour of its own, so in the moment Home's picture
 * comes or goes it never flashes another colour.
 */
@Composable
fun Modifier.frosted(darken: Float = 0.45f): Modifier {
    val haze = LocalBannerHaze.current
    val tint = (if (Palette.dark) Color.Black else Color.White).copy(alpha = if (Palette.dark) darken else 0.6f)
    return if (haze == null) background(tint)
    else hazeEffect(haze) { style = dev.chrisbanes.haze.HazeStyle(backgroundColor = Color.Transparent, tint = dev.chrisbanes.haze.HazeTint(tint), blurRadius = 6.dp) }
}

/**
 * The search bar's and gear's fill: dark and see-through, the same on every page. No blur here: the blur catches up a
 * frame late when Home's picture comes or goes, and on the top row, seen on every page, that showed as a flash.
 */
@Composable
fun Modifier.glassFill(): Modifier = background((if (Palette.dark) Color.Black else Color.White).copy(alpha = if (Palette.dark) 0.45f else 0.6f))

/** A hairline down the left edge: where a side panel meets the page. */
fun Modifier.edgeLine() = drawBehind { drawLine(Palette.ink.copy(alpha = 0.1f), androidx.compose.ui.geometry.Offset(0f, 0f), androidx.compose.ui.geometry.Offset(0f, size.height), 1.dp.toPx()) }

@Composable
fun Chip(text: String, on: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.height(34.dp).clip(RoundedCornerShape(17.dp)).background(if (on) Palette.accent.copy(alpha = 0.18f) else Palette.high).press(shape = RoundedCornerShape(17.dp), onClick = onClick).padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
    ) { Text(text, fontSize = 13.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.SemiBold, color = if (on) Palette.accent else Palette.ink2) }
}

@Composable
fun SectionTitle(text: String, line: Boolean = true) = Column(Modifier.padding(top = 28.dp, bottom = 8.dp)) {
    Text(text, fontFamily = Heading, fontSize = 22.sp, color = Palette.ink, modifier = Modifier.padding(bottom = if (line) 8.dp else 4.dp))
    if (line) Box(Modifier.fillMaxWidth().height(1.dp).background(Palette.ink.copy(alpha = 0.14f)))
}

@Composable
fun EmptyState(title: String, text: String, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().padding(top = 60.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(title, fontFamily = Heading, fontSize = 24.sp, color = Palette.ink)
        Text(text, color = Palette.ink2, fontSize = 14.sp, modifier = Modifier.padding(top = 6.dp))
    }
}

/** How many covers sit in each row of a playlist's default cover, by how many songs it has; the phone's layouts. */
internal fun mosaicRows(songs: Int): List<Int> = when (songs) { 0 -> emptyList(); 1 -> listOf(1); 2 -> listOf(1, 1); 3 -> listOf(1, 2); else -> listOf(2, 2) }

/**
 * A playlist's cover. [custom] is the picture the listener chose; without one, the first songs' covers: one whole, two
 * as bands, three as a wide band over two squares, four or more as a 2 by 2. An empty playlist shows a list icon.
 */
@Composable
fun Mosaic(covers: List<String?>, size: Dp, radius: Dp = 14.dp, custom: String? = null) {
    val shape = RoundedCornerShape(radius)
    Box(Modifier.size(size).clip(shape).background(Palette.high), contentAlignment = Alignment.Center) {
        val rows = mosaicRows(covers.size)
        when {
            custom != null -> Cover(custom, size, shape, large = true)
            rows.isEmpty() -> Icon(Icons.List, null, Modifier.size((size * .27f).coerceIn(36.dp, 112.dp)), tint = Palette.ink2)
            else -> Column(Modifier.fillMaxSize()) {
                val starts = rows.runningFold(0, Int::plus)
                rows.forEachIndexed { r, n ->
                    Row(Modifier.weight(1f).fillMaxWidth()) { for (c in 0 until n) CoverFill(covers[starts[r] + c], Modifier.weight(1f).fillMaxHeight(), large = n == 1) }
                }
            }
        }
    }
}

/** A cover with the name under it, the way Home and Playlists show a song or a playlist. */
@Composable
fun CoverCard(title: String, subtitle: String, cover: @Composable (Dp) -> Unit, width: Dp = 180.dp, onClick: () -> Unit) {
    val src = remember { MutableInteractionSource() }
    val hot by src.collectIsHoveredAsState()
    val lift by animateFloatAsState(if (hot) 1.04f else 1f, tween(200))
    // no grey box: the cover lifts a little and the name warms up
    Column(Modifier.width(width).press(src, tint = false, onClick = onClick)) {
        Box(Modifier.graphicsLayer { scaleX = lift; scaleY = lift }) { cover(width) }
        Text(title, fontFamily = Display, fontSize = 17.sp, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, color = if (hot) Palette.accent else Palette.ink, modifier = Modifier.padding(top = 10.dp))
        Text(subtitle, color = Palette.ink2, fontSize = 13.sp, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
    }
}

/** A name typed into a small window: new playlist, rename. */
@Composable
fun NameDialog(title: String, confirm: String, initial: String, onDismiss: () -> Unit, onDone: (String) -> Unit) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss, containerColor = Palette.surface,
        title = { Text(title, fontFamily = Heading, fontSize = 22.sp) },
        text = {
            OutlinedTextField(
                text, { text = it }, singleLine = true, label = { Text("Name") }, shape = RoundedCornerShape(16.dp),
                modifier = Modifier.onEnter { if (text.isNotBlank()) onDone(text.trim()) },
            )
        },
        confirmButton = { TextButton({ if (text.isNotBlank()) onDone(text.trim()) }) { Text(confirm, color = Palette.accent) } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel", color = Palette.ink2) } },
    )
}

@Composable
fun ConfirmDialog(title: String, text: String, confirm: String, onDismiss: () -> Unit, onDone: () -> Unit) = AlertDialog(
    onDismissRequest = onDismiss, containerColor = Palette.surface, title = { Text(title, fontFamily = Heading, fontSize = 22.sp) }, text = { Text(text, color = Palette.ink2) },
    confirmButton = { TextButton(onDone) { Text(confirm, color = Palette.danger) } },
    dismissButton = { TextButton(onDismiss) { Text("Cancel", color = Palette.ink2) } },
)

/**
 * A song in a list: number, cover, name, length, and a menu. [extra] adds entries to the menu (Remove from this playlist).
 */
@Composable
fun SongLine(services: Services, number: Int?, s: Song, playing: Boolean, saved: Boolean = false, uncopied: Boolean = false, copyMark: Boolean = false, extra: @Composable (close: () -> Unit) -> Unit = {}, selected: Boolean? = null, onPick: ((range: Boolean) -> Unit)? = null, onClick: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    // Ctrl or Shift held at the press: picking starts (or goes on), and the song does not play
    val held = remember { BooleanArray(2) }
    Row(
        Modifier.fillMaxWidth().height(62.dp).clip(RoundedCornerShape(8.dp)).tickKeys(held)
            .press(shape = RoundedCornerShape(8.dp), onClick = { if (onPick != null && (selected != null || held[0] || held[1])) onPick(held[1] && !held[0]) else onClick() }).padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (selected != null) Box(Modifier.width(36.dp)) { TickBox(selected) }
        else if (number != null) Text(number.toString(), fontFamily = Display, fontStyle = androidx.compose.ui.text.font.FontStyle.Italic, color = Palette.ink.copy(alpha = 0.4f), fontSize = 14.sp, maxLines = 1, softWrap = false, modifier = Modifier.width(36.dp))
        Cover(s.thumbnailUrl ?: s.localThumbPath, 44.dp, RoundedCornerShape(6.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(s.title, fontFamily = Display, fontSize = 18.sp, maxLines = 1, color = if (playing) Palette.accent else Palette.ink, modifier = Modifier.weight(1f, fill = false))
                if (saved) Icon(Icons.Saved, "Saved", Modifier.size(15.dp), tint = Palette.accent)
            }
            // a song being saved shows how far it is where the artist goes
            val dl by services.library.downloads.state(s.id).collectAsState()
            when (val d = dl) {
                is DownloadState.Downloading -> if (d.progress > 0f) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SaveRing(d.progress, 12.dp); Text("Saving · ${(d.progress * 100).toInt()}%", color = Palette.accent, fontSize = 13.sp, maxLines = 1)
                } else SavingLine("Waiting")
                DownloadState.Waiting -> SavingLine("Waiting")
                else -> Text(s.artist, color = Palette.ink2, fontSize = 13.sp, maxLines = 1)
            }
        }
        // [copyMark]: a list that says which songs have no copy in the Music folder keeps a place for the mark on every row
        if (uncopied) Tip("Not in your Music folder yet") {
            Box(Modifier.size(28.dp), contentAlignment = Alignment.Center) { Icon(Icons.NotIn, "Not in your Music folder yet", Modifier.size(18.dp), tint = Palette.ink.copy(alpha = 0.5f)) }
        } else if (copyMark) Spacer(Modifier.width(28.dp))
        TimeText(clock(s.durationSec * 1000), Palette.ink2, 13.sp)
        if (selected != null) Spacer(Modifier.width(32.dp))
        else Box {
            Box(Modifier.size(32.dp).clip(CircleShape).press(shape = CircleShape) { menu = true }, contentAlignment = Alignment.Center) { Icon(Icons.More, "More", Modifier.size(20.dp), tint = Palette.ink2) }
            if (menu) SongMenu(services, s, { menu = false }, extra)
        }
    }
}

@Composable
private fun SavingLine(text: String) = Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
    SaveRing(0f, 12.dp); Text(text, color = Palette.ink2, fontSize = 13.sp, maxLines = 1)
}

/** Copies a saved song into the Music folder (see [exportToMusic]); true when the copy is there. */
private suspend fun copySaved(lib: Library, song: Song): Boolean = lib.exportSaved(song) != null

/** The ⋮ menu of a song. The sleep timer, speed and pitch and the trim show only for the song that plays. */
@Composable
fun SongMenu(services: Services, song: Song, close: () -> Unit, extra: @Composable (() -> Unit) -> Unit) {
    val lib = services.library
    val scope = rememberCoroutineScope()
    var saved by remember { mutableStateOf(false) }
    var exported by remember { mutableStateOf<Boolean?>(null) }
    // what the menu shows: its main list, the playlists to add to, or the sleep timer's choices
    var view by remember { mutableStateOf("main") }
    var naming by remember { mutableStateOf(false) }
    var noting by remember { mutableStateOf(false) }
    var tuning by remember { mutableStateOf(false) }
    LaunchedEffect(song.id) {
        val row = lib.db.songs().get(song.id)
        saved = row?.isSaved == true
        // a song copied before (even in an earlier run) says so, since the copy is a file that can be looked for
        val file = row?.filePath?.let { java.io.File(it) }
        if (file != null && withContext(kotlinx.coroutines.Dispatchers.IO) { copiedFile(lib.musicFolder.folder.value, file, song.title, song.artist) } != null) exported = true
    }
    val lists by lib.db.playlists().observePlaylists().collectAsState(emptyList())
    val note by remember(song.id) { lib.db.notes().observe(song.id) }.collectAsState(null)
    val state by services.player.state.collectAsState()
    val playingThis = state.current?.id == song.id
    DropdownMenu(!noting && !tuning, close, containerColor = Palette.surface) {
        when (view) {
            "main" -> {
                // the playing song is already there, and a song already waiting is moved or left alone, never listed twice
                val waiting = (state.currentIndex + 1 until state.queue.size).filter { state.queue[it].id == song.id }
                if (!playingThis) {
                    DropdownMenuItem({ Text("Play next") }, onClick = {
                        if (state.queue.isEmpty()) services.player.playList(listOf(song), 0)
                        else { waiting.sortedDescending().forEach { services.player.remove(it, song.id) }; services.player.insert(state.currentIndex + 1, song, null) }
                        close()
                    })
                    if (waiting.isEmpty()) DropdownMenuItem({ Text("Add to queue") }, onClick = {
                        if (state.queue.isEmpty()) services.player.playList(listOf(song), 0) else services.player.insert(state.queue.size, song, null)
                        close()
                    })
                }
                if (!song.isLocal) DropdownMenuItem({ Text(if (saved) "Remove from saved" else "Save") }, onClick = {
                    scope.launch { if (saved) lib.downloads.remove(song.id) else lib.downloads.save(song) }
                    close()
                })
                // both steps at once: the menu closes, the song is saved, and when it has arrived it is copied
                if (!saved && !song.isLocal) DropdownMenuItem({ Text("Save and copy to Music folder") }, onClick = {
                    scope.launch { lib.downloads.save(song); copySaved(lib, song) }
                    close()
                })
                // a saved song as a plain file in the Music folder chosen in Settings; the label says how it went, since the menu stays open
                if (saved && !song.isLocal) DropdownMenuItem({ Text(when (exported) { null -> "Copy to Music folder"; true -> "In your Music folder"; false -> "Couldn't copy it" }) }, onClick = {
                    if (exported == null) scope.launch(kotlinx.coroutines.Dispatchers.IO) { exported = copySaved(lib, song) }
                })
                DropdownMenuItem({ Text("Add to a playlist") }, onClick = { view = "lists" })
                // the link (the phone's words, which MUVYN reads back in Import) or a picture
                DropdownMenuItem({ Text("Share…") }, onClick = { services.sharing = ShareTarget.of(song); close() })
                DropdownMenuItem({ Text(if (note == null) "Add a note" else "Edit note") }, onClick = { noting = true })
                extra(close)
                // a Smart shuffle suggestion: out of the queue (the playing one skips on) and never suggested again
                val tip = state.queue.indexOfFirst { it.id == song.id && it.suggested }
                if (song.suggested && tip >= 0) DropdownMenuItem({ Text("Not this song") }, onClick = {
                    lib.setNotSuggested(song.id, true); services.player.remove(tip, song.id); close()
                })
                if (playingThis) PlayingItems(services, state, { view = "sleep" }, { tuning = true }, close)
            }
            "lists" -> {
                DropdownMenuItem({ Text("New playlist…", color = Palette.accent) }, onClick = { naming = true })
                lists.forEach { p ->
                    DropdownMenuItem({ Text(p.name) }, onClick = {
                        scope.launch { lib.db.songs().upsert(song.toEntity()); lib.db.playlists().addSong(p.id, song.id) }
                        close()
                    })
                }
            }
            "sleep" -> services.sleep?.let { SleepChoices(it, close) }
        }
    }
    if (naming) NameDialog("New playlist", "Create", "", { naming = false }) { name ->
        scope.launch { val id = lib.db.playlists().create(name); lib.db.songs().upsert(song.toEntity()); lib.db.playlists().addSong(id, song.id) }
        naming = false; close()
    }
    if (noting) NoteDialog(services, song.id, note.orEmpty(), close)
    if (tuning) SpeedPitchDialog(lib.settings, close)
}

/** The playing song's own entries: sleep timer, speed and pitch, and where it starts and ends. */
@Composable
private fun PlayingItems(services: Services, state: com.volvasight.muvyn.player.PlayerUiState, onSleep: () -> Unit, onTune: () -> Unit, close: () -> Unit) {
    val player = services.player
    val song = state.current ?: return
    HorizontalDivider(Modifier.padding(vertical = 4.dp), color = Palette.ink.copy(alpha = 0.1f))
    services.sleep?.let { timer ->
        val sleep by timer.state.collectAsState()
        val left by produceState("", sleep) {
            while (true) {
                value = when (sleep) {
                    is SleepState.Minutes -> " · ${clockText(timer.remainingMs() ?: 0)} left"
                    SleepState.EndOfSong -> " · after this song"
                    SleepState.Off -> ""
                }
                delay(1_000)
            }
        }
        DropdownMenuItem({ Text("Sleep timer$left") }, onClick = onSleep)
    }
    val speed by services.library.settings.speed.collectAsState()
    val pitch by services.library.settings.pitch.collectAsState()
    DropdownMenuItem({ Text("Speed and pitch" + (speedPitchLabel(speed, pitch)?.let { " · $it" } ?: "")) }, onClick = onTune)
    // a point is set where the song is now, so these need it playing; once trimmed, one tap undoes it
    val old = state.trim
    if (old == null) {
        val position by player.position.collectAsState()
        if (canStartAt(position, state.wholeMs)) DropdownMenuItem({ Text("Start this song here · ${clipText(position)}") }, onClick = {
            player.setTrim(song.id, Trim(position)); close()
        })
        if (canEndAt(position)) DropdownMenuItem({ Text("End this song here · ${clipText(position)}") }, onClick = {
            player.setTrim(song.id, Trim(endMs = position), skip = true); close()
        })
    } else DropdownMenuItem({ Text("Play the whole song · now ${old.note(state.wholeMs)}") }, onClick = { player.setTrim(song.id, null); close() })
}

/** The sleep timer's choices, inside the menu. Each one starts over from now. */
@Composable
private fun SleepChoices(timer: SleepTimer, close: () -> Unit) {
    val sleep by timer.state.collectAsState()
    val note by produceState("", sleep) {
        while (true) {
            value = when (sleep) {
                SleepState.Off -> "Music fades out and stops. Play starts again from there."
                is SleepState.Minutes -> "Stops in ${clockText(timer.remainingMs() ?: 0)}. Pick a new time to start over."
                SleepState.EndOfSong -> "Stops after this song. Pick a new time to start over."
            }
            delay(1_000)
        }
    }
    Text(note, color = Palette.ink2, fontSize = 13.sp, modifier = Modifier.widthIn(max = 280.dp).padding(horizontal = 16.dp, vertical = 8.dp))
    if (sleep != SleepState.Off) DropdownMenuItem({ Text("Turn off timer", color = Palette.danger) }, onClick = { timer.off(); close() })
    listOf(15, 30, 45, 60).forEach { m ->
        val on = (sleep as? SleepState.Minutes)?.minutes == m
        DropdownMenuItem({ Text(if (m == 60) "1 hour" else "$m minutes", color = if (on) Palette.accent else Color.Unspecified) }, onClick = { timer.start(m); close() })
    }
    DropdownMenuItem({ Text("End of this song", color = if (sleep == SleepState.EndOfSong) Palette.accent else Color.Unspecified) }, onClick = { timer.startEndOfSong(); close() })
}

/** Writes, changes or deletes the note on a song. Empty saves as no note. */
@Composable
fun NoteDialog(services: Services, songId: String, initial: String, onDismiss: () -> Unit) {
    var text by remember { mutableStateOf(initial) }
    fun save(raw: String) {
        val clean = cleanNote(raw)
        val notes = services.library.db.notes()
        services.scope.launch { if (clean.isEmpty()) notes.delete(songId) else notes.put(SongNoteEntity(songId, clean, System.currentTimeMillis())) }
        onDismiss()
    }
    AlertDialog(
        onDismissRequest = onDismiss, containerColor = Palette.surface,
        title = { Text(if (initial.isEmpty()) "Add a note" else "Edit note", fontFamily = Heading, fontSize = 22.sp) },
        text = {
            OutlinedTextField(
                text, { text = cutName(it.replace('\n', ' '), NOTE_MAX) }, maxLines = 4, placeholder = { Text("What this song means to you") },
                shape = RoundedCornerShape(16.dp), modifier = Modifier.onEnter { save(text) },
            )
        },
        confirmButton = { TextButton({ save(text) }) { Text("Save", color = Palette.accent) } },
        dismissButton = {
            Row {
                if (initial.isNotEmpty()) TextButton({ save("") }) { Text("Delete", color = Palette.danger) }
                TextButton(onDismiss) { Text("Cancel", color = Palette.ink2) }
            }
        },
    )
}

/** Speed (half to double) and pitch (6 steps either way), heard at once and kept for every song until set back. */
@Composable
fun SpeedPitchDialog(settings: Settings, onDismiss: () -> Unit) {
    val speed by settings.speed.collectAsState()
    val pitch by settings.pitch.collectAsState()
    AlertDialog(
        onDismissRequest = onDismiss, containerColor = Palette.surface,
        title = { Text("Speed and pitch", fontFamily = Heading, fontSize = 22.sp) },
        text = {
            Column(Modifier.width(340.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Speed", color = Palette.ink)
                    Text(speedPitchLabel(speed, 0) ?: "1×", color = Palette.accent, fontWeight = FontWeight.SemiBold)
                }
                // steps of 0.05 between 0.5 and 2
                Track(speed - .5f, 1.5f, Palette.accent, { settings.setSpeed(((it + .5f) * 20).roundToInt() / 20f) }, {}, Modifier.fillMaxWidth().padding(vertical = 8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(.75f, 1f, 1.25f, 1.5f).forEach { x -> Chip(speedPitchLabel(x, 0) ?: "1×", abs(speed - x) < .001f) { settings.setSpeed(x) } }
                }
                Row(Modifier.fillMaxWidth().padding(top = 22.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Pitch", color = Palette.ink)
                    Text(speedPitchLabel(1f, pitch) ?: "Normal", color = Palette.accent, fontWeight = FontWeight.SemiBold)
                }
                Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Chip("−", false) { if (pitch > -6) settings.setPitch(pitch - 1) }
                    Text(
                        when { pitch == 0 -> "Normal"; pitch > 0 -> "$pitch ${if (pitch == 1) "step" else "steps"} higher"; else -> "${-pitch} ${if (pitch == -1) "step" else "steps"} lower" },
                        color = Palette.ink, textAlign = TextAlign.Center, modifier = Modifier.weight(1f),
                    )
                    Chip("+", false) { if (pitch < 6) settings.setPitch(pitch + 1) }
                }
            }
        },
        confirmButton = { TextButton(onDismiss) { Text("Done", color = Palette.accent) } },
        dismissButton = {
            if (speed != 1f || pitch != 0) TextButton({ settings.setSpeed(1f); settings.setPitch(0) }) { Text("Back to normal", color = Palette.ink2) }
        },
    )
}

/** The artist under a song's name; a Smart shuffle suggestion gets the sparkle and says so. */
@Composable
fun Artist(s: Song, size: androidx.compose.ui.unit.TextUnit) = Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
    if (s.suggested) Icon(Icons.Sparkle, null, Modifier.size(11.dp), tint = Palette.accent)
    Text(if (s.suggested) "${s.artist} · suggested for you" else s.artist, color = Palette.ink2, fontSize = size, maxLines = 1)
}

/**
 * A time like 3:52 with every digit in a slot as wide as the widest one, so times in a column line up. Albert Sans has no
 * equal-width digits of its own (no "tnum"); its 4 is the widest, .655 of the size.
 */
@Composable
fun TimeText(text: String, color: Color, size: androidx.compose.ui.unit.TextUnit) = Row {
    text.forEach { c ->
        if (c.isDigit()) Box(Modifier.width((size.value * .66f).dp), contentAlignment = Alignment.Center) { Text(c.toString(), color = color, fontSize = size, maxLines = 1, softWrap = false) }
        else Text(c.toString(), color = color, fontSize = size)
    }
}

/** Pause while the listener wants sound, a ring while the song is on its way, Play otherwise; the phone's PlayGlyph. */
@Composable
fun PlayGlyph(state: com.volvasight.muvyn.player.PlayerUiState, size: Dp, tint: Color) {
    if (state.loading) CircularProgressIndicator(Modifier.size(size).padding(size / 10), color = tint, strokeWidth = size / 10)
    else Icon(if (state.wantsPlay) Icons.Pause else Icons.Play, if (state.wantsPlay) "Pause" else "Play", Modifier.size(size), tint = tint)
}

/** True once the song has been loading for [afterMs] without sound, so "slow" is only said when it is. */
@Composable
fun rememberSlow(loading: Boolean, afterMs: Long = 8_000): Boolean {
    var slow by remember { mutableStateOf(false) }
    LaunchedEffect(loading) { slow = false; if (loading) { kotlinx.coroutines.delay(afterMs); slow = true } }
    return slow && loading
}

const val SLOW_TEXT = "Connection is slow"

/**
 * Anything you can click: the hand cursor, a light tint under the mouse and a darker one while pressed. A place with its
 * own hover look (a cover that lifts, a nav underline) passes [tint] false and keeps only the hand.
 * Focused by keys it shows the focus ring just inside its edge; a place with [focusRing] before its clip passes [ring] false.
 */
fun Modifier.press(
    src: MutableInteractionSource? = null, enabled: Boolean = true, role: androidx.compose.ui.semantics.Role? = null, tint: Boolean = true,
    shape: androidx.compose.ui.graphics.Shape = androidx.compose.ui.graphics.RectangleShape, ring: Boolean = true, onClick: () -> Unit,
): Modifier = composed {
    val s = src ?: remember { MutableInteractionSource() }
    val hovered by s.collectIsHoveredAsState()
    val pressed by s.collectIsPressedAsState()
    val focused by s.collectIsFocusedAsState()
    val keyed = focused && InputMode.keyboard
    // the focused button is known to the window: Space presses it, and the shortcut list gives focus back to it
    val me = remember { androidx.compose.ui.focus.FocusRequester() }
    val click by rememberUpdatedState(onClick)
    LaunchedEffect(focused) { if (focused) InputMode.focused = me to { click() } else if (InputMode.focused?.first === me) InputMode.focused = null }
    DisposableEffect(Unit) { onDispose { if (InputMode.focused?.first === me) InputMode.focused = null } }
    val accent = Palette.accent
    Modifier
        .then(if (enabled) Modifier.pointerHoverIcon(PointerIcon.Hand) else Modifier)
        .then(if (tint && enabled) Modifier.background(pressTint(hovered || (keyed && ring), pressed), shape) else Modifier)
        .then(if (ring) Modifier.drawWithContent { drawContent(); if (focused && InputMode.keyboard) ringInside(shape, accent) } else Modifier)
        .focusRequester(me)
        .hoverable(s, enabled)
        .clickable(s, null, enabled, role = role, onClick = onClick)
}

internal fun pressTint(hovered: Boolean, pressed: Boolean): Color = Palette.ink.copy(alpha = if (pressed) 0.10f else if (hovered) 0.055f else 0f)
