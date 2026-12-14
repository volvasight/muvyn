package com.volvasight.muvyn.desktop

import com.volvasight.muvyn.data.source.isLocal
import com.volvasight.muvyn.data.source.isRadio
import com.volvasight.muvyn.data.source.toStation
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.ui.draw.drawBehind
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.volvasight.muvyn.data.Lyrics
import kotlinx.coroutines.launch
import com.volvasight.muvyn.data.indexAt
import com.volvasight.muvyn.player.MusicPlayer
import com.volvasight.muvyn.player.PlayerUiState
import com.volvasight.muvyn.player.RepeatMode

/** Where the choice to show or hide the side panel is kept. */
const val SIDE_PANEL_KEY = "desktop_side_panel"

/**
 * The ground under the right column, from the window's top edge to its bottom: a shade darker than the window, lit from
 * the top in the playing cover's colour. The top bar's controls sit on it.
 */
@Composable
fun PanelSurface(base: Color, glow: Color, width: Dp, modifier: Modifier = Modifier, content: @Composable () -> Unit) = Box(
    modifier.width(width).fillMaxHeight().edgeLine()
        .background(if (Palette.dark) androidx.compose.ui.graphics.lerp(base, Color.Black, .22f) else androidx.compose.ui.graphics.lerp(base, Color.White, .45f))
        .drawBehind {
            val h = 460.dp.toPx()
            drawRect(
                androidx.compose.ui.graphics.Brush.radialGradient(
                    0f to glow.copy(alpha = if (Palette.dark) .55f else .38f), .45f to glow.copy(alpha = if (Palette.dark) .18f else .12f), .75f to Color.Transparent,
                    center = androidx.compose.ui.geometry.Offset(size.width * .7f, -h * .1f), radius = size.width * 1.2f,
                ),
                size = androidx.compose.ui.geometry.Size(size.width, h),
            )
        },
) { content() }

/**
 * What plays, on the right, top down: the cover and name, then the lyrics and what comes next, each under a quiet
 * heading. The controls are in the bar below and in the top bar's set above.
 */
@Composable
fun SidePanel(services: Services, state: PlayerUiState, width: Dp, height: Dp, onFullLyrics: () -> Unit, onQueue: () -> Unit, modifier: Modifier = Modifier) {
    val song = state.current
    // nothing scrolls here: Up next takes the height that is left above the player bar
    Column(modifier.testTag("side-panel").width(width).fillMaxHeight().padding(top = TOP_BAR + 16.dp, bottom = BAR_ROOM, start = 24.dp, end = 24.dp)) {
        if (song == null) {
            Box(Modifier.size(112.dp).clip(RoundedCornerShape(10.dp)).background(Palette.ink.copy(alpha = 0.07f)).border(1.dp, Palette.ink.copy(alpha = 0.14f), RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) {
                Icon(Icons.Note, null, Modifier.size(34.dp), tint = Palette.ink.copy(alpha = 0.34f))
            }
            Text("Nothing playing", fontFamily = Heading, fontSize = 22.sp, color = Palette.ink, modifier = Modifier.padding(top = 18.dp))
            Text("Pick a song and it shows up here.", color = Palette.ink2, fontSize = 14.sp, lineHeight = 20.sp, modifier = Modifier.padding(top = 6.dp))
            return@Column
        }
        val lyrics = if (song.isRadio) null else lyricsFor(services, song)
        val found = (lyrics as? LyricsState.Found)?.lyrics
        val name: @Composable (androidx.compose.ui.unit.TextUnit) -> Unit = { size ->
            Column {
                Text(song.title, fontFamily = Heading, fontSize = size, lineHeight = size * 1.15f, maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, color = Palette.ink)
                Text(song.artist, color = Palette.ink2, fontSize = 15.sp, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
                // no lyrics is one quiet line, not a section of its own
                if (lyrics == LyricsState.None || lyrics == LyricsState.Failed) Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Lyrics, null, Modifier.size(15.dp), tint = Palette.ink.copy(alpha = 0.5f))
                    Text("No lyrics for this song", fontSize = 13.sp, color = Palette.ink.copy(alpha = 0.5f), maxLines = 1)
                }
                state.quality?.let { QualityPill(it, song.id, Modifier.padding(top = 10.dp)) }
            }
        }
        // a short window puts a small cover beside the name, so the lyrics and what is next stay in view
        if (height < 960.dp) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            SongCover(song, 112.dp, RoundedCornerShape(10.dp), large = true)
            Box(Modifier.weight(1f)) { name(21.sp) }
        } else Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
            SongCover(song, width - 48.dp, RoundedCornerShape(12.dp), large = true)
            name(24.sp)
        }
        if (song.isRadio) PanelSection("On air", { Text("LIVE", color = Palette.accent, fontSize = 11.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = .8.sp,
            modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(Palette.accent.copy(alpha = 0.16f)).padding(horizontal = 8.dp, vertical = 4.dp)) }) {
            Text(state.onAir ?: "Live radio", fontWeight = FontWeight.Bold, fontSize = 18.sp, lineHeight = 24.sp, color = Palette.ink, maxLines = 2)
            Text(song.title, fontSize = 14.sp, color = Palette.ink2, maxLines = 1, modifier = Modifier.padding(top = 4.dp))
        } else {
            if (found != null) MiniLyrics(services, song, found, onFullLyrics)
            UpNext(services, state, onQueue)
        }
    }
}

