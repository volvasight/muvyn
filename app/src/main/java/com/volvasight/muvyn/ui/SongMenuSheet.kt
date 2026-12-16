package com.volvasight.muvyn.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Switch
import androidx.compose.ui.semantics.Role
import com.volvasight.muvyn.ui.settings.switchColors
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.volvasight.muvyn.data.db.PlaylistWithCounts
import com.volvasight.muvyn.data.source.Song
import com.volvasight.muvyn.player.PlayerUiState
import com.volvasight.muvyn.ui.components.SongRow
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.text.font.FontWeight
import com.volvasight.muvyn.player.SleepState
import com.volvasight.muvyn.player.clockText
import com.volvasight.muvyn.data.speedPitchLabel
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import kotlin.math.roundToInt
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.layout.offset
import com.volvasight.muvyn.player.SoundStyle
import com.volvasight.muvyn.player.Trim
import com.volvasight.muvyn.player.clipText
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.IconButton
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.setValue
import androidx.compose.ui.draw.clip
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState

/** [switch] makes the row a switch showing that state: a tap flips it and the menu stays open. */
data class MenuAction(val label: String, val icon: ImageVector? = null, val lineAbove: Boolean = false, val switch: Boolean? = null, val onClick: () -> Unit)

@Composable
private fun ActionRow(label: String, icon: ImageVector? = null, color: Color = Color.Unspecified, tick: Boolean = false, switch: Boolean? = null, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().defaultMinSize(minHeight = 56.dp)
            .let { if (switch != null) it.toggleable(switch, role = Role.Switch) { onClick() } else it.clickable(onClick = onClick) }
            .padding(horizontal = 24.dp, vertical = 12.dp),
        Arrangement.spacedBy(16.dp), Alignment.CenterVertically,
    ) {
        if (icon != null) Icon(icon, null, Modifier.size(24.dp), tint = color.takeOrElse { LocalContentColor.current }) else Spacer(Modifier.size(24.dp))
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, color = color, fontWeight = if (color.isSpecified) FontWeight.SemiBold else null)
        if (tick) Icon(Icons.Check, "Already in this playlist", Modifier.size(24.dp), tint = MaterialTheme.colorScheme.primary)
        if (switch != null) Switch(switch, null, colors = switchColors())
    }
}

