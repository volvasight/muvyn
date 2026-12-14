package com.volvasight.muvyn.desktop

import com.volvasight.muvyn.data.SHIFT_STEP_MS
import com.volvasight.muvyn.data.nudgeShift
import com.volvasight.muvyn.data.shiftLabel
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.basicMarquee
import com.volvasight.muvyn.data.source.isLocal
import com.volvasight.muvyn.data.source.isRadio
import com.volvasight.muvyn.data.source.toStation
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.volvasight.muvyn.data.LyricLine
import com.volvasight.muvyn.data.Lyrics
import com.volvasight.muvyn.data.indexAt
import com.volvasight.muvyn.data.kind
import com.volvasight.muvyn.data.source.Song
import com.volvasight.muvyn.player.RepeatMode
import kotlinx.coroutines.launch

internal sealed interface LyricsState {
    data object Loading : LyricsState
    data object None : LyricsState
    data object Failed : LyricsState
    data class Found(val lyrics: Lyrics) : LyricsState
}

/**
 * The big view of the song playing, after Ali's mockup: the cover, the name large, Save
 * and More, and the lyrics in a glass card under it. The song's own cover, blurred, lies behind ([NowPlayingBackdrop]);
 * the queue is in the panel on the right. No seek bar here: the one in the bar below is enough.
 */
