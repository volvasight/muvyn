package com.volvasight.muvyn.ios

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** The queue: the song playing is marked, a tap jumps to a song, a swipe to the left removes it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QueuePage(services: Services, onBack: () -> Unit, modifier: Modifier = Modifier) {
    val songs by services.queue.songs.collectAsState()
    val index by services.queue.index.collectAsState()
    Column(modifier.fillMaxSize().background(Palette.bg)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Tap(onBack) { GlyphIcon(Glyph.Back, 24.dp, Palette.ink2) }
            Text("Queue", fontSize = 24.sp, fontWeight = FontWeight.Bold, color = Palette.ink, modifier = Modifier.padding(start = 4.dp))
        }
        if (songs.isEmpty()) Text("The queue is empty", color = Palette.ink2, modifier = Modifier.padding(24.dp))
        LazyColumn(Modifier.fillMaxSize()) {
            itemsIndexed(songs, key = { i, s -> "$i-${s.id}" }) { i, s ->
                val now = i == index
                // the queue moves on while this row stays, so ask it which song plays at the moment of the swipe
                val box = rememberSwipeToDismissBoxState(confirmValueChange = {
                    if (it == SwipeToDismissBoxValue.EndToStart && i != services.queue.index.value) { services.queue.remove(i); true } else false
                })
                SwipeToDismissBox(box, backgroundContent = { Box(Modifier.fillMaxSize().background(Palette.danger)) }, enableDismissFromStartToEnd = false) {
                    Row(
                        Modifier.fillMaxWidth().background(Palette.bg).heightIn(min = 64.dp).clickable { services.player.jumpTo(i) }.padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Cover(s, 48.dp)
                        Column(Modifier.weight(1f)) {
                            Text(s.title, fontSize = 16.sp, color = if (now) Palette.accent else Palette.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(if (now) "Playing now · ${s.artist}" else s.artist, fontSize = 14.sp, color = Palette.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Text(mmss(s.durationSec * 1000), fontSize = 13.sp, color = Palette.ink2)
                    }
                }
            }
        }
    }
}