/** What the side panel keeps free above the window's bottom edge for the player bar: the bar 84, its gap 20, and 24 of air. */
val BAR_ROOM = 128.dp

/** A part of the panel: a hairline above, an uppercase kicker with its one action on the right, then what it holds. */
@Composable
private fun PanelSection(title: String, action: (@Composable () -> Unit)? = null, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val hair = Palette.ink.copy(alpha = 0.08f)
    Column(modifier.padding(top = 24.dp).fillMaxWidth().drawBehind { drawLine(hair, androidx.compose.ui.geometry.Offset(0f, 0f), androidx.compose.ui.geometry.Offset(size.width, 0f), 1.dp.toPx()) }.padding(top = 18.dp)) {
        Row(Modifier.fillMaxWidth().height(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Kicker(title, Modifier.weight(1f))
            action?.invoke()
        }
        Spacer(Modifier.height(12.dp))
        content()
    }
}

/** "View full lyrics ›", "Open queue ›": a section's way further, in the accent colour. */
@Composable
private fun PanelLink(text: String, onClick: () -> Unit) = Text("$text ›", color = Palette.accent, fontWeight = FontWeight.Bold, fontSize = 13.5.sp, maxLines = 1,
    modifier = Modifier.padding(top = 8.dp).offset(x = (-8).dp).height(32.dp).clip(RoundedCornerShape(8.dp)).press(shape = RoundedCornerShape(8.dp), onClick = onClick).padding(horizontal = 8.dp).wrapContentHeight(Alignment.CenterVertically))

/** The line before, the line being sung and the line after, under "Lyrics", then the way to the full lyrics. */
@Composable
private fun MiniLyrics(services: Services, song: com.volvasight.muvyn.data.source.Song, found: Lyrics, onFullLyrics: () -> Unit) {
    val position by services.player.position.collectAsState()
    val shift by services.library.settings.lyricsShift.collectAsState()
    val lines: List<Pair<String, Boolean>> = when (found) {
        is Lyrics.Timed -> found.lines.indexAt(position + (shift[song.id] ?: 0)).let { i ->
            (i - 1..i + 1).map { k -> (found.lines.getOrNull(k)?.text?.ifBlank { "♪" } ?: "") to (k == i) }
        }
        is Lyrics.Plain -> found.lines.filter { it.isNotBlank() }.take(3).map { it to false }
    }
    PanelSection("Lyrics") {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            lines.forEach { (text, now) -> Text(text, fontWeight = FontWeight.Bold, fontSize = 17.sp, lineHeight = 22.sp, color = if (now) Palette.ink else Palette.ink.copy(alpha = 0.34f), maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis) }
        }
        PanelLink("View full lyrics", onFullLyrics)
    }
}

/** One row of Up next: the cover, 44 dp, with 6 dp above and below. */
private val NEXT_ROW = 56.dp
/** "Open queue ›" under the rows, with its gap. */
private val NEXT_LINK = 38.dp

