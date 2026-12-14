package com.volvasight.muvyn.ios

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** The big view of the song playing: cover, name, seek bar with times, previous / play / next, and the queue button. */
@Composable
fun NowPlayingPage(player: Player, state: PlayState, onBack: () -> Unit, onQueue: () -> Unit, modifier: Modifier = Modifier) {
    val song = state.song
    Column(modifier.fillMaxSize().background(Palette.bg).padding(horizontal = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Tap(onBack) { GlyphIcon(Glyph.Back, 24.dp, Palette.ink2) }
            Tap(onQueue) { GlyphIcon(Glyph.Queue, 24.dp) }
        }
        if (song == null) { Text("Nothing playing", color = Palette.ink2, modifier = Modifier.padding(top = 48.dp)); return@Column }
        Cover(song, 320.dp, large = true, modifier = Modifier.padding(top = 16.dp).fillMaxWidth().aspectRatio(1f))
        Text(song.title, fontSize = 26.sp, fontWeight = FontWeight.Bold, color = Palette.ink, maxLines = 2, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 24.dp))
        Text(song.artist, fontSize = 17.sp, color = Palette.ink2, maxLines = 1, modifier = Modifier.padding(top = 4.dp))
        state.error?.let { Text(it, fontSize = 14.sp, color = Palette.danger, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 8.dp)) }
        var drag by remember { mutableStateOf<Float?>(null) }
        val max = state.durationMs.coerceAtLeast(1).toFloat()
        Slider(
            (drag ?: state.positionMs.toFloat()).coerceIn(0f, max), { drag = it },
            Modifier.padding(top = 16.dp), valueRange = 0f..max,
            onValueChangeFinished = { drag?.let { player.seekTo(it.toLong()) }; drag = null },
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(mmss((drag ?: state.positionMs.toFloat()).toLong()), fontSize = 13.sp, color = Palette.ink2)
            Text(mmss(state.durationMs), fontSize = 13.sp, color = Palette.ink2)
        }
        Row(Modifier.padding(top = 16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(28.dp)) {
            Tap(player::previous, 56.dp) { GlyphIcon(Glyph.Prev, 28.dp) }
            Box(Modifier.size(72.dp).clip(CircleShape).background(Palette.accent).clickable(onClick = player::toggle), contentAlignment = Alignment.Center) {
                GlyphIcon(if (state.playing) Glyph.Pause else Glyph.Play, 30.dp, Palette.onAccent)
            }
            Tap(player::next, 56.dp) { GlyphIcon(Glyph.Next, 28.dp) }
        }
    }
}

/** A tap target of at least 44 pt. */
@Composable
fun Tap(onClick: () -> Unit, size: androidx.compose.ui.unit.Dp = 48.dp, content: @Composable () -> Unit) =
    Box(Modifier.size(size).clip(CircleShape).clickable(onClick = onClick), contentAlignment = Alignment.Center) { content() }