@Composable
fun NowPlayingPage(
    services: Services, state: com.volvasight.muvyn.player.PlayerUiState, modifier: Modifier = Modifier,
    /** Open on the full lyrics (View full lyrics in the side panel); [onOpened] hears that it was taken. */
    lyricsFirst: Boolean = false, onOpened: () -> Unit = {}, onSoundPath: () -> Unit = {},
) {
    val lib = services.library
    val song = state.current
    val scope = rememberCoroutineScope()
    val savedIds by lib.db.songs().observeSaved().collectAsState(emptyList())
    val saved = song != null && savedIds.any { it.id == song.id }
    val shift by lib.settings.lyricsShift.collectAsState()

    if (song == null) {
        Column(modifier.fillMaxSize(), verticalArrangement = Arrangement.Center) {
            Text("Nothing playing", fontFamily = Heading, fontSize = 40.sp, color = Palette.ink)
            Text("Pick a song and it shows up here.", color = Palette.ink2, modifier = Modifier.padding(top = 8.dp))
        }
        return
    }
    // View full lyrics swaps the page for the lyrics alone; Now playing again brings the page back
    var full by remember(song.id) { mutableStateOf(startFullLyrics || lyricsFirst) }
    LaunchedEffect(Unit) { onOpened() }
    androidx.compose.animation.Crossfade(full, modifier, animationSpec = androidx.compose.animation.core.tween(300)) { showFull ->
    if (showFull) FullLyrics(services, song, shift[song.id] ?: 0, { full = false }, Modifier.fillMaxSize())
    else BoxWithConstraints(Modifier.fillMaxSize()) {
        // the cover gives way on a short window so the lyrics keep some room
        val cover = (maxHeight - 380.dp).coerceIn(170.dp, 300.dp)
        Column(Modifier.fillMaxSize().padding(top = 24.dp, bottom = LocalBottomInset.current + 4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SongCover(
                    song, cover, RoundedCornerShape(14.dp), large = true,
                    modifier = Modifier.shadow(28.dp, RoundedCornerShape(14.dp)).border(1.dp, Color.White.copy(alpha = 0.25f), RoundedCornerShape(14.dp)),
                )
                Column(Modifier.padding(start = 40.dp).weight(1f)) {
                    Row(
                        Modifier.clip(RoundedCornerShape(16.dp)).frosted(0.35f).border(1.dp, Palette.ink.copy(alpha = 0.12f), RoundedCornerShape(16.dp)).padding(horizontal = 12.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(Icons.Wave, null, Modifier.size(15.dp), tint = Palette.accent)
                        Text(discordChannel(services)?.let { "Discord · $it" } ?: state.from?.let { "Playing from $it" } ?: "Now playing", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Palette.ink, maxLines = 1)
                    }
                    // under the pill, not beside the artist (whose name length moves it); the height is kept while the sound isn't known yet
                    // a click opens the Sound path panel, in the queue's place
                    Box(Modifier.padding(top = 10.dp).height(24.dp), Alignment.CenterStart) {
                        state.quality?.let { Tip("Sound path") { QualityPill(it, song.id, Modifier.clip(RoundedCornerShape(6.dp)).press(shape = RoundedCornerShape(6.dp), onClick = onSoundPath)) } }
                    }
                    Text(
                        song.title, fontFamily = Manrope, fontWeight = FontWeight.ExtraBold, fontSize = if (song.title.length <= 18) 64.sp else 52.sp, letterSpacing = (-1.5).sp,
                        color = Palette.ink, maxLines = 1, softWrap = false,
                        modifier = Modifier.padding(top = 4.dp).titleMarquee(),
                    )
                    Text(song.artist, color = Palette.ink.copy(alpha = 0.85f), fontSize = 22.sp, maxLines = 1)
                    if (!song.isRadio) SongNote(services, song.id)
                    Row(Modifier.padding(top = 22.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        if (song.isRadio) {
                            val stars by lib.radioFavourites.stations.collectAsState()
                            val starred = stars.any { "radio:${it.uuid}" == song.id }
                            Pill(if (starred) "In Your stations" else "Add to Your stations", if (starred) Icons.Star else Icons.StarOutline, glass = true) { lib.radioFavourites.toggle(song.toStation()) }
                        } else if (!song.isLocal) Pill(if (saved) "Saved" else "Save", if (saved) Icons.Check else Icons.Download, glass = true) {
                            scope.launch { if (saved) lib.downloads.remove(song.id) else lib.downloads.save(song) }
                        }
                        if (!song.isRadio) Box {
                            var menu by remember { mutableStateOf(false) }
                            Pill("More", Icons.More, glass = true) { menu = true }
                            if (menu) SongMenu(services, song, { menu = false }) {}
                        }
                    }
                }
            }
            if (song.isRadio) {
                // a station has no lyrics: LIVE and what it says is on now
                val card = RoundedCornerShape(18.dp)
                Box(Modifier.padding(top = 30.dp).fillMaxWidth().weight(1f).heightIn(min = 120.dp).clip(card).frosted(0.4f).border(1.dp, Palette.ink.copy(alpha = 0.1f), card)) {
                    Waves(Modifier.align(Alignment.BottomEnd).fillMaxWidth().fillMaxHeight(0.45f).heightIn(max = 150.dp))
                    Column(Modifier.padding(28.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("LIVE", color = Palette.accent, fontSize = 13.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                        Text(state.onAir?.let { "Now: $it" } ?: "Live radio", fontFamily = Display, fontSize = 24.sp, color = Palette.ink, maxLines = 3)
                    }
                }
            } else {
            Row(Modifier.padding(top = 30.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.width(4.dp).height(22.dp).clip(RoundedCornerShape(2.dp)).background(Palette.accent))
                Text("Lyrics", fontFamily = Heading, fontSize = 22.sp, color = Palette.ink, modifier = Modifier.padding(start = 12.dp))
            }
            val card = RoundedCornerShape(18.dp)
            Box(Modifier.fillMaxWidth().weight(1f).heightIn(min = 120.dp).clip(card).frosted(0.4f).border(1.dp, Palette.ink.copy(alpha = 0.1f), card)) {
                Waves(Modifier.align(Alignment.BottomEnd).fillMaxWidth().fillMaxHeight(0.45f).heightIn(max = 150.dp))
                LyricsPanel(services, song, shift[song.id] ?: 0, Modifier.fillMaxSize().padding(start = 28.dp, end = 180.dp, top = 20.dp, bottom = 20.dp))
                Row(
                    Modifier.align(Alignment.TopEnd).padding(14.dp).clip(RoundedCornerShape(8.dp)).press(shape = RoundedCornerShape(8.dp)) { full = true }.padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text("View full lyrics", fontSize = 13.sp, color = Palette.ink2)
                    Chevron(left = false)
                }
            }
            }
        }
    }
    }
}

/**
 * The lyrics card's lower edge: a warm glow in the corner and three slow overlapping waves, each a soft fill with a thin
 * bright crest, running from a cooler neighbour of the cover's colour into the cover's colour itself.
 */
@Composable
private fun Waves(modifier: Modifier) {
    val tint by androidx.compose.animation.animateColorAsState(Palette.glow ?: Palette.accent, androidx.compose.animation.core.tween(600))
    val cool = remember(tint) { shiftHue(tint, -55f) }
    // drawn on its own layer and faded in from the top and the left, so nothing ends in a hard line and the lyrics on
    // the left stay clear
    androidx.compose.foundation.Canvas(modifier.graphicsLayer { compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen }) {
        val w = size.width; val h = size.height
        drawRect(Brush.radialGradient(listOf(tint.copy(alpha = 0.35f), Color.Transparent), center = androidx.compose.ui.geometry.Offset(w, h), radius = h * 2f))
        // one hill: rises from the bottom edge at [start], peaks, and comes back down to the bottom at [end] (past the
        // right edge for the last ones, where the card cuts it)
        fun hill(start: Float, end: Float, tall: Float) {
            val crest = androidx.compose.ui.graphics.Path()
            val steps = 90
            for (i in 0..steps) {
                val u = i / steps.toFloat()
                val x = w * (start + (end - start) * u)
                val y = h - 4f - (h - 8f) * tall * kotlin.math.sin(u * Math.PI.toFloat()).let { it * it }
                if (i == 0) crest.moveTo(x, y) else crest.lineTo(x, y)
            }
            val fill = androidx.compose.ui.graphics.Path().apply { addPath(crest); lineTo(w * end, h); lineTo(w * start, h); close() }
            drawPath(fill, Brush.verticalGradient(listOf(tint.copy(alpha = 0.22f), cool.copy(alpha = 0.08f)), startY = h * (1f - tall), endY = h))
            // the line fades out where the hill meets the bottom, so no flat line runs along the edge
            drawPath(crest, Brush.horizontalGradient(0f to Color.Transparent, 0.25f to cool.copy(alpha = 0.7f), 0.7f to tint, 1f to Color.Transparent, startX = w * start, endX = w * end), style = androidx.compose.ui.graphics.drawscope.Stroke(1.6.dp.toPx()))
        }
        hill(0.28f, 0.92f, 0.55f)
        hill(0.5f, 1.12f, 0.8f)
        hill(0.7f, 1.3f, 0.5f)
        drawRect(Brush.horizontalGradient(0.25f to Color.Transparent, 0.6f to Color.Black), blendMode = androidx.compose.ui.graphics.BlendMode.DstIn)
        drawRect(Brush.verticalGradient(0f to Color.Transparent, 0.35f to Color.Black), blendMode = androidx.compose.ui.graphics.BlendMode.DstIn)
    }
}

/** [c] turned round the colour wheel by [degrees], same strength and lightness. */
private fun shiftHue(c: Color, degrees: Float): Color {
    val hsb = java.awt.Color.RGBtoHSB((c.red * 255).toInt(), (c.green * 255).toInt(), (c.blue * 255).toInt(), null)
    val rgb = java.awt.Color.HSBtoRGB(((hsb[0] + degrees / 360f) % 1f + 1f) % 1f, hsb[1], hsb[2])
    return Color(rgb).copy(alpha = 1f)
}

/** Whether Now playing opens on the full lyrics; tests set it to draw that view. */
internal var startFullLyrics = false

/** The lyrics alone, large, following the singing; a click on a line jumps there. The song is named small on top. */
@Composable
private fun FullLyrics(services: Services, song: Song, shiftMs: Int, onBack: () -> Unit, modifier: Modifier) {
    val lyrics = lyricsFor(services, song)
    Column(modifier.padding(top = 8.dp)) {
        Text("‹ Now playing", color = Palette.ink2, fontSize = 14.sp, modifier = Modifier.clip(RoundedCornerShape(8.dp)).press(shape = RoundedCornerShape(8.dp), onClick = onBack).padding(vertical = 6.dp, horizontal = 4.dp))
        Row(Modifier.padding(top = 14.dp, bottom = 26.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Cover(song.thumbnailUrl ?: song.localThumbPath, 64.dp, RoundedCornerShape(10.dp))
            Column(Modifier.weight(1f)) {
                Text(song.title, fontFamily = Heading, fontSize = 26.sp, color = Palette.ink, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                Text(song.artist, color = Palette.ink2, fontSize = 15.sp, maxLines = 1)
            }
            val from = ((lyrics as? LyricsState.Found)?.lyrics as? Lyrics.Timed)?.from
            if (lyrics is LyricsState.Found || lyrics == LyricsState.None) LyricsSourceButton(services, song, from)
            // lyrics running ahead of or behind the singing: a tenth of a second a click, kept for this song
            if (from != null) {
                val set = services.library.settings::setLyricsShift
                // Reset sits first and keeps its place even while hidden, so − and + never move under the pointer
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.alpha(if (shiftMs != 0) 1f else 0f)) { Pill("Reset", glass = true) { if (shiftMs != 0) set(song.id, 0) } }
                    Pill("−", glass = true) { set(song.id, nudgeShift(shiftMs, -SHIFT_STEP_MS)) }
                    Text(shiftLabel(shiftMs), color = Palette.ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.widthIn(min = 140.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                    Pill("+", glass = true) { set(song.id, nudgeShift(shiftMs, SHIFT_STEP_MS)) }
                }
            }
        }
        LyricsPanel(services, song, shiftMs, Modifier.weight(1f).fillMaxWidth(), big = true)
    }
}

/** The lyrics of [song], looked up once per song and again when its source pick changes. */
@Composable
internal fun lyricsFor(services: Services, song: Song): LyricsState {
    val pick = services.library.settings.lyricsPick.collectAsState().value[song.id]
    val shownFor = remember { arrayOf<String?>(null) }
    val l by produceState<LyricsState>(LyricsState.Loading, song.id, pick) {
        // switching source on the same song keeps the old lyrics up until the new ones are there
        if (shownFor[0] != song.id) value = LyricsState.Loading
        shownFor[0] = song.id
        // a station has no lyrics to look up
        value = if (song.isRadio) LyricsState.None else try { services.lyrics(song)?.let { LyricsState.Found(it) } ?: LyricsState.None } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { LyricsState.Failed }
    }
    return l
}

@Composable
private fun LyricsPanel(services: Services, song: Song, shiftMs: Int, modifier: Modifier, big: Boolean = false) {
    val lyrics = lyricsFor(services, song)
    Box(modifier) {
        when (val l = lyrics) {
            LyricsState.Loading -> Text("Looking for lyrics…", fontFamily = Display, fontSize = 22.sp, color = Palette.ink2)
            LyricsState.None -> Text("No lyrics for this song", fontFamily = Display, fontSize = 20.sp, color = Palette.ink.copy(alpha = 0.4f))
            LyricsState.Failed -> Text("Couldn't load lyrics. Check your connection.", fontFamily = Display, fontSize = 22.sp, color = Palette.ink2)
            is LyricsState.Found -> when (val x = l.lyrics) {
                is Lyrics.Timed -> TimedLyrics(services, x, shiftMs, big)
                is Lyrics.Plain -> Column {
                    Text("Not timed", color = Palette.ink2, fontSize = 12.sp, modifier = Modifier.padding(bottom = 8.dp))
                    LazyColumn(contentPadding = PaddingValues(bottom = if (big) LocalBottomInset.current else 0.dp)) { itemsIndexed(x.lines) { _, line -> Text(line.ifBlank { " " }, fontFamily = Display, fontSize = if (big) 30.sp else 24.sp, lineHeight = if (big) 40.sp else 32.sp, color = Palette.ink.copy(alpha = 0.85f)) } }
                }
            }
        }
    }
}

@Composable
private fun TimedLyrics(services: Services, lyrics: Lyrics.Timed, shiftMs: Int, big: Boolean) =
    // in the card the sung line sits on top; on the full page it rests a quarter of the way down, as on the phone
    AnimatedLyrics(services, lyrics, shiftMs, big, restAt = if (big) .27f else 0f, bottomPad = if (big) LocalBottomInset.current else 0.dp)

/** The listener's note on the song, one quiet line under the artist; a click edits it. Nothing when there is none. */
@Composable
private fun SongNote(services: Services, songId: String) {
    val note by remember(songId) { services.library.db.notes().observe(songId) }.collectAsState(null)
    var editing by remember { mutableStateOf(false) }
    val text = note ?: return
    Tip("Edit note") {
        Text(
            text, fontFamily = Display, fontStyle = androidx.compose.ui.text.font.FontStyle.Italic, fontSize = 15.sp, lineHeight = 20.sp, maxLines = 3, color = Palette.ink2,
            modifier = Modifier.padding(top = 8.dp).clip(RoundedCornerShape(6.dp)).press(shape = RoundedCornerShape(6.dp)) { editing = true },
        )
    }
    if (editing) NoteDialog(services, songId, text) { editing = false }
}

/** Behind Now playing: the song's cover, large and blurred, melting into the window at the bottom and on the left. */
@Composable
fun NowPlayingBackdrop(song: Song?, base: Color, modifier: Modifier = Modifier) {
    val url = song?.let { it.thumbnailUrl ?: it.localThumbPath }
    val image by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, url) { value = url?.let { Covers.load(com.volvasight.muvyn.data.source.artAt(it, true)) } }
    Box(
        modifier.fillMaxSize().graphicsLayer { compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen }
            .drawWithContent { drawContent(); drawRect(Brush.verticalGradient(0.35f to Color.Black, 0.85f to Color.Transparent), blendMode = androidx.compose.ui.graphics.BlendMode.DstIn) },
    ) {
        androidx.compose.animation.Crossfade(image, animationSpec = androidx.compose.animation.core.tween(600)) { shown ->
            if (shown != null) androidx.compose.foundation.Image(shown, null, Modifier.fillMaxSize().blur(36.dp, androidx.compose.ui.draw.BlurredEdgeTreatment.Rectangle).graphicsLayer { alpha = 0.75f }, contentScale = androidx.compose.ui.layout.ContentScale.Crop)
        }
        Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to base.copy(alpha = 0.8f), 0.45f to base.copy(alpha = 0.35f), 1f to Color.Transparent)))
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to base.copy(alpha = 0.6f), 0.18f to Color.Transparent)))
    }
}