/** What comes next, as many whole rows as the panel has room for, then the way to the whole queue. */
@Composable
private fun ColumnScope.UpNext(services: Services, state: PlayerUiState, onQueue: () -> Unit) {
    val upcoming = state.upNextIndices().filter { it != state.currentIndex }
    PanelSection("Up next", modifier = Modifier.weight(1f)) {
        BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
            val fit = ((maxHeight - NEXT_LINK) / NEXT_ROW).toInt().coerceAtLeast(0)
            Column {
                if (upcoming.isEmpty()) Text("Nothing after this song.", color = Palette.ink2, fontSize = 13.sp)
                upcoming.take(fit).forEach { i ->
                    val s = state.queue.getOrNull(i) ?: return@forEach
                    val src = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
                    val hot by src.collectIsHoveredAsState()
                    Row(
                        Modifier.fillMaxWidth().height(NEXT_ROW).clip(RoundedCornerShape(10.dp)).press(src, shape = RoundedCornerShape(10.dp)) { services.player.skipTo(i) },
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Cover(s.thumbnailUrl ?: s.localThumbPath, 44.dp, RoundedCornerShape(7.dp))
                            // hovered: a play mark over the cover
                            if (hot) Icon(Icons.Play, "Play ${s.title}", Modifier.size(18.dp), tint = Color.White)
                        }
                        Column(Modifier.weight(1f)) {
                            Text(s.title, fontWeight = FontWeight.Bold, fontSize = 14.5.sp, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, color = Palette.ink)
                            Artist(s, 12.5.sp)
                        }
                        Text(clock(s.durationSec * 1000L), fontSize = 12.5.sp, color = Palette.ink2)
                    }
                }
                PanelLink("Open queue", onQueue)
            }
        }
    }
}

/** One round icon button in the bar, with its name shown on hover. */
@Composable
private fun BarIcon(icon: ImageVector, name: String, tint: Color, pad: Dp = 6.dp, keys: String? = null, onClick: () -> Unit) =
    Tip(name, keys) { Icon(icon, name, Modifier.size(34.dp).focusRing(CircleShape).clip(CircleShape).press(ring = false, onClick = onClick).padding(pad), tint = tint) }