/**
 * The three-dot menu for any song row. [actions] are the choices that depend on where the row lives. [trimNote] ("plays
 * 0:15 to 3:40") shows with scissors after the artist, for a trimmed song.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SongMenuSheet(song: Song, actions: List<MenuAction>, trimNote: String? = null, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismiss, containerColor = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)) {
        // scrolls: on a short phone the longer Now playing menu would otherwise run off the bottom
        Column(Modifier.navigationBarsPadding().verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
            Row(Modifier.padding(start = 24.dp, end = 24.dp, bottom = 6.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
            com.volvasight.muvyn.ui.components.Cover(song.id, song.thumbnailUrl, song.localThumbPath, 48.dp, radius = 6.dp)
            Column(Modifier.weight(1f)) {
            Text(song.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            Row(Modifier.padding(vertical = 2.dp), Arrangement.spacedBy(5.dp), Alignment.CenterVertically) {
                if (song.suggested) Icon(Icons.Sparkle, null, Modifier.size(13.dp), tint = MaterialTheme.colorScheme.primary)
                Text(if (song.suggested) "${song.artist} · suggested for you" else song.artist, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                if (trimNote != null) {
                    Text("·", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Icon(Icons.Cut, null, Modifier.size(13.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(trimNote, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                }
            }
            }
            }
            actions.forEach { a ->
                if (a.lineAbove) HorizontalDivider(Modifier.padding(horizontal = 24.dp, vertical = 6.dp), color = MaterialTheme.colorScheme.outlineVariant)
                ActionRow(a.label, a.icon, switch = a.switch) { a.onClick(); if (a.switch == null) onDismiss() }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddToPlaylistSheet(
    songTitle: String, playlists: List<PlaylistWithCounts>, holding: Set<Long>,
    onPick: (PlaylistWithCounts, Boolean) -> Unit, onNew: () -> Unit, onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismiss, containerColor = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)) {
        Column(Modifier.navigationBarsPadding().verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
            Text("Add to playlist", Modifier.padding(horizontal = 24.dp, vertical = 8.dp), style = MaterialTheme.typography.headlineSmall)
            val inCount = playlists.count { it.id in holding }
            Text(
                if (inCount == 0) songTitle else "$songTitle · already in $inCount",
                Modifier.padding(start = 24.dp, end = 24.dp, bottom = 8.dp), style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            )
            playlists.forEach { p ->
                val has = p.id in holding
                ActionRow(p.name, Icons.List, tick = has) { onPick(p, has); onDismiss() }
            }
            ActionRow("New playlist", Icons.Plus) { onNew(); onDismiss() }
        }
    }
}

/**
 * The songs after the playing one, in the order they will play. Scrolls, because the queue grows by about 20 similar
 * songs every time it runs out. With [onMove] and [onRemove] they can be dragged by their handle and swiped away.
 * [rowColor] is put under a row only while it moves, so the red bin under it doesn't show through.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QueueList(
    state: PlayerUiState, saved: Set<String> = emptySet(), onSuggestionMore: (Int) -> Unit = {},
    onMove: ((Int, Int) -> Unit)? = null, onRemove: ((Int) -> Unit)? = null, modifier: Modifier = Modifier,
    rowColor: Color = MaterialTheme.colorScheme.surface, onPick: (Int) -> Unit,
) {
    // follows the finger while dragging; the player's next change replaces it with what it will really play
    var list by remember(state.queue, state.order, state.currentIndex) { mutableStateOf(state.upNextIndices().drop(1)) }
    var dragFrom by remember { mutableStateOf(-1) }
    val listState = rememberLazyListState()
    val reorder = rememberReorderableLazyListState(listState) { from, to ->
        list = list.toMutableList().apply { add(to.index, removeAt(from.index)) }
    }
    LazyColumn(modifier.testTag("queue_list"), listState, contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp)) {
        // the queue position is in the key: the same song can be queued twice
        items(list, key = { "${state.queue[it].id}/$it" }) { i ->
            val s = state.queue[i]
            ReorderableItem(reorder, "${s.id}/$i", enabled = onMove != null) { dragging ->
                val swipe = rememberSwipeToDismissBoxState()
                LaunchedEffect(swipe.currentValue) {
                    if (swipe.currentValue == SwipeToDismissBoxValue.Settled) return@LaunchedEffect
                    list = list - i
                    onRemove?.invoke(i)
                    // back to rest: the list keeps this state and would show the row swiped away if it comes back with Undo
                    swipe.snapTo(SwipeToDismissBoxValue.Settled)
                }
                SwipeToDismissBox(
                    swipe, backgroundContent = { RemoveBackground(swipe.dismissDirection) },
                    gesturesEnabled = onRemove != null && !dragging,
                ) {
                    val lift by animateDpAsState(if (dragging) 8.dp else 0.dp, label = "lift")
                    val moving = dragging || swipe.dismissDirection != SwipeToDismissBoxValue.Settled
                    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp), shadowElevation = lift, color = if (moving) rowColor else Color.Transparent) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            // positions count from the playing song: 1 is next
                            if (onMove != null) IconButton(
                                {},
                                Modifier.draggableHandle(
                                    onDragStarted = { dragFrom = list.indexOf(i) + 1 },
                                    onDragStopped = { (list.indexOf(i) + 1).let { to -> if (dragFrom > 0 && to > 0 && to != dragFrom) onMove(dragFrom, to) } },
                                ).size(48.dp).semantics {
                                    // TalkBack can't drag or swipe: the same moves are offered as actions on the handle
                                    val at = list.indexOf(i) + 1
                                    customActions = listOfNotNull(
                                        if (at > 1) CustomAccessibilityAction("Move up") { list = list.moved(at - 1, at - 2); onMove(at, at - 1); true } else null,
                                        if (at < list.size) CustomAccessibilityAction("Move down") { list = list.moved(at - 1, at); onMove(at, at + 1); true } else null,
                                        if (onRemove != null) CustomAccessibilityAction("Remove from queue") { list = list - i; onRemove(i); true } else null,
                                    )
                                },
                            ) { Icon(Icons.DragHandle, "Move ${s.title}") }
                            SongRow(s, s.id in saved, { onPick(i) }, if (s.suggested) { { onSuggestionMore(i) } } else null, Modifier.weight(1f).padding(start = 4.dp))
                        }
                    }
                }
            }
        }
    }
}

/** Shown under a row while it is swiped away. */
@Composable
private fun RemoveBackground(direction: SwipeToDismissBoxValue) {
    // nothing at rest: the rows sit on the page's own colour
    Box(
        Modifier.fillMaxSize().clip(RoundedCornerShape(14.dp)).let { if (direction != SwipeToDismissBoxValue.Settled) it.background(MaterialTheme.colorScheme.errorContainer) else it }.padding(horizontal = 20.dp),
        if (direction == SwipeToDismissBoxValue.StartToEnd) Alignment.CenterStart else Alignment.CenterEnd,
    ) { if (direction != SwipeToDismissBoxValue.Settled) Icon(Icons.Trash, "Remove from queue", tint = MaterialTheme.colorScheme.onErrorContainer) }
}

