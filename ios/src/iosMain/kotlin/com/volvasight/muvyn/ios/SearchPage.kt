package com.volvasight.muvyn.ios

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.volvasight.muvyn.data.source.Song

private sealed interface Found {
    data object Loading : Found
    data object Failed : Found
    data class Done(val songs: List<Song>) : Found
}

/** Search: a field on top, then the songs. [submitted] and [run] come from App so the test link can fill them. */
@Composable
fun SearchPage(
    services: Services, state: PlayState, submitted: String, run: Int, onSearch: (String) -> Unit, modifier: Modifier = Modifier,
) {
    var text by remember(submitted) { mutableStateOf(submitted) }
    var retry by remember { mutableStateOf(0) }
    var found by remember { mutableStateOf<Found?>(null) }
    LaunchedEffect(submitted, run, retry) {
        if (submitted.isBlank()) { found = null; return@LaunchedEffect }
        found = Found.Loading
        found = try { Found.Done(services.source.search(submitted)) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { Found.Failed }
    }
    Column(modifier.fillMaxSize()) {
        Text("Search", fontSize = 34.sp, fontWeight = FontWeight.Bold, color = Palette.ink, modifier = Modifier.padding(start = 20.dp, top = 12.dp, bottom = 12.dp))
        BasicTextField(
            text, { text = it }, singleLine = true, textStyle = TextStyle(color = Palette.ink, fontSize = 17.sp),
            cursorBrush = SolidColor(Palette.accent),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { onSearch(text.trim()) }),
            modifier = Modifier.padding(horizontal = 16.dp).fillMaxWidth(),
            decorationBox = { inner ->
                Box(Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(14.dp)).background(Palette.high).padding(horizontal = 16.dp), contentAlignment = Alignment.CenterStart) {
                    if (text.isEmpty()) Text("Songs, artists", color = Palette.ink2, fontSize = 17.sp)
                    inner()
                }
            },
        )
        when (val f = found) {
            null -> Message("Search for a song")
            Found.Loading -> Message("Searching…")
            Found.Failed -> Message("No connection. Check your internet and try again.", "Try again") { retry++ }
            is Found.Done -> if (f.songs.isEmpty()) Message("No songs found for “$submitted”") else LazyColumn(Modifier.fillMaxSize().padding(top = 8.dp)) {
                itemsIndexed(f.songs, key = { i, s -> "$i-${s.id}" }) { _, s -> SongRow(services, state, s, f.songs) }
            }
        }
    }
}

@Composable
private fun Message(text: String, action: String? = null, onAction: () -> Unit = {}) = Column(
    Modifier.fillMaxWidth().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp),
) {
    Text(text, color = Palette.ink2, fontSize = 16.sp)
    if (action != null) Box(
        Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(24.dp)).background(Palette.accent).combinedClickable(onClick = onAction).padding(horizontal = 24.dp),
        contentAlignment = Alignment.Center,
    ) { Text(action, color = Palette.onAccent, fontWeight = FontWeight.SemiBold) }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SongRow(services: Services, state: PlayState, song: Song, list: List<Song>) {
    var menu by remember { mutableStateOf(false) }
    Box {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 64.dp).combinedClickable(onClick = { services.player.play(song, list) }, onLongClick = { menu = true })
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Cover(song, 52.dp)
            Column(Modifier.weight(1f)) {
                Text(song.title, fontSize = 16.sp, color = if (state.song?.id == song.id) Palette.accent else Palette.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(song.artist, fontSize = 14.sp, color = Palette.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text(mmss(song.durationSec * 1000), fontSize = 13.sp, color = Palette.ink2)
        }
        DropdownMenu(menu, { menu = false }) {
            DropdownMenuItem({ Text("Play next") }, { menu = false; services.addToQueue(song, next = true) })
            DropdownMenuItem({ Text("Add to queue") }, { menu = false; services.addToQueue(song, next = false) })
        }
    }
}