/**
 * "Lyrics from X ▾": opens a list of the lyrics sources to pick one for this song, as on the phone. Each source in
 * use is asked when the list opens; those with nothing for the song are greyed out. The pick is kept per song.
 */
@Composable
private fun LyricsSourceButton(services: Services, song: Song, from: String?) {
    val settings = services.library.settings
    val pick = settings.lyricsPick.collectAsState().value[song.id]
    var open by remember { mutableStateOf(false) }
    // source name to what it has: null while it is being asked, Result.failure when it has nothing
    val rows = remember(song.id) { mutableStateMapOf<String, Result<Lyrics>?>() }
    LaunchedEffect(open, song.id) {
        if (!open) return@LaunchedEffect
        val names = services.library.lyrics.enabledSources()
        rows.clear(); names.forEach { rows[it] = null }
        names.forEach { name ->
            launch {
                val l = try { services.library.lyrics.from(song, name) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { null }
                rows[name] = l?.let { Result.success(it) } ?: Result.failure(NoSuchElementException())
            }
        }
    }
    Box {
        Text(
            (if (from != null) "Lyrics from $from" else "Lyrics source") + "  ▾", color = Palette.ink.copy(alpha = 0.75f), fontSize = 13.sp,
            modifier = Modifier.clip(RoundedCornerShape(8.dp)).press(shape = RoundedCornerShape(8.dp)) { open = true }.padding(vertical = 6.dp, horizontal = 6.dp),
        )
        androidx.compose.material3.DropdownMenu(open, { open = false }, containerColor = Palette.surface) {
            fun choose(name: String?) { open = false; settings.setLyricsPick(song.id, name) }
            SourceRow("Automatic", "The best match", pick == null, enabled = true) { choose(null) }
            com.volvasight.muvyn.data.Lyrics.SOURCES.filter { it in rows }.forEach { name ->
                val r = rows[name]
                val note = when {
                    r == null -> "Checking…"
                    r.isFailure -> "Nothing for this song"
                    else -> when (r.getOrThrow().kind()) {
                        com.volvasight.muvyn.data.LyricsKind.WORD -> "Word by word"
                        com.volvasight.muvyn.data.LyricsKind.LINE -> "Line by line"
                        com.volvasight.muvyn.data.LyricsKind.PLAIN -> "Plain text"
                    }
                }
                SourceRow(name, note, pick == name, enabled = r?.isSuccess == true) { choose(name) }
            }
        }
    }
}

@Composable
private fun SourceRow(name: String, note: String, chosen: Boolean, enabled: Boolean, onClick: () -> Unit) =
    androidx.compose.material3.DropdownMenuItem(
        text = {
            Column {
                Text(name, color = if (enabled) Palette.ink else Palette.ink.copy(alpha = 0.4f), fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                Text(note, color = Palette.ink2.copy(alpha = if (enabled) 1f else 0.6f), fontSize = 12.sp)
            }
        },
        trailingIcon = if (chosen) ({ Icon(Icons.Check, "Chosen", Modifier.size(18.dp), tint = Palette.accent) }) else null,
        onClick = onClick, enabled = enabled,
    )