/** Sleep timer choices, from the Now playing menu or its countdown pill. Each choice starts over from now. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SleepTimerSheet(state: SleepState, left: () -> Long?, onMinutes: (Int) -> Unit, onEndOfSong: () -> Unit, onOff: () -> Unit, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismiss, containerColor = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)) {
        Column(Modifier.navigationBarsPadding().padding(bottom = 16.dp)) {
            Text("Sleep timer", Modifier.padding(horizontal = 24.dp), style = MaterialTheme.typography.headlineSmall)
            val note by produceState("", state) {
                while (true) {
                    value = when (state) {
                        SleepState.Off -> "Music fades out and stops. The app keeps your place, so it starts again from there."
                        is SleepState.Minutes -> "Stops in ${clockText(left() ?: 0)}. Pick a new time to start over."
                        SleepState.EndOfSong -> "Stops after this song. Pick a new time to start over."
                    }
                    delay(1_000)
                }
            }
            Text(note, Modifier.padding(horizontal = 24.dp).padding(top = 4.dp, bottom = 8.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (state != SleepState.Off) {
                ActionRow("Turn off timer", Icons.Close, MaterialTheme.colorScheme.error) { onOff(); onDismiss() }
                HorizontalDivider(Modifier.padding(horizontal = 24.dp, vertical = 6.dp), color = MaterialTheme.colorScheme.outlineVariant)
            }
            val picked = MaterialTheme.colorScheme.primary
            listOf(15, 30, 45, 60).forEach { m ->
                val on = (state as? SleepState.Minutes)?.minutes == m
                ActionRow(if (m == 60) "1 hour" else "$m minutes", if (on) Icons.Check else Icons.Clock, if (on) picked else Color.Unspecified) { onMinutes(m); onDismiss() }
            }
            val end = state == SleepState.EndOfSong
            ActionRow("End of this song", if (end) Icons.Check else Icons.Clock, if (end) picked else Color.Unspecified) { onEndOfSong(); onDismiss() }
        }
    }
}

/**
 * The one-tap sound styles, then speed (half to double) and pitch (6 steps either way), all heard at once and
 * kept until "Back to normal". A style is a layer over the speed and pitch below it, so Normal brings back
 * exactly what was set there.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SpeedPitchSheet(speed: Float, pitch: Int, style: SoundStyle, onSpeed: (Float) -> Unit, onPitch: (Int) -> Unit, onStyle: (SoundStyle) -> Unit, onDismiss: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    ModalBottomSheet(onDismiss, containerColor = scheme.surface, shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)) {
        Column(Modifier.navigationBarsPadding().padding(horizontal = 24.dp).padding(bottom = 20.dp)) {
            Text("Speed, pitch and style", style = MaterialTheme.typography.headlineSmall)
            Text("Sound style", Modifier.padding(top = 16.dp), style = MaterialTheme.typography.bodyLarge)
            SoundStyle.entries.chunked(3).forEach { row ->
                Row(Modifier.fillMaxWidth().padding(top = 8.dp), Arrangement.spacedBy(8.dp)) {
                    row.forEach { s ->
                        androidx.compose.material3.FilterChip(
                            s == style, { onStyle(s) },
                            { Text(s.label, Modifier.fillMaxWidth(), textAlign = androidx.compose.ui.text.style.TextAlign.Center, maxLines = 1) },
                            Modifier.weight(1f), shape = CircleShape,
                            colors = androidx.compose.material3.FilterChipDefaults.filterChipColors(selectedContainerColor = scheme.primary, selectedLabelColor = scheme.onPrimary),
                        )
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = 16.dp), Arrangement.SpaceBetween) {
                Text("Speed", style = MaterialTheme.typography.bodyLarge)
                Text(speedPitchLabel(speed, 0) ?: "1×", style = MaterialTheme.typography.titleMedium, color = scheme.primary)
            }
            // snaps to steps of 0.05 between 0.5 and 2, without a dot drawn for each step
            androidx.compose.material3.Slider(speed, { onSpeed((it * 20).roundToInt() / 20f) }, valueRange = .5f..2f, modifier = Modifier.semantics { contentDescription = "Speed" })
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
                listOf(.75f, 1f, 1.25f, 1.5f).forEach { x ->
                    val on = kotlin.math.abs(speed - x) < .001f
                    androidx.compose.material3.FilterChip(
                        on, { onSpeed(x) }, { Text(speedPitchLabel(x, 0) ?: "1×", Modifier.fillMaxWidth(), textAlign = androidx.compose.ui.text.style.TextAlign.Center) },
                        Modifier.weight(1f), shape = CircleShape,
                        colors = androidx.compose.material3.FilterChipDefaults.filterChipColors(selectedContainerColor = scheme.primary, selectedLabelColor = scheme.onPrimary),
                    )
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = 20.dp), Arrangement.SpaceBetween) {
                Text("Pitch", style = MaterialTheme.typography.bodyLarge)
                Text(speedPitchLabel(1f, pitch).orEmpty(), style = MaterialTheme.typography.titleMedium, color = scheme.primary)
            }
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                androidx.compose.material3.OutlinedIconButton({ onPitch(pitch - 1) }, enabled = pitch > -6, modifier = Modifier.size(48.dp)) { Text("−", style = MaterialTheme.typography.titleLarge) }
                Text(
                    when { pitch == 0 -> "Normal"; pitch > 0 -> "$pitch ${if (pitch == 1) "step" else "steps"} higher"; else -> "${-pitch} ${if (pitch == -1) "step" else "steps"} lower" },
                    Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.Center, style = MaterialTheme.typography.titleSmall,
                )
                androidx.compose.material3.OutlinedIconButton({ onPitch(pitch + 1) }, enabled = pitch < 6, modifier = Modifier.size(48.dp)) { Text("+", style = MaterialTheme.typography.titleLarge) }
            }
            androidx.compose.material3.OutlinedButton(
                { onSpeed(1f); onPitch(0); onStyle(SoundStyle.Normal) }, Modifier.fillMaxWidth().padding(top = 20.dp).height(48.dp),
                enabled = speed != 1f || pitch != 0 || style.active,
            ) { Text("Back to normal") }
        }
    }
}

/**
 * Trim: the whole song as one bar, the skipped parts striped. Handles for a rough spot, −1 s and +1 s to get it exact,
 * ▶ to check by ear. [trim] and [wholeMs] are in ms of the whole song, [now] too. Nothing changes until Save.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TrimSheet(
    song: Song, trim: Trim?, wholeMs: Long, now: () -> Long,
    onListen: (atMs: Long, forMs: Long?) -> Unit, onSave: (Trim?) -> Unit, onDismiss: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    // the length can be unknown for a song never loaded; enough room past the end then
    val length = wholeMs.takeIf { it > 0 } ?: ((trim?.endMs ?: trim?.startMs ?: 0) + 60_000)
    var t by remember { mutableStateOf(trim ?: Trim()) }
    val end = t.endMs ?: length
    ModalBottomSheet(onDismiss, containerColor = scheme.surface, shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)) {
        Column(Modifier.navigationBarsPadding().padding(bottom = 16.dp)) {
            Text("Trim", Modifier.padding(horizontal = 24.dp), style = MaterialTheme.typography.titleMedium)
            Text("${song.title} · ${song.artist}", Modifier.padding(horizontal = 24.dp), style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            TrimBar(t.startMs, end, length, now, { t = t.withStart(it, length) }, { t = t.withEnd(it, length) }, Modifier.padding(horizontal = 24.dp).padding(top = 18.dp))
            TrimEdge("Starts at", t.startMs, { t = t.withStart(t.startMs + it, length) }, "Listen from the start") { onListen(t.startMs, null) }
            TrimEdge("Ends at", end, { t = t.withEnd(end + it, length) }, "Listen to the last seconds") { onListen(end - 5_000, 5_000) }
            Text("Plays ${clipText(t.keptMs(length))} of ${clipText(length)}", Modifier.padding(horizontal = 24.dp).padding(top = 4.dp), style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant)
            Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 16.dp, top = 14.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                androidx.compose.material3.TextButton({ onSave(null); onDismiss() }, Modifier.height(48.dp)) { Text("Play the whole song") }
                androidx.compose.material3.Button({ onSave(t.takeUnless { it.isWhole }); onDismiss() }, Modifier.height(48.dp)) { Text("Save") }
            }
        }
    }
}

/** One end of the trim: its time, −1 s and +1 s, and ▶. */
@Composable
private fun TrimEdge(label: String, ms: Long, onNudge: (Long) -> Unit, listenLabel: String, onListen: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(clipText(ms), style = MaterialTheme.typography.headlineSmall.copy(fontFeatureSettings = "tnum"))
        }
        androidx.compose.material3.OutlinedButton({ onNudge(-1_000) }, Modifier.height(48.dp), contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 14.dp)) { Text("−1 s") }
        androidx.compose.material3.OutlinedButton({ onNudge(1_000) }, Modifier.height(48.dp), contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 14.dp)) { Text("+1 s") }
        androidx.compose.material3.FilledTonalIconButton(onListen, Modifier.size(48.dp)) { Icon(Icons.Play, listenLabel, Modifier.size(22.dp)) }
    }
}

