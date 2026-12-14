package com.volvasight.muvyn.desktop

import sh.calvin.reorderable.ReorderableItem
import androidx.compose.animation.core.animateFloat
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.volvasight.muvyn.data.db.SongEntity
import com.volvasight.muvyn.data.source.Song
import com.volvasight.muvyn.player.PlayerUiState

/** The queue opened from the bottom bar, in place of the side panel: what plays now, what comes next, and what was played. */
@Composable
fun QueuePanel(services: Services, state: PlayerUiState, width: Dp, onClose: () -> Unit, modifier: Modifier = Modifier) {
    var tab by remember { mutableStateOf(0) }
    Column(modifier.width(width).fillMaxHeight().padding(top = 14.dp, start = 24.dp, end = 12.dp)) {
        Row(Modifier.fillMaxWidth().height(40.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            listOf("Queue", "Recently played").forEachIndexed { i, label ->
                HoverTab(label, tab == i, 14.sp, 0.sp) { tab = i }
            }
            Spacer(Modifier.weight(1f))
            Tip("Close") { Box(Modifier.size(34.dp).clip(CircleShape).press(shape = CircleShape, onClick = onClose), contentAlignment = Alignment.Center) { Text("×", fontSize = 22.sp, color = Palette.ink2) } }
        }
        if (tab == 0) QueueTab(services, state) else RecentTab(services)
    }
}

@Composable
private fun QueueTab(services: Services, state: PlayerUiState) {
    val cur = state.current
    val upcoming = state.upNextIndices().filter { it != state.currentIndex }
    // a drag moves the rows here; letting go tells the player, which counts places after the playing song (1 = next)
    var list by remember(upcoming) { mutableStateOf(upcoming) }
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    fun key(i: Int) = "$i-${state.queue.getOrNull(i)?.id}"
    val reorder = sh.calvin.reorderable.rememberReorderableLazyListState(listState) { from, to ->
        val a = list.indexOfFirst { key(it) == from.key }; val b = list.indexOfFirst { key(it) == to.key }
        if (a >= 0 && b >= 0) list = list.toMutableList().apply { add(b, removeAt(a)) }
    }
    LazyColumn(Modifier.fillMaxSize().padding(end = 12.dp), listState, contentPadding = PaddingValues(bottom = 130.dp)) {
        if (cur != null) {
            item { Heading("Now playing") }
            // the song playing on a card of its own, with a little beat beside it
            item {
                Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Palette.ink.copy(alpha = 0.07f)).border(1.dp, Palette.ink.copy(alpha = 0.1f), RoundedCornerShape(12.dp)).padding(vertical = 4.dp, horizontal = 4.dp)) {
                    SongRow(cur, onClick = {}, playing = state.wantsPlay)
                }
            }
        }
        item { Heading(if (state.from != null) "Next from: ${state.from}" else "Next") }
        if (upcoming.isEmpty()) item { Text(nothingNextNote(state), color = Palette.ink2, fontSize = 14.sp) }
        itemsIndexed(list, key = { _, i -> key(i) }) { _, i ->
            val s = state.queue.getOrNull(i) ?: return@itemsIndexed
            ReorderableItem(reorder, key = key(i)) { dragging ->
                Row(Modifier.clip(RoundedCornerShape(8.dp)).background(if (dragging) Palette.surface else Color.Transparent), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.DragHandle, "Drag to move ${s.title}", Modifier.size(26.dp).draggableHandle(onDragStopped = {
                        val a = upcoming.indexOf(i) + 1; val b = list.indexOf(i) + 1
                        if (a != b) services.player.move(a, b)
                    }).padding(4.dp), tint = Palette.ink2)
                    Box(Modifier.weight(1f)) { SongRow(s, onClick = { services.player.skipTo(i) }, onRemove = { services.player.remove(i, s.id) }, services = services.takeIf { s.suggested }) }
                }
            }
        }
    }
}

@Composable
private fun RecentTab(services: Services) {
    val recent by services.library.db.history().observeRecent().collectAsState(emptyList())
    val songs = recent.map(SongEntity::toSong)
    LazyColumn(Modifier.fillMaxSize().padding(end = 12.dp), contentPadding = PaddingValues(bottom = 130.dp)) {
        item { Heading("Recently played") }
        if (songs.isEmpty()) item { Text("Nothing played yet.", color = Palette.ink2, fontSize = 14.sp) }
        itemsIndexed(songs, key = { _, s -> s.id }) { i, s -> SongRow(s, onClick = { services.player.playList(songs, i, "Recently played") }) }
    }
}

@Composable
private fun Heading(text: String) = Text(text, fontFamily = Heading, fontSize = 20.sp, color = Palette.ink, modifier = Modifier.padding(top = 22.dp, bottom = 8.dp))

@Composable
private fun SongRow(s: Song, accent: Boolean = false, onClick: () -> Unit, onRemove: (() -> Unit)? = null, services: Services? = null, playing: Boolean? = null) {
    Row(
        Modifier.fillMaxWidth().height(58.dp).clip(RoundedCornerShape(8.dp)).press(shape = RoundedCornerShape(8.dp), onClick = onClick).padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Cover(s.thumbnailUrl ?: s.localThumbPath, 42.dp, RoundedCornerShape(6.dp))
        Column(Modifier.weight(1f)) {
            Text(s.title, fontFamily = Display, fontSize = 16.sp, maxLines = 1, color = if (accent) Palette.accent else Palette.ink)
            Artist(s, 12.5.sp)
        }
        if (playing != null) Bars(playing)
        // a suggestion's menu has "Not this song"
        if (services != null) Box {
            var menu by remember { mutableStateOf(false) }
            Box(Modifier.size(32.dp).clip(CircleShape).press(shape = CircleShape) { menu = true }, contentAlignment = Alignment.Center) { Icon(Icons.More, "More", Modifier.size(18.dp), tint = Palette.ink2) }
            if (menu) SongMenu(services, s, { menu = false }) {}
        }
        if (onRemove != null) Box(Modifier.size(32.dp).clip(CircleShape).press(shape = CircleShape, onClick = onRemove), contentAlignment = Alignment.Center) { Text("×", color = Palette.ink2, fontSize = 18.sp) }
    }
}

/** Says what the player will really do once this song ends; the same rules as its similar songs. */
fun nothingNextNote(state: PlayerUiState): String = when {
    state.repeatMode == com.volvasight.muvyn.player.RepeatMode.ONE -> "This song plays again when it ends."
    state.repeatMode == com.volvasight.muvyn.player.RepeatMode.ALL && state.queue.size > 1 -> "The list starts again when this one ends."
    else -> "Similar songs are added as this one plays."
}

/** Three accent bars that bounce while the song plays and rest when it is paused. */
@Composable
internal fun Bars(moving: Boolean) {
    val playing = moving && !LocalReduceMotion.current
    // the clock runs only while they bounce: still bars ask for no frames
    val phase = if (playing) androidx.compose.animation.core.rememberInfiniteTransition()
        .animateFloat(0f, (2 * Math.PI).toFloat(), androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(900, easing = androidx.compose.animation.core.LinearEasing))).value else 0f
    Row(Modifier.padding(end = 8.dp).height(18.dp), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        listOf(0f, 2.1f, 4.2f).forEach { o ->
            val h = if (playing) 0.35f + 0.65f * ((kotlin.math.sin(phase + o) + 1f) / 2f) else 0.35f
            Box(Modifier.width(3.dp).fillMaxHeight(h).clip(RoundedCornerShape(1.5.dp)).background(Palette.accent))
        }
    }
}
