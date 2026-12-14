package com.volvasight.muvyn.ios

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** The bar above the bottom edge while a song is loaded: cover, name, play/pause; a tap opens Now playing. */
@Composable
fun MiniPlayer(state: PlayState, onToggle: () -> Unit, onOpen: () -> Unit, modifier: Modifier = Modifier) {
    val song = state.song ?: return
    Row(
        modifier.fillMaxWidth().padding(8.dp).clip(RoundedCornerShape(14.dp)).background(Palette.high).clickable(onClick = onOpen).padding(8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Cover(song, 48.dp)
        Column(Modifier.weight(1f)) {
            Text(song.title, fontSize = 15.sp, color = Palette.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(if (state.loading) "Loading…" else song.artist, fontSize = 13.sp, color = Palette.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Box(Modifier.size(48.dp).clickable(onClick = onToggle), contentAlignment = Alignment.Center) {
            GlyphIcon(if (state.playing) Glyph.Pause else Glyph.Play, 24.dp)
        }
    }
}