/** The whole song: striped where it is skipped, the kept part in the accent, a thin line where the song is now. */
@Composable
private fun TrimBar(startMs: Long, endMs: Long, length: Long, now: () -> Long, onStart: (Long) -> Unit, onEnd: (Long) -> Unit, modifier: Modifier) {
    val scheme = MaterialTheme.colorScheme
    val high = scheme.surfaceContainerHighest
    val stripe = scheme.outline
    val keep = scheme.primary
    val ink = scheme.onSurface
    val pos by produceState(now()) { while (true) { value = now(); delay(500) } }
    androidx.compose.foundation.layout.BoxWithConstraints(modifier.fillMaxWidth()) {
        val widthPx = constraints.maxWidth.toFloat()
        val msPerPx = length / widthPx.coerceAtLeast(1f)
        androidx.compose.foundation.Canvas(Modifier.fillMaxWidth().height(40.dp)) {
            val y = size.height / 2
            val h = 8.dp.toPx()
            val x0 = size.width * startMs / length
            val x1 = size.width * endMs / length
            drawRoundRect(high, androidx.compose.ui.geometry.Offset(0f, y - h / 2), androidx.compose.ui.geometry.Size(size.width, h), androidx.compose.ui.geometry.CornerRadius(h / 2))
            clipRect(top = y - h / 2, bottom = y + h / 2) {
                var x = -h
                while (x < size.width) { drawLine(stripe, androidx.compose.ui.geometry.Offset(x, y + h / 2), androidx.compose.ui.geometry.Offset(x + h, y - h / 2), 1.5.dp.toPx()); x += 6.dp.toPx() }
            }
            drawRect(keep, androidx.compose.ui.geometry.Offset(x0, y - h / 2), androidx.compose.ui.geometry.Size(x1 - x0, h))
            val xn = size.width * pos.coerceIn(0, length) / length
            drawLine(ink, androidx.compose.ui.geometry.Offset(xn, y - 8.dp.toPx()), androidx.compose.ui.geometry.Offset(xn, y + 8.dp.toPx()), 2.dp.toPx())
        }
        TrimKnob(startMs, length, widthPx, "Start", keep) { onStart(startMs + (it * msPerPx).toLong()) }
        TrimKnob(endMs, length, widthPx, "End", keep) { onEnd(endMs + (it * msPerPx).toLong()) }
        Row(Modifier.fillMaxWidth().padding(top = 40.dp), Arrangement.SpaceBetween) {
            Text("0:00", style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
            Text("whole song ${clipText(length)}", style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
        }
    }
}

/** A handle on the bar, 48 dp wide for the thumb, centred on [ms]. */
@Composable
private fun TrimKnob(ms: Long, length: Long, widthPx: Float, label: String, color: Color, onDrag: (Float) -> Unit) {
    val density = androidx.compose.ui.platform.LocalDensity.current
    val half = with(density) { 24.dp.toPx() }
    val drag by androidx.compose.runtime.rememberUpdatedState(onDrag)
    Box(
        Modifier.offset { androidx.compose.ui.unit.IntOffset((widthPx * ms / length - half).roundToInt(), 0) }.size(48.dp, 40.dp)
            .draggable(androidx.compose.foundation.gestures.rememberDraggableState { drag(it) }, androidx.compose.foundation.gestures.Orientation.Horizontal)
            .semantics { contentDescription = "$label handle" },
        Alignment.Center,
    ) {
        Box(Modifier.size(14.dp, 32.dp).clip(RoundedCornerShape(7.dp)).background(color))
    }
}
