package com.volvasight.muvyn.ui.components

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import com.volvasight.muvyn.data.DownloadState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.animation.core.animateFloat
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.volvasight.muvyn.data.source.Song
import com.volvasight.muvyn.data.source.isLocal
import com.volvasight.muvyn.ui.Icons
import com.volvasight.muvyn.ui.theme.savedMarkColor

/** The song playing now, for marking its row; a tap on that row opens Now playing instead of starting it over. */
class NowPlayingMark(val id: String?, val playing: Boolean, val open: () -> Unit)

/** Set around the app's pages only, so the queue and menus keep their own taps. */
val LocalNowPlaying = androidx.compose.runtime.compositionLocalOf<NowPlayingMark?> { null }

/** Ids of the songs in any playlist; empty inside a playlist, where every row would carry the mark. */
val LocalInPlaylist = androidx.compose.runtime.compositionLocalOf<Set<String>> { emptySet() }

/** One song: cover, title, artist (with the saved and in-a-playlist marks), and the three-dot menu. */
@Composable
fun SongRow(
    song: Song,
    saved: Boolean,
    onClick: () -> Unit,
    onMore: (() -> Unit)?,
    modifier: Modifier = Modifier,
    localCover: String? = null,
    subtitleExtra: String? = null,
    titleColor: androidx.compose.ui.graphics.Color = androidx.compose.ui.graphics.Color.Unspecified,
    /** Words being searched for: lightly marked in the name and artist. */
    highlight: String? = null,
    /** Shown in place of the cover: a track number, a wide video picture. */
    leading: (@Composable () -> Unit)? = null,
    /** Non-null = select mode: the three dots give way to a tick box, and a tap anywhere on the row calls [onClick] to toggle. */
    selected: Boolean? = null,
    /** Save progress: a ring and "Saving · 60%" (or "Waiting") where the saved mark goes. */
    saving: DownloadState? = null,
    /** Why a save failed: shown in red in place of the artist. */
    failure: String? = null,
    /** The Saving page's form: "60% · artist" or "Waiting · artist", so the artist stays in the line. */
    savingWithArtist: Boolean = false,
    /** Press and hold: starts select mode with this song ticked. */
    onLongClick: (() -> Unit)? = null,
) {
    val mark = MaterialTheme.colorScheme.primary.copy(alpha = .22f)
    val now = LocalNowPlaying.current
    val current = now != null && now.id == song.id
    val tap = if (current && selected == null) now!!.open else onClick
    @OptIn(ExperimentalFoundationApi::class)
    val press = if (onLongClick != null && selected == null) Modifier.combinedClickable(onLongClick = onLongClick, onClick = tap) else Modifier.clickable(onClick = tap)
    Column(modifier.fillMaxWidth().then(press)) {
        Row(
            Modifier.fillMaxWidth().defaultMinSize(minHeight = 70.dp).padding(vertical = 9.dp),
            Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
        ) {
            if (leading != null) leading() else Cover(song.id, song.thumbnailUrl, localCover ?: song.localThumbPath, 52.dp, radius = 10.dp)
            Column(Modifier.weight(1f)) {
                Text(marked(song.title, highlight, mark), color = if (current && titleColor == androidx.compose.ui.graphics.Color.Unspecified) MaterialTheme.colorScheme.primary else titleColor, style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    val busy = saving is DownloadState.Downloading || saving is DownloadState.Waiting
                    if (busy) SaveRing((saving as? DownloadState.Downloading)?.progress)
                    if (saved && !busy) Icon(Icons.Download, "Saved on this phone", Modifier.size(14.dp).testTag("saved_mark"), tint = savedMarkColor())
                    if (song.id in LocalInPlaylist.current) Icon(Icons.List, "In a playlist", Modifier.size(14.dp), tint = savedMarkColor())
                    if (song.isLocal) Icon(Icons.Phone, "File on this phone", Modifier.size(13.dp), tint = savedMarkColor())
                    // saved, it counts as one of yours
                    if (song.suggested && !saved) Icon(Icons.Sparkle, "Suggested for you", Modifier.size(13.dp), tint = savedMarkColor())
                    val progress = (saving as? DownloadState.Downloading)?.progress
                    if (busy && savingWithArtist) Text(
                        androidx.compose.ui.text.buildAnnotatedString {
                            if (progress != null) {
                                pushStyle(androidx.compose.ui.text.SpanStyle(color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Medium))
                                append("${(progress * 100).toInt()}%")
                                pop()
                            } else append("Waiting")
                            if (song.artist.isNotBlank()) append(" · ${song.artist}")
                        },
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    ) else if (busy) Text(
                        if (progress != null) "Saving · ${(progress * 100).toInt()}%" else "Waiting",
                        style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium), color = MaterialTheme.colorScheme.primary,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    ) else if (failure != null) {
                        Icon(Icons.Info, null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.error)
                        Text(failure, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    } else Text(
                        marked(listOfNotNull(song.artist.ifBlank { null }, subtitleExtra).joinToString(" · "), highlight, mark),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (current) PlayingBars(now!!.playing)
            if (selected != null) Box(
                Modifier.size(48.dp).toggleable(selected, role = Role.Checkbox, onValueChange = { onClick() })
                    .semantics { contentDescription = song.title },
                Alignment.Center,
            ) {
                Icon(if (selected) Icons.CheckBoxOn else Icons.CheckBox, null, tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
            } else if (onMore != null) IconButton(onMore, Modifier.size(48.dp)) { Icon(Icons.More, "More options") }
        }
    }
}

/** Save progress: a ring filling clockwise; an empty ring while the song waits (null). */
@Composable
internal fun SaveRing(progress: Float?, diameter: androidx.compose.ui.unit.Dp = 16.dp, width: androidx.compose.ui.unit.Dp = 2.4.dp) {
    val track = MaterialTheme.colorScheme.outlineVariant
    val color = MaterialTheme.colorScheme.primary
    androidx.compose.foundation.Canvas(Modifier.size(diameter)) {
        val stroke = androidx.compose.ui.graphics.drawscope.Stroke(width.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round)
        val inset = stroke.width / 2
        val arcSize = androidx.compose.ui.geometry.Size(size.width - stroke.width, size.height - stroke.width)
        val topLeft = androidx.compose.ui.geometry.Offset(inset, inset)
        drawArc(track, 0f, 360f, false, topLeft, arcSize, style = stroke)
        if (progress != null) drawArc(color, -90f, 360f * progress.coerceIn(0f, 1f), false, topLeft, arcSize, style = stroke)
    }
}

/** [text] with every word of [query] given a soft background, wherever it appears. */
internal fun marked(text: String, query: String?, color: androidx.compose.ui.graphics.Color): androidx.compose.ui.text.AnnotatedString =
    androidx.compose.ui.text.buildAnnotatedString {
        append(text)
        query?.split(Regex("\\s+"))?.filter { it.isNotEmpty() }?.forEach { word ->
            var i = text.indexOf(word, ignoreCase = true)
            while (i >= 0) {
                addStyle(androidx.compose.ui.text.SpanStyle(background = color), i, i + word.length)
                i = text.indexOf(word, i + word.length, ignoreCase = true)
            }
        }
    }

/** Three bars bouncing while the song plays. Paused, they stand still and no animation runs, so they cost no frames. */
@Composable
fun PlayingBars(playing: Boolean) {
    if (playing) {
        // redrawn about 30 times a second: three small bars gain nothing from a phone's full 120, and each redraw costs battery
        val phase by androidx.compose.runtime.produceState(0f) {
            if ((coroutineContext[androidx.compose.ui.MotionDurationScale]?.scaleFactor ?: 1f) == 0f) return@produceState
            var start = -1L
            var drawn = 0L
            while (true) androidx.compose.animation.core.withInfiniteAnimationFrameNanos { t ->
                if (start < 0) start = t
                if (t - drawn >= BARS_FRAME_NS) { drawn = t; value = (t - start) / BARS_CYCLE_NS * (2 * Math.PI).toFloat() }
            }
        }
        Bars("Playing now") { i -> .35f + .65f * ((kotlin.math.sin(phase + i * 2.1f) + 1) / 2) }
    } else Bars("Paused") { .35f }
}

@Composable
private fun Bars(description: String, level: (Int) -> Float) {
    val color = MaterialTheme.colorScheme.primary
    androidx.compose.foundation.Canvas(Modifier.size(18.dp).semantics { contentDescription = description }) {
        val w = size.width / 5
        repeat(3) { i ->
            val h = size.height * level(i)
            drawRoundRect(color, androidx.compose.ui.geometry.Offset(i * 2 * w, size.height - h), androidx.compose.ui.geometry.Size(w, h), androidx.compose.ui.geometry.CornerRadius(w / 2))
        }
    }
}

private const val BARS_FRAME_NS = 33_000_000L
private const val BARS_CYCLE_NS = 900_000_000f