/** The player along the bottom: song on the left, controls and seek in the middle, save, more, queue and volume on the right. */
@Composable
fun PlayerBar(
    services: Services, state: PlayerUiState, haze: dev.chrisbanes.haze.HazeState, queueOpen: Boolean, onQueue: () -> Unit, onToggle: () -> Unit,
    onEqualizer: () -> Unit, volume: Volume,
    /** A click on the bar away from its buttons: Now playing. */
    onOpen: () -> Unit, modifier: Modifier = Modifier,
) {
    val player = services.player
    val song = state.current ?: return
    Row(
        // the bar takes every click on it, so none falls through to the page behind
        modifier.testTag("player-bar").fillMaxWidth().height(84.dp).clip(RoundedCornerShape(18.dp)).press(shape = RoundedCornerShape(18.dp), tint = false, onClick = onOpen)
            // real glass: what scrolls behind the bar is blurred, then tinted
            .hazeEffect(haze) {
                style = HazeStyle(backgroundColor = Palette.bg, tint = HazeTint((if (Palette.dark) Color.Black else Color.White).copy(alpha = if (Palette.dark) 0.4f else 0.5f)), blurRadius = 28.dp)
            }
            .border(1.dp, Palette.ink.copy(alpha = 0.1f), RoundedCornerShape(18.dp)).padding(horizontal = 18.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            SongCover(song, 56.dp, RoundedCornerShape(8.dp))
            Column {
                Text(song.title, fontFamily = Display, fontSize = 17.sp, maxLines = 1, color = Palette.ink)
                Text(if (rememberSlow(state.loading)) SLOW_TEXT else if (song.isRadio) state.onAir ?: song.artist else song.artist, fontSize = 13.sp, maxLines = 1, color = Palette.ink2)
            }
        }
        Column(Modifier.weight(1.6f), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                // steps through off, Shuffle, Smart shuffle, as on the phone
                if (!song.isRadio) BarIcon(if (state.smart) Icons.SmartShuffle else Icons.Shuffle, when { state.smart -> "Smart shuffle on"; state.shuffle -> "Shuffle on"; else -> "Shuffle off" }, if (state.shuffle) Palette.accent else Palette.ink2, keys = "S") { player.cycleShuffle() }
                if (!song.isRadio) BarIcon(Icons.Prev, "Previous song", Palette.ink, 4.dp, "C ←") { player.previous() }
                Tip(if (state.wantsPlay) "Pause" else "Play", "Space") {
                    Box(Modifier.size(42.dp).focusRing(CircleShape).clip(CircleShape).background(Palette.ink).press(ring = false, onClick = onToggle), contentAlignment = Alignment.Center) {
                        PlayGlyph(state, 26.dp, Palette.bg)
                    }
                }
                if (!song.isRadio) BarIcon(Icons.Next, "Next song", Palette.ink, 4.dp, "C →") { player.next() }
                if (!song.isRadio) BarIcon(if (state.repeatMode == RepeatMode.ONE) Icons.RepeatOne else Icons.Repeat, when (state.repeatMode) { RepeatMode.ALL -> "Repeat all"; RepeatMode.ONE -> "Repeat this song"; else -> "Repeat off" }, if (state.repeatMode != RepeatMode.OFF) Palette.accent else Palette.ink2, keys = "R") { player.cycleRepeat() }
            }
            if (song.isRadio) Box(Modifier.fillMaxWidth().height(20.dp), Alignment.Center) { Text("LIVE", color = Palette.accent, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp) } else BarSeek(player, state)
        }
        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
            val lib = services.library
            val scope = rememberCoroutineScope()
            val savedSongs by lib.db.songs().observeSaved().collectAsState(emptyList())
            val saved = savedSongs.any { it.id == song.id }
            if (song.isRadio) {
                val stars by lib.radioFavourites.stations.collectAsState()
                StarButton(stars.any { "radio:${it.uuid}" == song.id }, song.title) { lib.radioFavourites.toggle(song.toStation()) }
            } else if (!song.isLocal) BarIcon(if (saved) Icons.Check else Icons.Download, if (saved) "Saved" else "Save", if (saved) Palette.accent else Palette.ink2, 7.dp, "L") {
                scope.launch { if (saved) lib.downloads.remove(song.id) else lib.downloads.save(song) }
            }
            var menu by remember { mutableStateOf(false) }
            if (!song.isRadio) Box {
                BarIcon(Icons.More, "More", Palette.ink2) { menu = true }
                if (menu) SongMenu(services, song, { menu = false }) {}
            }
            BarIcon(Icons.Queue, "Queue", if (queueOpen) Palette.accent else Palette.ink2, 6.dp, onClick = onQueue)
            BarIcon(Icons.Equalizer, "Equalizer", Palette.ink2, 7.dp, onClick = onEqualizer)
            BarIcon(if (volume.muted) Icons.VolumeOff else Icons.Volume, if (volume.muted) "Unmute" else "Mute", if (volume.muted) Palette.accent else Palette.ink2, 7.dp, "M") { volume.toggleMute() }
            // in Discord each listener sets the bot's volume for themselves
            if (discordChannel(services) != null) Tip("Set the bot's volume in Discord") { Track(100f, 100f, Palette.ink2.copy(alpha = 0.35f), {}, {}, Modifier.padding(start = 8.dp).width(110.dp)) }
            else Track(if (volume.muted) 0f else volume.level, 100f, Palette.ink2, { volume.change(it) }, {}, Modifier.padding(start = 8.dp).width(110.dp))
        }
    }
}

/** Seek bar with the time on each side, in one line. */
@Composable
private fun BarSeek(player: MusicPlayer, s: PlayerUiState) {
    val position by player.position.collectAsState()
    var dragging by remember { mutableStateOf<Float?>(null) }
    val max = s.durationMs.toFloat().coerceAtLeast(1f)
    val shown = (dragging ?: position.toFloat()).coerceIn(0f, max)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        TimeText(clock(shown.toLong()), Palette.ink2, 12.sp)
        Track(shown, max, Palette.accent, { dragging = it }, { dragging?.let { player.seekTo(it.toLong()) }; dragging = null }, Modifier.weight(1f))
        // the only sign a song is trimmed: scissors before its length
        if (s.trim?.isWhole == false) Tip("Trimmed") { Icon(Icons.Cut, "Trimmed", Modifier.size(13.dp), tint = Palette.ink.copy(alpha = 0.5f)) }
        TimeText(clock(s.durationMs), Palette.ink2, 12.sp)
    }
}
