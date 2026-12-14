package com.volvasight.muvyn.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.isSpecified
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.volvasight.muvyn.data.source.isRadio
import com.volvasight.muvyn.player.PlayerUiState
import com.volvasight.muvyn.ui.Icons
import com.volvasight.muvyn.ui.theme.glass
import dev.chrisbanes.haze.HazeState

/**
 * Glass element 1 of 2. Sits above the bottom bar on every tab. [fold] (0 to 1) is how far it has folded into the round cover
 * at the end of the tab row while a list scrolls down: the words and buttons fade, the line under it gives way to a progress
 * ring round the cover, and a tap anywhere still opens the player.
 */
@Composable
fun MiniPlayer(state: PlayerUiState, position: () -> Long, haze: HazeState, onToggle: () -> Unit, onNext: () -> Unit, onOpen: () -> Unit, modifier: Modifier = Modifier, fold: Float = 0f, width: Dp = Dp.Unspecified) {
    val song = state.current ?: return
    val shape = RoundedCornerShape(28.dp)
    val still = rememberStill()
    // paused, the cover goes grey and the ring stops with the song
    val grey by animateFloatAsState(if (state.isPlaying) 0f else 1f, if (still) snap() else tween(400), label = "grey")
    // a new song's cover drops in from above
    val drop = remember { Animatable(0f) }
    var shownId by remember { mutableStateOf(song.id) }
    LaunchedEffect(song.id) {
        if (song.id != shownId && !still) { drop.snapTo(-1.1f); drop.animateTo(0f, tween(380, easing = CubicBezierEasing(.3f, 1.4f, .5f, 1f))) }
        shownId = song.id
    }
    val folded = fold >= .5f
    Box(
        modifier.fillMaxWidth().height(com.volvasight.muvyn.ui.FadeBarSpec.MINI).glass(haze, shape)
            .clickable(onClickLabel = "Open player", onClick = onOpen)
            .then(if (folded) Modifier.semantics { contentDescription = "${song.title}, open player" } else Modifier),
    ) {
        Row(
            Modifier.then(if (width.isSpecified) Modifier.wrapContentWidth(Alignment.Start, unbounded = true).width(width) else Modifier)
                .padding(start = 7.dp, end = 4.dp).height(com.volvasight.muvyn.ui.FadeBarSpec.MINI),
            Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
        ) {
            Box(Modifier.size(42.dp).clip(RoundedCornerShape(21.dp))) {
                Cover(
                    song.id, song.thumbnailUrl, song.localThumbPath, 42.dp,
                    Modifier.graphicsLayer { translationY = drop.value * size.height }.drawWithContent {
                        drawContext.canvas.saveLayer(Rect(Offset.Zero, size), Paint().apply { colorFilter = ColorFilter.colorMatrix(dimmed(grey)) })
                        drawContent()
                        drawContext.canvas.restore()
                    },
                    radius = 21.dp, label = song.title,
                )
            }
            // the words and buttons are gone before the capsule is half folded, so nothing is squeezed
            val rest = (1f - fold * 2.5f).coerceIn(0f, 1f)
            Column(Modifier.weight(1f).alpha(rest)) {
                Text(song.title, style = MaterialTheme.typography.titleMedium.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(if (rememberSlow(state.loading)) SLOW_TEXT else song.artist, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (!folded) {
                IconButton(onToggle, Modifier.size(48.dp).alpha(rest)) { PlayGlyph(state, 24.dp, MaterialTheme.colorScheme.onSurface) }
                // a live station has nothing to skip to
                if (!song.isRadio) IconButton(onNext, Modifier.size(48.dp).alpha(rest)) { Icon(Icons.Next, "Next song") }
            }
        }
        val color = MaterialTheme.colorScheme.primary
        val idle = MaterialTheme.colorScheme.onSurfaceVariant
        val track = MaterialTheme.colorScheme.onSurface.copy(alpha = .12f)
        // position is read while drawing, so each tick only repaints this line, or the ring
        Box(Modifier.align(Alignment.BottomStart).padding(horizontal = 26.dp).fillMaxWidth().height(2.dp).alpha(1f - fold).drawBehind {
            drawRect(color, size = size.copy(width = size.width * played(position(), state.durationMs)))
        })
        if (fold > 0f) Box(Modifier.size(com.volvasight.muvyn.ui.FadeBarSpec.MINI).alpha(fold).drawBehind {
            val stroke = 3.dp.toPx()
            val r = size.minDimension / 2 - stroke / 2 - 1.dp.toPx()
            val tl = center - Offset(r, r)
            drawCircle(track, r, style = Stroke(stroke))
            drawArc(lerp(color, idle, grey), -90f, 360f * played(position(), state.durationMs), false, tl, Size(r * 2, r * 2), style = Stroke(stroke, cap = StrokeCap.Round))
        })
    }
}

private fun played(at: Long, duration: Long) = if (duration > 0) (at.toFloat() / duration).coerceIn(0f, 1f) else 0f

/** Colour as it is at [k] 0, at 1 a third as saturated and a fifth darker: the paused cover. */
private fun dimmed(k: Float): ColorMatrix {
    val m = ColorMatrix().apply { setToSaturation(1f - .65f * k) }
    val b = 1f - .2f * k
    return m.apply { timesAssign(ColorMatrix(floatArrayOf(b, 0f, 0f, 0f, 0f, 0f, b, 0f, 0f, 0f, 0f, 0f, b, 0f, 0f, 0f, 0f, 0f, 1f, 0f))) }
}
