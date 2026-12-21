@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.volvasight.muvyn.ui.nowplaying

import com.volvasight.muvyn.player.SleepState
import com.volvasight.muvyn.player.clockText
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.statusBarsIgnoringVisibility
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.volvasight.muvyn.player.OutputInfo
import com.volvasight.muvyn.player.RepeatMode
import com.volvasight.muvyn.player.PlayerUiState
import com.volvasight.muvyn.ui.Icons
import com.volvasight.muvyn.ui.components.Cover
import com.volvasight.muvyn.ui.components.LocalImageClient
import com.volvasight.muvyn.ui.components.coverTint
import com.volvasight.muvyn.data.next
import com.volvasight.muvyn.data.source.isLocal
import com.volvasight.muvyn.data.source.isRadio
import com.volvasight.muvyn.ui.voice.MicButton

sealed interface SaveUi {
    data object Unsaved : SaveUi
    data class Saving(val progress: Float) : SaveUi
    data object Saved : SaveUi
    data object Failed : SaveUi
}

/** The quieter of the page's two text colours: the content colour, dimmed. */
internal val Faint @Composable get() = LocalContentColor.current.copy(alpha = if (com.volvasight.muvyn.ui.theme.isDark()) .72f else .66f)

/** Behind the round ⋯, the bar's empty part and a picked mode button. */
internal val Dim @Composable get() = LocalContentColor.current.copy(alpha = if (com.volvasight.muvyn.ui.theme.isDark()) .22f else .16f)

/** What fills Now playing: the big cover, or lyrics or the queue in place of it, with the cover shrunk into a row. */
enum class NowPlayingMode { Cover, Lyrics, Queue }

/**
 * One screen, no scrolling: the cover runs full width under the status bar and fades into its own colour, then the
 * title, one lyric line, the progress bar, the controls, and lyrics, output and queue at the bottom. On a short screen or
 * with large text the cover gives way. Follows the app's theme: the cover colour deep on dark, pale on light.
 */
@Composable
fun NowPlayingContent(
    state: PlayerUiState, save: SaveUi,
    onClose: () -> Unit, onToggle: () -> Unit, onNext: () -> Unit, onPrev: () -> Unit,
    onSeek: (Long) -> Unit, onShuffle: () -> Unit, onRepeat: () -> Unit,
    onSave: () -> Unit, onMore: () -> Unit,
    modifier: Modifier = Modifier,
    saved: Set<String> = emptySet(), onPick: (Int) -> Unit = {},
    lyrics: LyricsUi = LyricsUi.None, onRetryLyrics: () -> Unit = {},
    mode: NowPlayingMode = NowPlayingMode.Cover, onMode: (NowPlayingMode) -> Unit = {},
    position: () -> Long = { 0L },
    sleep: SleepState = SleepState.Off, sleepLeft: () -> Long? = { null }, onSleep: () -> Unit = {},
    /** "1.25× · +2" when speed or pitch isn't normal, else null. */
    speedLabel: String? = null, onSpeed: () -> Unit = {},
    /** The playback speed, so lyrics count along at the same pace. */
    speed: Float = 1f,
    /** The ⋮ of a suggested song in the queue, with its queue position. */
    onSuggestionMore: (Int) -> Unit = {},
    /** The scissors by the time left of a trimmed song: opens the Trim sheet. */
    onTrim: () -> Unit = {},
    /** The quality label between the times: opens the Audio pipeline sheet. */
    onQuality: () -> Unit = {},
    /** Milliseconds this song's lyrics run earlier (negative: later), set in lyrics mode. */
    lyricsShift: Int = 0, onLyricsShift: (Int) -> Unit = {}, onLyricsSource: () -> Unit = {}, lyricsTranslate: Boolean = true,
    /** The translate toggle in the lyrics part of every layout; writes the same setting Settings shows. */
    onLyricsTranslate: (Boolean) -> Unit = {},
    /** The lyrics style shared by the Poster and the full lyrics page; one button changes both. */
    lyricsStyle: com.volvasight.muvyn.data.LyricsStyle = com.volvasight.muvyn.data.LyricsStyle.Classic,
    onLyricsStyle: (com.volvasight.muvyn.data.LyricsStyle) -> Unit = {},
    /** Chords for this song, shown over the synced lyrics while the Chord toggle in the lyrics panel is on. */
    chords: ChordUi = ChordUi.Off, onChordsToggle: (Boolean) -> Unit = {}, onRetryChords: () -> Unit = {},
    /** The listener's note on this song, one quiet line under the artist; tapping it edits it. */
    note: String? = null, onNote: () -> Unit = {},
    /** The output button in the bottom row: opens the Audio output sheet. */
    onOutput: () -> Unit = {},
    /** A drag in the queue, in places after the playing song (1 = next), and a song swiped away by its queue position. */
    onMove: (Int, Int) -> Unit = { _, _ -> }, onRemove: (Int) -> Unit = {},
    /** A live radio station is playing: whether it is in Your stations, and the star that adds or removes it. */
    starred: Boolean = false, onStar: () -> Unit = {},
    /** Tapping the artist under the title opens their page; not offered for local files or radio. */
    onOpenArtist: (com.volvasight.muvyn.data.source.Song) -> Unit = {},
    /** A downloaded song's file on the phone, for cutting sound into a shared lyric video; null when not downloaded. */
    savedAudioPath: suspend (String) -> String? = { null },
    /** Downloads a song the usual way (it stays in Saved) and returns its file, for the share page's labelled
     *  download-first tap; progress is 0..1. Only ever called from that tap. */
    downloadSong: suspend (com.volvasight.muvyn.data.source.Song, (Float) -> Unit) -> String? = { _, _ -> null },
    /** Cover, vinyl or poster in the cover area; tapping the artwork cycles them. Kept in Settings. */
    art: com.volvasight.muvyn.data.NowPlayingArt = com.volvasight.muvyn.data.NowPlayingArt.Cover,
    onArt: (com.volvasight.muvyn.data.NowPlayingArt) -> Unit = {},
    /** The picked chord provider (a ChordProvider name; null is the automatic rotation), kept in Settings. */
    chordProvider: String? = null, onChordProvider: (String?) -> Unit = {},
    /** The live spectrum tap, for auto-offset listening; null hides its Auto button. */
    spectrum: com.volvasight.muvyn.player.SpectrumTap? = null,
    /** Voice search/control, for hands on the wheel; null hides its mic. */
    onVoice: (() -> Unit)? = null,
    /** Full voice is listening: the mic stays lit in the accent. */
    voiceListening: Boolean = false,
    voiceAwaiting: Boolean = false,
) {
    val song = state.current ?: return
    val live = song.isRadio
    // a new song closes the lyrics of the old one; the previous song's id is saveable, so turning
    // the phone (which remakes this screen for the same song) does not close them
    var lyricsSongId by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(song.id) {
        val previous = lyricsSongId
        lyricsSongId = song.id
        if (previous != null && previous != song.id && mode == NowPlayingMode.Lyrics) onMode(NowPlayingMode.Cover)
    }
    // the Chord toggle in the lyrics panel, off until asked for; saveable so turning the phone keeps it.
    // Re-said to the view model whenever it changes or this screen is remade (rotation, process death), which
    // is also what starts the lookup — never before the toggle is on. While it stays on, a new song is looked
    // up as it starts, even though the panel itself closes back to the cover on a song change.
    var chordsOn by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(chordsOn) { onChordsToggle(chordsOn) }
    // sideways clean view (Kyra): tapping the right pane hides every button but the
    // seekbar, leaving title, artist and the words with the room the buttons had;
    // tapping again brings them back. Kept here so Cover, Vinyl and Poster share it.
    var cleanLandscape by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    val client = LocalImageClient.current
    val files = androidx.compose.ui.platform.LocalContext.current.contentResolver
    val tint by produceState<Color?>(null, song.id, client) { value = coverTint(client, song.thumbnailUrl, song.localThumbPath, files) }
    val cover by animateColorAsState(tint ?: Color(0xFF2A2E35), tween(500), label = "cover colour")
    val dark = com.volvasight.muvyn.ui.theme.isDark()
    val top = if (dark) cover else pale(cover, .3f, .91f)
    val bottom = if (dark) lerp(cover, Color.Black, .6f) else pale(cover, .15f, .955f)
    val ink = if (dark) Color.White else Color(0xFF15181C)
    // white status icons over the cover's dark shade; on a pale page in lyrics or queue mode, dark ones
    val view = androidx.compose.ui.platform.LocalView.current
    val bars = remember(view) { (view.context as? android.app.Activity)?.window?.takeIf { !view.isInEditMode }?.let { androidx.core.view.WindowCompat.getInsetsController(it, view) } }
    val lightStatus = !dark && mode != NowPlayingMode.Cover
    androidx.compose.runtime.SideEffect { bars?.isAppearanceLightStatusBars = lightStatus; bars?.isAppearanceLightNavigationBars = !dark }
    androidx.compose.runtime.DisposableEffect(bars, dark) { onDispose { bars?.isAppearanceLightStatusBars = !dark; bars?.isAppearanceLightNavigationBars = !dark } }
    val output = rememberOutput()
    // lyrics are timed to the whole song; the player counts from the trim's start
    val trimStart = state.trim?.startMs ?: 0L
    val sung = remember(trimStart, position, lyricsShift) { { position() + trimStart + lyricsShift } }
    CompositionLocalProvider(LocalContentColor provides ink) {
    val blur by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, song.id, client) { value = com.volvasight.muvyn.ui.components.coverBlur(client, song.thumbnailUrl, song.localThumbPath, files) }
    // the Cover layout's one full-field background: a gradient of the cover's own dominant colours,
    // darkened (see coverGradientColors), taken from the blur bitmap already loaded above — no new
    // fetch — and remembered per song. Vinyl and Poster keep the blurred veil below, unchanged.
    val coverLayout = art == com.volvasight.muvyn.data.NowPlayingArt.Cover
    val gradient = remember(song.id, blur) { coverGradientColors(blur?.asAndroidBitmap()) }
    val gradTop by animateColorAsState(if (dark) gradient.top else pale(gradient.top, .35f, .93f), tween(500), label = "cover gradient top")
    val gradMid by animateColorAsState(if (dark) gradient.mid else pale(gradient.mid, .3f, .96f), tween(500), label = "cover gradient mid")
    val gradBottom by animateColorAsState(if (dark) gradient.bottom else pale(gradient.bottom, .2f, .985f), tween(500), label = "cover gradient bottom")
    // pure black keeps a near-black page; otherwise the veil is the cover colour, deep or pale
    val black = dark && MaterialTheme.colorScheme.background == Color.Black
    val veilTop = if (black) Color(0xFF0B0B0C) else top
    val veilBottom = if (black) Color(0xFF050506) else bottom
    // one background for the whole screen: the cover blurred and stretched to fill, under a veil of its colour, so the
    // sharp cover fades into its own texture and no edge can show
    // with lyrics open three soft patches in the cover colour's neighbouring hues drift over the page, one loop every 45 s;
    // read only while drawing, so nothing recomposes
    val context = androidx.compose.ui.platform.LocalContext.current
    val calm = remember { android.provider.Settings.Global.getFloat(context.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }
    // eased in and out over 1.5 s, so opening or closing lyrics doesn't jump the picture; nothing runs once it is back at rest
    val amount = androidx.compose.animation.core.animateFloatAsState(if (mode == NowPlayingMode.Lyrics && !calm) 1f else 0f, tween(1500), label = "drift amount")
    val drift = if (mode == NowPlayingMode.Lyrics && !calm || amount.value > 0f) androidx.compose.animation.core.rememberInfiniteTransition(label = "drift")
        .animateFloat(0f, 1f, androidx.compose.animation.core.infiniteRepeatable(tween(45_000, easing = androidx.compose.animation.core.LinearEasing)), label = "t") else null
    val blobs = remember(top, dark) { listOf(hueShift(top, -40f), hueShift(top, 40f), lerp(top, if (dark) Color.Black else Color.White, .55f)) }
    // the vinyl's turn, kept here so lyrics or the queue opening over it does not restart it
    val vinylSpin = remember { VinylSpinState() }
    Box(modifier.fillMaxSize().drawBehind {
        if (coverLayout && size.width > size.height) {
            // sideways, to Kyra's example: the cover's dominant colour fills the whole
            // screen and its blurred texture melts across it, deepening toward the words,
            // so the sharp artwork on the left fades into its own colour with no edge
            drawRect(Brush.horizontalGradient(0f to gradTop, .55f to gradMid, 1f to gradBottom))
            blur?.let { b ->
                val scale = maxOf(size.width / b.width, size.height / b.height)
                val w = b.width * scale; val h = b.height * scale
                drawImage(
                    b, dstOffset = androidx.compose.ui.unit.IntOffset(((size.width - w) / 2).toInt(), ((size.height - h) / 2).toInt()),
                    dstSize = androidx.compose.ui.unit.IntSize(w.toInt(), h.toInt()),
                    alpha = if (dark) .55f else .3f, filterQuality = androidx.compose.ui.graphics.FilterQuality.High,
                )
                drawRect(Brush.horizontalGradient(0f to gradMid.copy(alpha = .18f), .55f to gradMid.copy(alpha = .55f), 1f to gradBottom.copy(alpha = .86f)))
            }
        } else if (coverLayout) {
            // one field, top colour through the second dominant at the middle to near-black
            drawRect(Brush.verticalGradient(0f to gradTop, .5f to gradMid, 1f to gradBottom))
        } else {
        drawRect(Brush.verticalGradient(listOf(veilTop, veilBottom)))
        blur?.let { b ->
            val scale = maxOf(size.width / b.width, size.height / b.height)
            val w = b.width * scale; val h = b.height * scale
            drawImage(
                b, dstOffset = androidx.compose.ui.unit.IntOffset(((size.width - w) / 2).toInt(), ((size.height - h) / 2).toInt()),
                dstSize = androidx.compose.ui.unit.IntSize(w.toInt(), h.toInt()), filterQuality = androidx.compose.ui.graphics.FilterQuality.High,
            )
            drawRect(Brush.verticalGradient(listOf(veilTop.copy(alpha = .8f), veilBottom.copy(alpha = .92f))))
        }
        }
        val k = if (coverLayout) 0f else amount.value
        if (k > 0f) {
            val a = (drift?.value ?: 0f) * 2f * Math.PI.toFloat()
            blobs.forEachIndexed { i, c ->
                val ph = a * (1 + i % 2) + i * 2.1f
                val at = androidx.compose.ui.geometry.Offset(size.width * (.5f + .4f * kotlin.math.cos(ph)), size.height * (.5f + .4f * kotlin.math.sin(ph * .8f + i)))
                drawRect(Brush.radialGradient(listOf(c.copy(alpha = .6f * k), Color.Transparent), at, size.maxDimension * .6f))
            }
        }
    }) {
        androidx.compose.animation.Crossfade(mode, animationSpec = tween(220), label = "now playing mode") { m ->
            if (m == NowPlayingMode.Cover && art == com.volvasight.muvyn.data.NowPlayingArt.Poster && !live) PosterView(
                state, save, note, lyrics, sung, output, onClose, onToggle, onNext, onPrev, onShuffle, onRepeat,
                position, onSeek, onSave, onMore, onNote, onOpenArtist, onMode, onOutput, onRetryLyrics,
                onTrim, onQuality, lyricsTranslate, onLyricsTranslate, lyricsStyle, onLyricsStyle, speed, sleep, sleepLeft, onSleep, speedLabel, onSpeed, onArt,
                clean = cleanLandscape, onToggleClean = { cleanLandscape = !cleanLandscape },
            )
            else if (m == NowPlayingMode.Cover) BoxWithConstraints(Modifier.fillMaxSize()) {
                val density = LocalDensity.current
                var body by remember { mutableStateOf(0.dp) }
                // sideways, the portrait stack cannot fit: the artwork takes the left of the
                // screen at full height and the shared sideways pane the right — words at
                // the top, every button in two rows at the bottom (see LandscapePane)
                val landscape = maxWidth > maxHeight
                val pane = if (landscape) maxWidth * .46f else maxWidth
                val artWidth = maxWidth - pane
                // the cover fills what the controls leave, at most 40 dp taller than wide (its sides cut); more room goes under the bottom row
                val room = (maxHeight - body - 16.dp).coerceAtLeast(0.dp)
                val side = if (landscape) maxHeight + 48.dp else room.coerceIn(maxWidth + 48.dp, maxWidth + 88.dp)
                val shown = if (landscape) maxHeight else minOf(side, room)
                val poster = art == com.volvasight.muvyn.data.NowPlayingArt.Poster
                val vinyl = art == com.volvasight.muvyn.data.NowPlayingArt.Vinyl
                // the block (title down to the tools row) sits at the one place in every layout —
                // the vinyl's, lower than the cover height alone puts it, clear of the record's
                // bottom edge and of the poster's hero — using the empty space under the tools
                // row; the artwork keeps its size and place, so its area is figured from the
                // un-tightened body even when a short screen tightens the block's inner gaps.
                // Each layout's own body measure goes in (the poster's lyric preview is taller),
                // and the gaps absorb the difference, so the title row lands at the same top
                // whichever layout is showing and switching never moves the controls.
                // kept outside snapshot state: it must stay paired with the body measure it was figured
                // from, and writing it must not itself recompose (the body re-measure does that)
                val bodyReclaim = remember { floatArrayOf(0f) }
                // the shared top is figured from the screen and the nav inset alone (see
                // sharedTitleTopDp), never from this layout's measure, so switching layouts
                // cannot move the block; only the gaps answer to the measure
                val navInsetDp = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding().value
                val bodyLayout = vinylBodyLayout(maxWidth.value, maxHeight.value, body.value, bodyReclaim[0], navInsetDp = navInsetDp, fontScale = density.fontScale)
                SideEffect { bodyReclaim[0] = bodyLayout.reclaimDp }
                val shownUntightened = minOf((maxHeight - (body + bodyReclaim[0].dp) - 16.dp).coerceAtLeast(0.dp), maxWidth + 88.dp)
                val titleTopDp = bodyLayout.titleTopDp
                // the poster's hero: 61% of the screen as in Sonora, giving way so the controls
                // below keep their size and place and never running over the title row
                val hero = when {
                    landscape -> maxHeight
                    poster -> posterHeroDp(maxHeight.value, body.value + 16f, titleTopDp).dp
                    vinyl -> shownUntightened
                    else -> shown
                }
                // sideways the block has its whole pane, so its gaps keep their full air
                val gaps = if (landscape) VinylBodyLayout(0f, 0f, titleTopDp) else bodyLayout
                if (art == com.volvasight.muvyn.data.NowPlayingArt.Vinyl) {
                    // the record fills the whole screen over the page's one background — the cover colour
                    // blurred and veiled, top to bottom — and under the header and every control, so there
                    // is no fade, panel or horizontal edge anywhere behind or under it
                    VinylArt(
                        song, state.isPlaying, position,
                        state.durationMs.takeIf { it > 0 } ?: (song.durationSec * 1000L),
                        calm, vinylSpin, if (landscape) Modifier.width(artWidth).fillMaxHeight() else Modifier.fillMaxSize(),
                    )
                }
                Box(if (landscape) Modifier.width(artWidth).fillMaxHeight() else Modifier.fillMaxSize()) {
                    BigCover(
                        state, onClose, sleep, sleepLeft, onSleep, speedLabel, onSpeed, side, hero,
                        art, onArt, landscape = landscape,
                    )
                }
                if (landscape) LandscapePane(
                    state, save, note, lyrics, sung, output, onToggle, onNext, onPrev, onShuffle, onRepeat,
                    position, onSeek, onSave, onMore, onNote, onOpenArtist, onMode, onOutput, onRetryLyrics,
                    onTrim, onQuality, lyricsTranslate, onLyricsTranslate, lyricsStyle, onLyricsStyle, speed,
                    sleep, sleepLeft, onSleep, speedLabel, onSpeed, starred, onStar, seekbar = true,
                    clean = cleanLandscape, onToggleClean = { cleanLandscape = !cleanLandscape },
                    modifier = Modifier.width(pane).align(Alignment.CenterEnd).fillMaxHeight(),
                ) else Column(
                    Modifier.fillMaxWidth().offset(y = titleTopDp.dp)
                        .onSizeChanged { body = with(density) { it.height.toDp() } }
                        .windowInsetsPadding(WindowInsets.navigationBars).padding(start = 12.dp, end = 12.dp, bottom = 20.dp),
                ) {
                    TitleRow(song, save, note, onSave, onMore, onNote, Modifier.padding(horizontal = 12.dp), starred, onStar, onOpenArtist, lyricsTranslate, onLyricsTranslate)
                    if (live) {
                        LiveBar(state.onAir, Modifier.padding(horizontal = 12.dp).padding(top = vinylGapDp(18f, 6f, gaps).dp))
                        LiveControls(state, onToggle, Modifier.padding(top = vinylGapDp(16f, 4f, gaps).dp))
                    } else {
                        LyricsPeek(lyrics, sung, { onMode(NowPlayingMode.Lyrics) }, onRetryLyrics, Modifier.padding(start = 12.dp, end = 12.dp, top = vinylGapDp(10f, 2f, gaps).dp), big = poster)
                        ProgressBar(state, position, Modifier.padding(horizontal = 12.dp).padding(top = vinylGapDp(8f, 2f, gaps).dp), onSeek, onTrim, onQuality)
                        Controls(state, onToggle, onNext, onPrev, onShuffle, onRepeat, position, onSeek, Modifier.padding(top = vinylGapDp(16f, 4f, gaps).dp))
                    }
                    Tools(m, output, onMode, onOutput, Modifier.padding(top = vinylGapDp(16f, 4f, gaps).dp), live, liveLyrics = com.volvasight.muvyn.data.radioSong(state.onAir) != null, onVoice = onVoice, voiceListening = voiceListening, voiceAwaiting = voiceAwaiting)
                }
            } else ModeView(
                m, state, lyrics, onRetryLyrics, position, sung, speed, lyricsShift, onLyricsShift, onLyricsSource, lyricsTranslate, onLyricsTranslate, lyricsStyle, onLyricsStyle, onSeek, onTrim, onQuality,
                onToggle, onNext, onPrev, onShuffle, onRepeat, onMore, onMode, output, onOutput, saved, onPick, onSuggestionMore, onMove, onRemove, top, onOpenArtist,
                chords, chordsOn, { chordsOn = it }, onRetryChords, savedAudioPath, art, downloadSong,
                chordProvider, onChordProvider, spectrum = spectrum,
            )
        }
    }
    }
}

/** [c]'s hue, light: its saturation times [keep] at brightness [value], so a light page still carries the cover's colour. */
private fun pale(c: Color, keep: Float, value: Float): Color {
    val hsv = FloatArray(3); android.graphics.Color.colorToHSV(c.toArgb(), hsv)
    return Color(android.graphics.Color.HSVToColor(floatArrayOf(hsv[0], hsv[1] * keep, value)))
}

/**
 * The cover, slightly wider than the screen and as tall as the room allows, fading into the page at the bottom. A dark
 * shade over its top carries the status bar, the grabber and where the music comes from; swiping down closes.
 */
@Composable
private fun BigCover(
    state: PlayerUiState, onClose: () -> Unit, sleep: SleepState, sleepLeft: () -> Long?, onSleep: () -> Unit, speedLabel: String?, onSpeed: () -> Unit,
    side: androidx.compose.ui.unit.Dp, shown: androidx.compose.ui.unit.Dp,
    art: com.volvasight.muvyn.data.NowPlayingArt,
    onArt: (com.volvasight.muvyn.data.NowPlayingArt) -> Unit,
    /** The poster's curved seekbar under the hero's edge; null in the other layouts. */
    posterSeek: (@Composable () -> Unit)? = null,
    /** Small buttons in the hero's top-right corner (the poster's download, ⋯ and output). */
    corner: (@Composable () -> Unit)? = null,
    /** Sideways: no grabber or "Playing from" over the artwork, and the cover melts right. */
    landscape: Boolean = false,
) {
    val song = state.current ?: return
    var pulled by remember { mutableStateOf(0f) }
    Box(
        // One gesture detector for the artwork: a tap cycles Cover, Vinyl and Poster, a swipe
        // down closes as it always has. They cannot be separate detectors — the drag claims the
        // touch before a tap layer behind (or beside) it ever sees the release, so the tap would
        // never land. The header and pills inside keep their own taps: they consume the touch
        // before it reaches this box, and a consumed touch is left alone here.
        Modifier.fillMaxWidth().height(maxOf(shown, 120.dp))
            // no visible layout button any more, so the artwork itself carries the action for
            // accessibility: what it is, and what a tap does next
            .semantics {
                role = Role.Button
                contentDescription = "${song.title} cover art"
                onClick(label = "Show the ${art.next().name.lowercase()} layout") { onArt(art.next()); true }
            }
            .pointerInput(art) {
            awaitPointerEventScope {
                while (true) {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    if (down.isConsumed) continue
                    val tracker = VelocityTracker()
                    tracker.addPosition(down.uptimeMillis, down.position)
                    var dragging = false
                    var moved = false
                    var released = false
                    while (true) {
                        val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                        tracker.addPosition(change.uptimeMillis, change.position)
                        if (change.changedToUp()) { released = !change.isConsumed; break }
                        if (change.isConsumed && !dragging) break
                        if (!change.pressed) break
                        val dy = change.position.y - change.previousPosition.y
                        if (!dragging && kotlin.math.abs(change.position.y - down.position.y) > viewConfiguration.touchSlop) {
                            dragging = true
                            pulled = change.position.y - down.position.y
                        } else if (dragging) {
                            pulled += dy
                        }
                        if ((change.position - down.position).getDistance() > viewConfiguration.touchSlop) moved = true
                        if (dragging) change.consume()
                    }
                    when {
                        dragging -> if (pulled > 72.dp.toPx() || tracker.calculateVelocity().y > 1_800f) onClose()
                        released && !moved -> onArt(art.next())
                    }
                }
            }
        },
    ) {
        if (art == com.volvasight.muvyn.data.NowPlayingArt.Vinyl) {
            // nothing here: the record is already drawn full-screen behind this area (see above), over the
            // one background; the header and every control keep their places over it
        } else if (art == com.volvasight.muvyn.data.NowPlayingArt.Poster && landscape) {
            // sideways the hero stands on the left, its right edge Kyra's blue curve turned
            // upright, the seekbar riding just right of the edge; words and buttons beside it
            Box(Modifier.fillMaxSize().posterCurveVertical()) {
                Cover(
                    song.id, song.thumbnailUrl, song.localThumbPath, shown * 1.18f,
                    Modifier.align(Alignment.CenterStart).wrapContentSize(Alignment.CenterStart, unbounded = true).offset(x = (-36).dp),
                    radius = 0.dp, label = song.title, wide = true,
                )
                Box(
                    Modifier.fillMaxWidth().height(120.dp).align(Alignment.BottomCenter).background(
                        Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = .4f))),
                    ),
                )
            }
            posterSeek?.invoke()
        } else if (art == com.volvasight.muvyn.data.NowPlayingArt.Poster) {
            // the poster hero: artwork filling the hero, its lower edge sweeping down from the
            // left and flattening to the right, over the page's one background; the curved
            // seekbar rides just under that edge and the sung words sit below in the body
            Box(Modifier.fillMaxSize().posterCurve(posterSeek != null)) {
                Cover(
                    song.id, song.thumbnailUrl, song.localThumbPath, maxOf(side, shown),
                    Modifier.align(Alignment.TopCenter).wrapContentSize(Alignment.TopCenter, unbounded = true), radius = 0.dp, label = song.title, wide = true,
                )
                Box(
                    Modifier.fillMaxWidth().height(160.dp).align(Alignment.BottomCenter).background(
                        Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = .45f))),
                    ),
                )
            }
            posterSeek?.invoke()
        } else if (landscape) {
            // sideways the cover stands full height on the left and melts into its own
            // dominant colour toward the words — no box, no edge, as in Kyra's example
            Box(Modifier.fillMaxSize()) {
                Cover(
                    song.id, song.thumbnailUrl, song.localThumbPath, side,
                    Modifier.align(Alignment.TopStart).wrapContentSize(Alignment.TopStart, unbounded = true)
                        .offset(x = (-24).dp).fadeRight(),
                    radius = 0.dp, label = song.title, wide = true,
                )
            }
        } else {
            // no box around it: the cover itself turns clear by [shown], over the page's one background, so there is no edge to see
            Box(Modifier.fillMaxSize()) {
                Cover(
                    song.id, song.thumbnailUrl, song.localThumbPath, side,
                    Modifier.align(Alignment.TopCenter).wrapContentSize(Alignment.TopCenter, unbounded = true).fadeOut(if (side > 0.dp) shown / side else 1f), radius = 0.dp, label = song.title,
                )
            }
        }
        if (!landscape && art != com.volvasight.muvyn.data.NowPlayingArt.Vinyl) Box(
            Modifier.fillMaxWidth().height(200.dp).background(
                Brush.verticalGradient(*(0..12).map { k -> k / 12f to Color.Black.copy(alpha = .8f * (1f - smooth01(k / 12f))) }.toTypedArray()),
            ),
        )
        // white on both themes: it sits on the shade. Sideways it is gone entirely —
        // Kyra crossed the grabber and "Playing from" out; the pane carries the rest
        if (!landscape) CompositionLocalProvider(LocalContentColor provides Color.White) {
            Column(Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.statusBarsIgnoringVisibility)) {
                Column(
                    Modifier.fillMaxWidth().height(48.dp).clickable(onClickLabel = "Close player", onClick = onClose),
                    Arrangement.spacedBy(8.dp, Alignment.CenterVertically), Alignment.CenterHorizontally,
                ) {
                    Box(Modifier.size(36.dp, 4.dp).clip(CircleShape).background(Color.White.copy(alpha = .7f)))
                    Text(
                        androidx.compose.ui.text.buildAnnotatedString {
                            if (state.from == null) append("Now playing") else {
                                append("Playing from ")
                                withStyle(androidx.compose.ui.text.SpanStyle(color = Color.White, fontWeight = FontWeight.SemiBold)) { append(state.from) }
                            }
                        },
                        Modifier.padding(horizontal = 24.dp), style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp, fontWeight = FontWeight.Medium),
                        color = Color.White.copy(alpha = .86f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
                if (sleep != SleepState.Off || speedLabel != null) Row(Modifier.fillMaxWidth().padding(top = 6.dp), Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
                    if (speedLabel != null) InfoPill(Icons.Speed, speedLabel, "Change speed, pitch and style", onSpeed)
                    if (sleep != SleepState.Off) SleepPill(sleep, sleepLeft, onSleep)
                }
            }
        }
        if (corner != null) CompositionLocalProvider(LocalContentColor provides Color.White) {
            Box(Modifier.align(Alignment.TopEnd).windowInsetsPadding(WindowInsets.statusBarsIgnoringVisibility).padding(top = 4.dp, end = 8.dp)) { corner() }
        }
    }
}

/**
 * The poster hero's curved lower edge, after Sonora: the left side ends higher, the right side sweeps
 * up further, and the page's background shows under the curve.
 */
private fun Modifier.posterCurve(seekStrip: Boolean) = drawWithContent {
    // the strip under the edge is the seekbar's and the times'; the artwork ends above it
    val heroH = size.height - if (seekStrip) POSTER_SEEKBAR_STRIP_DP.dp.toPx() else 0f
    val curve = Path().apply {
        moveTo(0f, 0f)
        lineTo(0f, posterEdgeY(0f, size.width, heroH))
        var x = 0f
        while (x < size.width) { x = minOf(size.width, x + size.width / 48f); lineTo(x, posterEdgeY(x, size.width, heroH)) }
        lineTo(size.width, 0f)
        close()
    }
    with(drawContext.canvas) { save(); clipPath(curve); this@drawWithContent.drawContent(); restore() }
}

/** Room under the poster hero's curved edge for the seekbar and the times, in dp. */
internal const val POSTER_SEEKBAR_STRIP_DP = 44f

/**
 * The sideways poster hero's curved right edge: the box is 54% of the screen wide, so the
 * screen's width is recovered from it and [posterEdgeX] lands where the preview put it.
 */
private fun Modifier.posterCurveVertical() = drawWithContent {
    val screenW = size.width / .54f
    val curve = Path().apply {
        moveTo(0f, 0f)
        var y = 0f
        while (y < size.height) { lineTo(posterEdgeX(y, screenW, size.height), y); y = minOf(size.height, y + size.height / 48f) }
        lineTo(posterEdgeX(size.height, screenW, size.height), size.height)
        lineTo(0f, size.height)
        close()
    }
    with(drawContext.canvas) { save(); clipPath(curve); this@drawWithContent.drawContent(); restore() }
}

/** Fades what is drawn to clear toward the right, solid to 68% of its width, gone at the edge. */
private fun Modifier.fadeRight() = graphicsLayer { compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen }
    .drawWithContent {
        drawContent()
        val stops = (0..12).map { k ->
            val t = k / 12f
            (.68f + .31f * t) to Color.Black.copy(alpha = 1f - smooth01(t))
        }
        drawRect(Brush.horizontalGradient(*stops.toTypedArray()), blendMode = androidx.compose.ui.graphics.BlendMode.DstIn)
    }

/** Fades what is drawn to clear on a smooth curve, fully gone at [end] (a share of its height) and below. */
private fun Modifier.fadeOut(end: Float) = graphicsLayer { compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen }
    .drawWithContent {
        drawContent()
        // smoothstep from solid at half of [end] to clear at [end]: no slope where the fade starts or ends, so no line shows
        val from = end * .5f
        val stops = (0..12).map { k ->
            val t = k / 12f
            (from + (end - from) * t).coerceIn(0f, 1f) to Color.Black.copy(alpha = 1f - smooth01(t))
        }
        drawRect(Brush.verticalGradient(*stops.toTypedArray()), blendMode = androidx.compose.ui.graphics.BlendMode.DstIn)
    }

/** Soft top and bottom edges for the lyrics and the queue, so lines slide out of view instead of being cut. */
private fun Modifier.fadeEdges() = graphicsLayer { compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen }
    .drawWithContent {
        drawContent()
        val h = size.height.coerceAtLeast(1f)
        drawRect(
            Brush.verticalGradient(0f to Color.Transparent, (24.dp.toPx() / h).coerceAtMost(.3f) to Color.Black, (1f - 48.dp.toPx() / h).coerceAtLeast(.7f) to Color.Black, 1f to Color.Transparent),
            blendMode = androidx.compose.ui.graphics.BlendMode.DstIn,
        )
    }

/**
 * The artist under the title. Tapping opens the artist's page (the chosen accent colour says so, the same
 * colour the lyric translation wears); a file on the phone and a radio station have no artist page, so
 * theirs stays plain faint text.
 */
@Composable
private fun ArtistText(song: com.volvasight.muvyn.data.source.Song, style: androidx.compose.ui.text.TextStyle, onOpenArtist: (com.volvasight.muvyn.data.source.Song) -> Unit, tappable: Boolean = true) {
    val openable = tappable && !song.isLocal && !song.isRadio && song.artist.isNotBlank()
    Text(
        song.artist,
        if (openable) Modifier.clickable(role = Role.Button, onClickLabel = "Open artist page") { onOpenArtist(song) }
            .semantics { contentDescription = "Open artist page for ${song.artist}" } else Modifier,
        style = style,
        color = if (openable) MaterialTheme.colorScheme.primary else Faint, maxLines = 1, overflow = TextOverflow.Ellipsis,
    )
}

/** Title and artist the same size, the note under them, then translate, save and the round ⋯ for the song menu. */
@Composable
private fun TitleRow(song: com.volvasight.muvyn.data.source.Song, save: SaveUi, note: String?, onSave: () -> Unit, onMore: () -> Unit, onNote: () -> Unit, modifier: Modifier, starred: Boolean = false, onStar: () -> Unit = {}, onOpenArtist: (com.volvasight.muvyn.data.source.Song) -> Unit = {}, translate: Boolean = true, onTranslate: (Boolean) -> Unit = {}) {
    val big = MaterialTheme.typography.headlineSmall.copy(fontSize = 22.sp, lineHeight = 28.sp, letterSpacing = (-0.3).sp)
    Row(modifier.fillMaxWidth(), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(song.title, Modifier.basicMarquee(), style = big.copy(fontWeight = FontWeight.Bold), maxLines = 1)
            ArtistText(song, big.copy(fontWeight = FontWeight.Normal), onOpenArtist)
            if (note != null) Text(
                note, Modifier.padding(top = 4.dp).fillMaxWidth().clickable(onClickLabel = "Edit note", onClick = onNote).semantics { contentDescription = "Your note: $note" },
                style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp, fontStyle = androidx.compose.ui.text.font.FontStyle.Italic, lineHeight = 20.sp),
                color = Faint, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        if (song.isRadio) {
            // a station can't be saved or added to a list; the star keeps it in Your stations
            IconButton(onStar, Modifier.size(48.dp)) { Icon(if (starred) Icons.Star else Icons.StarOutline, if (starred) "Remove from Your stations" else "Add to Your stations", Modifier.size(26.dp)) }
        } else {
            // translate up here with download and ⋯, to Kyra's arrow — not down in the peek row
            TranslateButton(translate, onTranslate)
            // a file on the phone is already there: nothing to save
            if (!song.isLocal) SaveButton(save, onSave)
            RoundMore(onMore)
        }
    }
}

/** The song menu's ⋯ in a soft 40 dp circle, with a 48 dp touch area. */
@Composable
private fun RoundMore(onMore: () -> Unit, size: androidx.compose.ui.unit.Dp = 48.dp, plain: Boolean = false) {
    Box(Modifier.size(size).clip(CircleShape).clickable(role = Role.Button, onClick = onMore).semantics { contentDescription = "More options" }, Alignment.Center) {
        // sideways Kyra wants it plain like the lyrics/queue/speaker glyphs, no circle behind it
        Box(Modifier.size(size - 8.dp).clip(CircleShape).let { if (plain) it else it.background(Dim) }, Alignment.Center) { Icon(Icons.Dots, null, Modifier.size(size / 2)) }
    }
}

/**
 * Lyrics, output, queue on one row under the transport row: lyrics centred under Previous, queue
 * centred under Next, the output (icon and its name under it) in the middle, so a long headphone
 * name can't push the row around. The mode buttons show a rounded square while their mode is open;
 * a second tap goes back to the cover. The transport row above is 48 (shuffle), 64 (previous), 72
 * (play), 64 (next), 48 (repeat) spread SpaceBetween across the same width, so mirroring that
 * geometry here puts each icon's centre exactly under its transport button's centre without
 * touching the transport row itself.
 */
@Composable
private fun Tools(mode: NowPlayingMode, output: OutputInfo, onMode: (NowPlayingMode) -> Unit, onOutput: () -> Unit, modifier: Modifier, live: Boolean = false, liveLyrics: Boolean = false, onVoice: (() -> Unit)? = null, voiceListening: Boolean = false, voiceAwaiting: Boolean = false) {
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val gap = ((maxWidth - 296.dp) / 4).coerceAtLeast(0.dp)
        val prevCenter = 48.dp + gap + 32.dp
        val nextCenter = maxWidth - prevCenter
        androidx.compose.foundation.layout.Column(
            Modifier.align(Alignment.TopCenter).fillMaxWidth().padding(horizontal = 48.dp).clip(RoundedCornerShape(14.dp))
                .clickable(role = Role.Button, onClickLabel = "Change output", onClick = onOutput)
                .semantics(mergeDescendants = true) { contentDescription = "Audio output: ${output.name}" },
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(Modifier.size(48.dp), Alignment.Center) { Icon(outputIcon(output.look), null, Modifier.size(22.dp), tint = Faint) }
            Text(output.name, style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold), color = Faint, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(bottom = 4.dp))
        }
        // a live station has no queue, and lyrics only when it names its song; the buttons ride
        // over the output column's wide tap area so their own taps win where the two overlap
        if (!live || liveLyrics) {
            ModeButton(
                Icons.LyricsBubble, "Lyrics", mode == NowPlayingMode.Lyrics,
                Modifier.align(Alignment.TopStart).offset(x = prevCenter - 24.dp),
            ) { onMode(if (mode == NowPlayingMode.Lyrics) NowPlayingMode.Cover else NowPlayingMode.Lyrics) }
        }
        if (!live) {
            ModeButton(
                Icons.Queue, "Queue", mode == NowPlayingMode.Queue,
                Modifier.align(Alignment.TopStart).offset(x = nextCenter - 24.dp),
            ) { onMode(if (mode == NowPlayingMode.Queue) NowPlayingMode.Cover else NowPlayingMode.Queue) }
        }
        // the empty place under Repeat: a big plain mic for voice search/control, moving nothing else
        if (onVoice != null) MicButton(onVoice, Modifier.align(Alignment.TopEnd), plain = true, listening = voiceListening, awaiting = voiceAwaiting)
    }
}

/** Where the progress bar would be for a song: a live station has no length, so only the word and its dot. */
@Composable
private fun LiveBar(onAir: String?, modifier: Modifier) {
    Column(modifier.fillMaxWidth(), Arrangement.spacedBy(6.dp), Alignment.CenterHorizontally) {
        Row(Modifier.height(32.dp).semantics(mergeDescendants = true) { contentDescription = "Live radio" }, Arrangement.Center, Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary))
            Text("LIVE", Modifier.padding(start = 8.dp), style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold, letterSpacing = 1.5.sp), color = Faint)
        }
        // only when the station names its song
        if (onAir != null) Text("Now: $onAir", Modifier.basicMarquee(), style = MaterialTheme.typography.bodyMedium, color = Faint, maxLines = 1)
    }
}

/** Pause and play only: nothing to skip to, shuffle or repeat. */
@Composable
private fun LiveControls(state: PlayerUiState, onToggle: () -> Unit, modifier: Modifier) {
    Box(modifier.fillMaxWidth(), Alignment.Center) { PlayButton(state, onToggle) }
}

/**
 * Play/pause in an accent circle (MUVYN lime by default, the picked accent otherwise), the same
 * treatment as the artist page's play. The circle is 64 dp inside the button's existing 72 dp
 * footprint and the glyph keeps its existing 52 dp canvas, so nothing on the row grows or moves.
 * The glyph morphs between the play triangle and the pause bars instead of swapping icons.
 */
@Composable
private fun PlayButton(state: PlayerUiState, onToggle: () -> Unit, footprint: androidx.compose.ui.unit.Dp = 72.dp, circle: androidx.compose.ui.unit.Dp = 64.dp, glyph: androidx.compose.ui.unit.Dp = 52.dp) {
    val scheme = MaterialTheme.colorScheme
    Box(Modifier.size(footprint).clip(CircleShape).clickable(role = Role.Button, onClick = onToggle), Alignment.Center) {
        Box(Modifier.size(circle).clip(CircleShape).background(scheme.primary), Alignment.Center) {
            if (state.loading) CircularProgressIndicator(
                Modifier.size(glyph * .65f).semantics { contentDescription = "Loading" },
                color = scheme.onPrimary, strokeWidth = 3.4.dp,
            ) else MorphPlayGlyph(state.isPlaying, scheme.onPrimary, glyph)
        }
    }
}

/** The play triangle (8,5)-(19,12)-(8,19) morphing into the pause bars (6..10 and 14..18, 5..19), in the icons' 24-unit box. */
@Composable
private fun MorphPlayGlyph(playing: Boolean, tint: Color, glyphSize: androidx.compose.ui.unit.Dp = 52.dp) {
    val t by androidx.compose.animation.core.animateFloatAsState(
        if (playing) 1f else 0f, tween(220), label = "play pause morph",
    )
    Canvas(Modifier.size(glyphSize).semantics { contentDescription = if (playing) "Pause" else "Play" }) {
        val u = size.width / 24f
        fun lerp(a: Float, b: Float) = a + (b - a) * t
        // left shape: the triangle's left edge becomes the left bar; its point splits to the bar's right corners
        val left = androidx.compose.ui.graphics.Path().apply {
            moveTo(lerp(8f, 6f) * u, 5f * u)
            lineTo(lerp(19f, 10f) * u, lerp(12f, 5f) * u)
            lineTo(lerp(19f, 10f) * u, lerp(12f, 19f) * u)
            lineTo(lerp(8f, 6f) * u, 19f * u)
            close()
        }
        drawPath(left, tint)
        // right bar grows out of the triangle's point as the morph runs
        if (t > 0f) drawRect(
            tint,
            topLeft = Offset(lerp(19f, 14f) * u, lerp(12f, 5f) * u),
            size = androidx.compose.ui.geometry.Size(lerp(0f, 4f) * u, lerp(0f, 14f) * u),
        )
    }
}

@Composable
private fun ModeButton(icon: ImageVector, label: String, on: Boolean, modifier: Modifier = Modifier, size: androidx.compose.ui.unit.Dp = 48.dp, onClick: () -> Unit) {
    Box(
        modifier.size(size).clip(RoundedCornerShape(14.dp)).let { if (on) it.background(Dim) else it }
            .clickable(role = Role.Button, onClick = onClick).semantics { contentDescription = label; selected = on },
        Alignment.Center,
    ) { Icon(icon, null, Modifier.size(size / 2), tint = if (on) LocalContentColor.current else Faint) }
}

/** Hides the controls while the list is moved on by hand, and shows them again when it is moved back. */
private class Hider : NestedScrollConnection {
    var hidden by mutableStateOf(false)
    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
        if (source == NestedScrollSource.UserInput) { if (available.y < -1f) hidden = true else if (available.y > 1f) hidden = false }
        return Offset.Zero
    }
}

/**
 * Lyrics or the queue in place of the cover. The cover shrinks into a row at the top (a tap on it goes back). Lyrics
 * keep only the progress bar and their timing row, so nothing gets hit by accident while reading; the queue keeps the
 * controls too. Moving through the list by hand hides those; moving back, or the lyrics following the song again, shows them.
 */
@Composable
private fun ModeView(
    mode: NowPlayingMode, state: PlayerUiState, lyrics: LyricsUi, onRetry: () -> Unit, position: () -> Long, sung: () -> Long, speed: Float,
    shift: Int, onShift: (Int) -> Unit, onSource: () -> Unit, translate: Boolean, onTranslate: (Boolean) -> Unit,
    lyricsStyle: com.volvasight.muvyn.data.LyricsStyle, onLyricsStyle: (com.volvasight.muvyn.data.LyricsStyle) -> Unit, onSeek: (Long) -> Unit, onTrim: () -> Unit, onQuality: () -> Unit,
    onToggle: () -> Unit, onNext: () -> Unit, onPrev: () -> Unit, onShuffle: () -> Unit, onRepeat: () -> Unit, onMore: () -> Unit,
    onMode: (NowPlayingMode) -> Unit, output: OutputInfo, onOutput: () -> Unit,
    saved: Set<String>, onPick: (Int) -> Unit, onSuggestionMore: (Int) -> Unit, onMove: (Int, Int) -> Unit, onRemove: (Int) -> Unit, rowColor: Color,
    onOpenArtist: (com.volvasight.muvyn.data.source.Song) -> Unit = {},
    chords: ChordUi = ChordUi.Off, chordsOn: Boolean = false, onChordsToggle: (Boolean) -> Unit = {}, onRetryChords: () -> Unit = {},
    savedAudioPath: suspend (String) -> String? = { null },
    /** The layout the listener is using, so a shared picture/video shows the player the same way. */
    art: com.volvasight.muvyn.data.NowPlayingArt = com.volvasight.muvyn.data.NowPlayingArt.Cover,
    downloadSong: suspend (com.volvasight.muvyn.data.source.Song, (Float) -> Unit) -> String? = { _, _ -> null },
    chordProvider: String? = null, onChordProvider: (String?) -> Unit = {},
    /** The live spectrum tap, for auto-offset listening; null hides its Auto button. */
    spectrum: com.volvasight.muvyn.player.SpectrumTap? = null,
) {
    val song = state.current ?: return
    // a live station: the header names the song its metadata names, and there are no chords,
    // no sharing and no lyric styles — the words are plain, scrolled by hand (see the view model)
    val live = song.isRadio
    val radio = if (live) com.volvasight.muvyn.data.radioSong(state.onAir) else null
    val hider = remember(mode) { Hider() }
    val ready = (lyrics as? LyricsUi.Ready)?.lyrics
    // sharing the lyrics as a picture/video takes the panel over; playback carries on behind it
    var sharing by remember(song.id) { mutableStateOf(false) }
    if (sharing && mode == NowPlayingMode.Lyrics && ready != null) {
        com.volvasight.muvyn.ui.share.LyricSharePage(
            song, ready, shift, position() + (state.trim?.startMs ?: 0L), savedAudioPath, art,
            downloadSong = downloadSong,
        ) { sharing = false }
        return
    }
    // semitones the chords are shifted by, for this song only: a new song starts back at its own key
    var transpose by androidx.compose.runtime.saveable.rememberSaveable(song.id) { androidx.compose.runtime.mutableIntStateOf(0) }
    // the found sheet matched onto the lyric lines, so its chords can ride over the synced lyrics; null when
    // there is no sheet or no lyrics yet, and also when the sheet's words would not match these lines
    val sheet = (chords as? ChordUi.Ready)?.sheet
    val chordLines = remember(sheet, ready) {
        if (sheet == null || ready == null) null else com.volvasight.muvyn.data.mapChordsToLyricLines(
            sheet,
            when (ready) {
                is com.volvasight.muvyn.data.Lyrics.Timed -> ready.lines.map { it.text }
                is com.volvasight.muvyn.data.Lyrics.Plain -> ready.lines
            },
        )
    }
    val unpaired = chordsOn && ready != null && sheet != null && chordLines == null
    // the easier capo version of this sheet, and whether it is showing: by default it is, when it really is
    // easier; the listener's Mudah/Asli choice (-1 not made yet, 0 asli, 1 mudah) is kept for this song only.
    // The shapes shown shift down by the capo and along by the manual transpose; shape plus capo sounds the
    // song's key moved only by that transpose.
    val easy = remember(sheet) {
        sheet?.let { com.volvasight.muvyn.data.easyChordVersion(it.lines.flatMap { line -> line.segments.mapNotNull { segment -> segment.chord } }) }
    }
    var easyChoice by androidx.compose.runtime.saveable.rememberSaveable(song.id) { androidx.compose.runtime.mutableIntStateOf(-1) }
    val easySelected = easyChoice == 1 || (easyChoice == -1 && easy?.easier == true)
    val shownTranspose = transpose + if (easySelected) -(easy?.capo ?: 0) else 0
    // sideways the header and footer keep only what they need, so the words keep the room
    val shortPage = androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp < 520
    Column(Modifier.fillMaxSize()) {
        val density = LocalDensity.current
        var pulled by remember { mutableStateOf(0f) }
        // only the header starts a pull down, so the list below keeps its own scrolling
        Column(
            Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.statusBarsIgnoringVisibility).draggable(
                rememberDraggableState { pulled += it }, Orientation.Vertical,
                onDragStarted = { pulled = 0f },
                onDragStopped = { v -> if (pulled > with(density) { 56.dp.toPx() } || v > 1_800f) onMode(NowPlayingMode.Cover) },
            ),
        ) {
            Box(
                Modifier.fillMaxWidth().height(if (shortPage) 18.dp else 28.dp).clickable(onClickLabel = "Back to the cover") { onMode(NowPlayingMode.Cover) }.semantics { contentDescription = "Back to the cover" },
                Alignment.Center,
            ) { Box(Modifier.size(36.dp, 4.dp).clip(CircleShape).background(LocalContentColor.current.copy(alpha = .5f))) }
            Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                // the back row shares the header with the style pill, translate, share and more, so
                // its cover and padding stay small: at 64 dp with 12 dp padding the title column was
                // squeezed to ~50 dp on a 411 dp phone, the title ellipsised away and the row's own
                // centre landed on the cover's edge instead of the title. The artist is plain text
                // here too — a second clickable nested in the back row steals its taps.
                Row(
                    Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).clickable(onClickLabel = "Back to the cover") { onMode(NowPlayingMode.Cover) }.padding(8.dp),
                    Arrangement.spacedBy(10.dp), Alignment.CenterVertically,
                ) {
                    Cover(song.id, song.thumbnailUrl, song.localThumbPath, 56.dp, radius = 8.dp)
                    Column(Modifier.weight(1f)) {
                        val mid = MaterialTheme.typography.titleMedium.copy(fontSize = 18.sp, lineHeight = 23.sp)
                        Text(radio?.first ?: song.title, style = mid.copy(fontWeight = FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (radio != null) Text(radio.second, style = mid.copy(fontWeight = FontWeight.Normal), color = Faint, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        else ArtistText(song, mid.copy(fontWeight = FontWeight.Normal), onOpenArtist, tappable = false)
                    }
                }
                if (mode == NowPlayingMode.Lyrics && !live) LyricsStyleButton(lyricsStyle, onLyricsStyle)
                if (mode == NowPlayingMode.Lyrics) TranslateButton(translate, onTranslate)
                if (mode == NowPlayingMode.Lyrics && ready != null && !live) IconButton({ sharing = true }, Modifier.size(48.dp)) {
                    Icon(Icons.Share, "Share lyrics", Modifier.size(24.dp))
                }
                RoundMore(onMore)
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth().fadeEdges().nestedScroll(hider)) {
            if (mode == NowPlayingMode.Lyrics) {
                // the synced lyrics stay the page; with the Chord toggle on, a matched sheet's chords ride over
                // their lines. A sheet that would not match says so instead, and only with no lyrics at all does
                // the sheet stand on its own (keyed by song so a new one starts at its top)
                if (unpaired && !live) ChordUnpairedView(sheet!!)
                // a styled page (Impact/Night Glass and the rest) over the same engine; chords keep
                // riding the Classic page, exactly as locked, so the style waits while they are on
                else if (ready != null && !live && lyricsStyle != com.volvasight.muvyn.data.LyricsStyle.Classic && !chordsOn) StyledLyrics(
                    lyricsStyle, ready, sung, state.isPlaying, speed, translate, compact = false,
                    Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = if (shortPage) 8.dp else 20.dp),
                ) { line -> onSeek((line.atMs - (state.trim?.startMs ?: 0L) - shift).coerceAtLeast(0)) }
                else if (ready != null) LyricsLines(
                    state, position, ready, onSeek, speed = speed, shift = shift, sung = sung, translate = translate,
                    onReading = { if (!it) hider.hidden = false },
                    chordLines = if (chordsOn) chordLines else null, chordTranspose = shownTranspose,
                )
                else if (chordsOn && !live) androidx.compose.runtime.key(song.id) { ChordSheetView(chords, shownTranspose, song.title, song.artist, onRetryChords) }
                else Column(Modifier.fillMaxWidth().padding(24.dp)) {
                    Text(
                        when {
                            lyrics == LyricsUi.Loading -> "Looking for lyrics…"
                            lyrics == LyricsUi.Failed -> "Couldn't load lyrics. Check your connection."
                            live && radio == null -> "This station isn't naming its song, so there are no lyrics to look up."
                            else -> "No lyrics for this song."
                        },
                        style = MaterialTheme.typography.titleMedium, color = Faint,
                    )
                    if (lyrics == LyricsUi.Failed) androidx.compose.material3.TextButton(onRetry, Modifier.padding(top = 8.dp)) { Text("Try again", color = LocalContentColor.current) }
                }
            } else Column(Modifier.fillMaxSize()) {
                Text("Queue", Modifier.padding(start = 24.dp, end = 24.dp, top = 16.dp, bottom = 4.dp), style = MaterialTheme.typography.headlineSmall.copy(fontSize = 22.sp, fontWeight = FontWeight.Bold))
                Text(
                    androidx.compose.ui.text.buildAnnotatedString {
                        if (state.from == null) append("Next up") else {
                            append("Next from ")
                            withStyle(androidx.compose.ui.text.SpanStyle(color = LocalContentColor.current, fontWeight = FontWeight.SemiBold)) { append(state.from) }
                        }
                    },
                    Modifier.padding(start = 24.dp, end = 24.dp, top = 8.dp, bottom = 4.dp), style = MaterialTheme.typography.bodyLarge.copy(fontSize = 15.sp), color = Faint,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                if (state.upNextIndices().size <= 1) Text(
                    // says what the player will really do: the same rules as shouldAppend
                    when {
                        state.repeatMode == RepeatMode.ONE -> "This song plays again when it ends."
                        state.repeatMode == RepeatMode.ALL && state.queue.size > 1 -> "The list starts again when this one ends."
                        else -> "Similar songs are added as this one plays."
                    },
                    Modifier.padding(horizontal = 24.dp, vertical = 14.dp), style = MaterialTheme.typography.bodyMedium, color = Faint,
                )
                else com.volvasight.muvyn.ui.QueueList(state, saved, onSuggestionMore, onMove, onRemove, Modifier.weight(1f), rowColor = rowColor, onPick = onPick)
            }
        }
        // while the Chord toggle is on the controls stay put, so it is always there to turn back off
        androidx.compose.animation.AnimatedVisibility(!hider.hidden || (mode == NowPlayingMode.Lyrics && chordsOn)) {
            Column(Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.navigationBars).padding(start = 12.dp, end = 12.dp, bottom = if (shortPage) 8.dp else if (mode == NowPlayingMode.Lyrics) 24.dp else 20.dp)) {
                if (mode == NowPlayingMode.Lyrics && live) {
                    // where the words came from, and why they don't follow along: a live song
                    // is joined in the middle, so its place in the lyrics isn't known
                    (ready as? com.volvasight.muvyn.data.Lyrics.Plain)?.let {
                        Text(
                            "Lyrics from ${it.from} · live radio, scroll by hand",
                            Modifier.padding(start = 12.dp, bottom = 4.dp),
                            style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp), color = Faint,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                    LiveBar(state.onAir, Modifier.padding(horizontal = 12.dp))
                    LiveControls(state, onToggle, Modifier.padding(top = 6.dp))
                } else if (mode == NowPlayingMode.Lyrics) {
                    if (chordsOn) ChordControlsRow(chords, transpose, { transpose = it.coerceIn(-11, 11) }, onChordsToggle, song.title, song.artist, onRetryChords, Modifier.padding(start = 12.dp), easy = easy, easySelected = easySelected, onEasySelected = { easyChoice = if (it) 1 else 0 }, provider = chordProvider, onProvider = onChordProvider)
                    else Row(Modifier.padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        // the timing row keeps its place; the Chord toggle sits after it, at the same spot
                        // whether or not lyrics have loaded, so it never jumps under a finger
                        Box(Modifier.weight(1f)) { if (ready != null) TimingRow(ready, shift, onShift, onSource = onSource, spectrum = spectrum, position = position, playing = state.isPlaying) }
                        ChordToggle(on = false, onToggle = onChordsToggle)
                    }
                }
                if (!live) ProgressBar(state, position, Modifier.padding(horizontal = 12.dp), onSeek, onTrim, onQuality)
                if (mode == NowPlayingMode.Queue) {
                    Controls(state, onToggle, onNext, onPrev, onShuffle, onRepeat, position, onSeek, Modifier.padding(top = 6.dp))
                    Tools(mode, output, onMode, onOutput, Modifier.padding(top = 12.dp))
                }
            }
        }
    }
}

/**
 * Keeps the screen awake while this is in the composition and [on]. Meant to sit inside Now playing, so leaving it lets
 * the screen sleep again; the caller passes "playing" too, since a paused song gives no reason to keep it lit.
 */
@Composable
internal fun KeepScreenOn(on: Boolean) {
    val view = androidx.compose.ui.platform.LocalView.current
    androidx.compose.runtime.DisposableEffect(view, on) {
        view.keepScreenOn = on
        onDispose { view.keepScreenOn = false }
    }
}

/** A soft circle like the ⋯ beside it: download when not saved, a filling ring while saving, a check once saved, red when it failed. No accent: a user's accent can clash with the cover. */
@Composable
private fun SaveButton(save: SaveUi, onSave: () -> Unit, size: androidx.compose.ui.unit.Dp = 48.dp, plain: Boolean = false) {
    val scheme = MaterialTheme.colorScheme
    val label = saveLabel(save)
    Box(
        Modifier.size(size).clip(CircleShape).clickable(enabled = save is SaveUi.Unsaved || save is SaveUi.Failed, onClick = onSave)
            .semantics { contentDescription = label },
        Alignment.Center,
    ) {
        when (save) {
            SaveUi.Unsaved -> Box(Modifier.size(size - 8.dp).clip(CircleShape).let { if (plain) it else it.background(Dim) }, Alignment.Center) { Icon(Icons.Download, null, Modifier.size(size * .46f)) }
            is SaveUi.Saving -> Box(Modifier.size(size - 8.dp).clip(CircleShape).let { if (plain) it else it.background(Dim) }, Alignment.Center) {
                CircularProgressIndicator(progress = { save.progress }, modifier = Modifier.size(size * .62f), strokeWidth = 2.5.dp, color = LocalContentColor.current)
            }
            SaveUi.Saved -> Box(Modifier.size(size - 8.dp).clip(CircleShape).let { if (plain) it else it.background(Dim) }, Alignment.Center) { Icon(Icons.Check, null, Modifier.size(size * .46f)) }
            SaveUi.Failed -> Box(Modifier.size(size - 8.dp).clip(CircleShape).let { if (plain) it else it.background(scheme.error.copy(alpha = .18f)) }, Alignment.Center) { Icon(Icons.Download, null, Modifier.size(size * .46f), tint = scheme.error) }
        }
    }
}

/** A thick bar with no knob, still dragged to seek. Under it: time played, the quality label (opens the audio path) and time left. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ProgressBar(state: PlayerUiState, position: () -> Long, modifier: Modifier, onSeek: (Long) -> Unit, onTrim: (() -> Unit)? = null, onQuality: (() -> Unit)? = null, showQuality: Boolean = true) {
    var drag by remember { mutableStateOf<Float?>(null) }
    val duration = state.durationMs.takeIf { it > 0 } ?: ((state.current?.durationSec ?: 0) * 1000)
    val fraction = drag ?: if (duration > 0) (position().toFloat() / duration).coerceIn(0f, 1f) else 0f
    // full ink is too heavy on a pale page
    val ink = LocalContentColor.current.let { if (com.volvasight.muvyn.ui.theme.isDark()) it else it.copy(alpha = .72f) }
    val dim = Dim
    val small = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp, fontFeatureSettings = "tnum")
    Column(modifier) {
        Slider(
            value = fraction, onValueChange = { drag = it },
            onValueChangeFinished = { drag?.let { onSeek((it * duration).toLong()) }; drag = null },
            colors = SliderDefaults.colors(thumbColor = ink, activeTrackColor = ink, inactiveTrackColor = dim),
            thumb = { Spacer(Modifier.size(0.dp, 20.dp)) },
            track = {
                Box(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)).background(dim)) {
                    Box(Modifier.fillMaxWidth(fraction).height(6.dp).clip(RoundedCornerShape(3.dp)).background(ink))
                }
            },
            modifier = Modifier.height(20.dp).semantics { contentDescription = "Song position" },
        )
        val played = (fraction * duration).toLong()
        Box(Modifier.fillMaxWidth().height(32.dp)) {
            Text(formatTime(played), Modifier.align(Alignment.CenterStart), style = small, color = Faint)
            if (showQuality) state.quality?.let {
                QualityPill(it, Modifier.align(Alignment.Center).fillMaxHeight().clip(RoundedCornerShape(8.dp))
                    .let { m -> if (onQuality != null) m.clickable(onClickLabel = "Show audio path", onClick = onQuality) else m }.padding(horizontal = 8.dp))
            }
            Row(
                // scissors: the only sign a song is trimmed, opening the Trim sheet
                Modifier.align(Alignment.CenterEnd).fillMaxHeight().clip(CircleShape).let { if (state.trim != null && onTrim != null) it.clickable(onClickLabel = "Change trim", onClick = onTrim) else it },
                Arrangement.spacedBy(4.dp), Alignment.CenterVertically,
            ) {
                if (state.trim != null) Icon(Icons.Cut, "Trimmed", Modifier.size(12.dp), tint = Faint)
                Text("-" + formatTime(duration - played), style = small, color = Faint)
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Controls(
    state: PlayerUiState, onToggle: () -> Unit, onNext: () -> Unit, onPrev: () -> Unit, onShuffle: () -> Unit, onRepeat: () -> Unit,
    position: () -> Long, onSeek: (Long) -> Unit, modifier: Modifier,
    /** Sideways every button a step smaller, to Kyra's preview; upright sizes untouched. */
    compact: Boolean = false,
) {
    val skip = if (compact) 56.dp else 64.dp
    val skipIcon = if (compact) 34.dp else 40.dp
    val toggle = if (compact) 44.dp else 48.dp
    // a short line saying what the press just did; gone after a moment
    var hint by remember { mutableStateOf<String?>(null) }
    var hintTick by remember { mutableStateOf(0) }
    LaunchedEffect(hintTick) { if (hint != null) { kotlinx.coroutines.delay(1_500); hint = null } }
    fun say(text: String) { hint = text; hintTick++ }
    val slow = com.volvasight.muvyn.ui.components.rememberSlow(state.loading)
    val shown = hint ?: if (slow) com.volvasight.muvyn.ui.components.SLOW_TEXT else null
    Box(modifier.fillMaxWidth()) {
    androidx.compose.animation.AnimatedVisibility(
        shown != null, Modifier.align(Alignment.TopCenter).offset(y = (-34).dp),
        enter = androidx.compose.animation.fadeIn(), exit = androidx.compose.animation.fadeOut(),
    ) {
        Text(
            shown.orEmpty(), Modifier.clip(CircleShape).background(Color.Black.copy(alpha = .6f)).padding(horizontal = 14.dp, vertical = 6.dp),
            style = MaterialTheme.typography.labelLarge, color = Color.White,
        )
    }
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        // the order the button steps through: off, Shuffle, Smart shuffle, off
        ToggleIcon(if (state.smart) Icons.SmartShuffle else Icons.Shuffle, if (state.smart) "Smart shuffle" else "Shuffle", state.shuffle, size = toggle) {
            say(when { !state.shuffle -> "Shuffle on"; !state.smart -> "Smart shuffle on"; else -> "Shuffle off" })
            onShuffle()
        }
        // previous/next keep their existing 64 dp button and 40 dp icon; a long press seeks 10 s
        // instead of skipping, and the hint pill above the row says which way it went
        Box(
            Modifier.size(skip).clip(CircleShape).combinedClickable(
                role = Role.Button, onClick = onPrev, onLongClickLabel = "Back 10 seconds",
                onLongClick = { say("-10s"); onSeek((position() - 10_000).coerceAtLeast(0)) },
            ), Alignment.Center,
        ) { Icon(Icons.Prev, "Previous song", Modifier.size(skipIcon)) }
        if (compact) PlayButton(state, onToggle, footprint = 60.dp, circle = 54.dp, glyph = 44.dp) else PlayButton(state, onToggle)
        Box(
            Modifier.size(skip).clip(CircleShape).combinedClickable(
                role = Role.Button, onClick = onNext, onLongClickLabel = "Forward 10 seconds",
                onLongClick = {
                    say("+10s")
                    val end = state.durationMs
                    onSeek(if (end > 0) (position() + 10_000).coerceAtMost(end) else position() + 10_000)
                },
            ), Alignment.Center,
        ) { Icon(Icons.Next, "Next song", Modifier.size(skipIcon)) }
        ToggleIcon(
            if (state.repeatMode == RepeatMode.ONE) Icons.RepeatOne else Icons.Repeat,
            when (state.repeatMode) { RepeatMode.ALL -> "Repeat all"; RepeatMode.ONE -> "Repeat this song"; else -> "Repeat off" },
            state.repeatMode != RepeatMode.OFF, size = toggle,
        ) {
            // the order the button steps through: off, all, this song, off
            say(when (state.repeatMode) { RepeatMode.OFF -> "Repeat all songs"; RepeatMode.ALL -> "Repeat this song"; else -> "Repeat off" })
            onRepeat()
        }
    }
    }
}

@Composable
private fun ToggleIcon(icon: ImageVector, description: String, active: Boolean, size: androidx.compose.ui.unit.Dp = 48.dp, onClick: () -> Unit) {
    Box(Modifier.size(size), Alignment.Center) {
        // on is full white (or ink) with a dot, off is faded; no accent, which can clash with the cover
        IconButton(onClick, Modifier.size(size)) { Icon(icon, description, Modifier.size(size / 2), tint = if (active) LocalContentColor.current else Faint.copy(alpha = .45f)) }
        if (active) Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 4.dp).size(6.dp).clip(CircleShape).background(LocalContentColor.current))
    }
}

private fun saveLabel(save: SaveUi) = when (save) {
    SaveUi.Unsaved -> "Save on this phone"
    is SaveUi.Saving -> "Saved on this phone" // shown as saved at once; the file finishes in the background
    SaveUi.Saved -> "Saved on this phone"
    SaveUi.Failed -> "Save failed. Retry"
}

/** Writes, changes or deletes the note on a song. Empty saves as no note; the text is cut at [com.volvasight.muvyn.data.NOTE_MAX] as it is typed. */
@Composable
fun NoteDialog(initial: String, onSave: (String) -> Unit, onDismiss: () -> Unit) {
    var text by remember { mutableStateOf(initial) }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial.isEmpty()) "Add a note" else "Edit note") },
        text = {
            androidx.compose.material3.OutlinedTextField(
                text, { text = com.volvasight.muvyn.data.cutName(it.replace('\n', ' '), com.volvasight.muvyn.data.NOTE_MAX) }, maxLines = 4,
                placeholder = { Text("What this song means to you") },
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(capitalization = androidx.compose.ui.text.input.KeyboardCapitalization.Sentences),
            )
        },
        confirmButton = { androidx.compose.material3.TextButton({ onSave(text); onDismiss() }) { Text("Save") } },
        dismissButton = {
            Row {
                if (initial.isNotEmpty()) androidx.compose.material3.TextButton(
                    { onSave(""); onDismiss() }, colors = androidx.compose.material3.ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                ) { Text("Delete") }
                androidx.compose.material3.TextButton(onDismiss) { Text("Cancel") }
            }
        },
    )
}

internal fun formatTime(ms: Long): String {
    val total = (ms / 1000).coerceAtLeast(0)
    return "%d:%02d".format(total / 60, total % 60)
}

/** "Stops in 28:41" under the top bar while the sleep timer runs. Tapping it opens the timer sheet. */
@Composable
private fun SleepPill(sleep: SleepState, left: () -> Long?, onClick: () -> Unit) {
    val text by produceState("", sleep) {
        while (true) {
            value = if (sleep is SleepState.Minutes) "Stops in ${clockText(left() ?: 0)}" else "Stops after this song"
            kotlinx.coroutines.delay(1_000)
        }
    }
    InfoPill(Icons.Clock, text, "Change sleep timer", onClick)
}

@Composable
private fun InfoPill(icon: androidx.compose.ui.graphics.vector.ImageVector, text: String, clickLabel: String, onClick: () -> Unit) {
    Row(
        Modifier.clip(CircleShape).background(Color.White.copy(alpha = .12f)).clickable(onClickLabel = clickLabel, onClick = onClick)
            .height(32.dp).padding(start = 10.dp, end = 14.dp),
        Arrangement.spacedBy(6.dp), Alignment.CenterVertically,
    ) {
        Icon(icon, null, Modifier.size(18.dp))
        Text(text, style = MaterialTheme.typography.labelLarge.copy(fontSize = 14.sp, fontFeatureSettings = "tnum"))
    }
}

/** [c] with its hue turned by [deg]: the cover gives one colour, the lyrics page makes its neighbours. */
private fun hueShift(c: Color, deg: Float): Color {
    val hsv = FloatArray(3); android.graphics.Color.colorToHSV(c.toArgb(), hsv)
    hsv[0] = (hsv[0] + deg + 360f) % 360f
    return Color(android.graphics.Color.HSVToColor(hsv))
}

/** The Cover layout's background gradient: [top] through [mid] at the middle to near-black [bottom]. */
internal data class CoverGradient(val top: Color, val mid: Color, val bottom: Color)

/**
 * The gradient for the Cover layout (and its share mirrors), from a cover bitmap that is already
 * loaded: the cover's two dominant hues — the one covering most of it, and the most saturated
 * one at least 45° away from it with real area behind it — darkened and muted so white text
 * and the lime accent stay readable on them, the second colour sinking to near-black at the bottom. A cover with one hue
 * gives that hue twice, deeper at the middle; no cover, or one with no colour in it (grey, black,
 * white), falls back to plain near-black. Sampling is a coarse grid over the middle square, so a
 * full-size cover costs the same as the player's 32 px blur.
 */
internal fun coverGradientColors(cover: android.graphics.Bitmap?): CoverGradient {
    val black = CoverGradient(Color(0xFF0D0D10), Color(0xFF0A0A0D), Color(0xFF0A0A0D))
    if (cover == null || cover.width == 0 || cover.height == 0) return black
    val side = minOf(cover.width, cover.height)
    val x0 = (cover.width - side) / 2
    val y0 = (cover.height - side) / 2
    val grid = 48
    // per 15° hue bucket: area (mildly saturation-weighted), saturation strength, the
    // area-weighted hue direction, and area-weighted saturation
    val area = FloatArray(24); val weight = FloatArray(24); val sin = FloatArray(24); val cos = FloatArray(24); val sat = FloatArray(24)
    val hsv = FloatArray(3)
    for (gy in 0 until grid) for (gx in 0 until grid) {
        val px = cover.getPixel(x0 + (gx * 2 + 1) * side / (grid * 2), y0 + (gy * 2 + 1) * side / (grid * 2))
        if (android.graphics.Color.alpha(px) < 128) continue
        android.graphics.Color.colorToHSV(px, hsv)
        // near-black, near-white and grey carry no hue worth painting the page with
        if (hsv[2] < .07f || hsv[1] < .18f) continue
        val a = .35f + .65f * hsv[1]
        val b = (hsv[0] / 15f).toInt().coerceIn(0, 23)
        val rad = Math.toRadians(hsv[0].toDouble())
        area[b] += a; weight[b] += hsv[1] * hsv[1] * (.3f + .7f * hsv[2])
        sin[b] += a * kotlin.math.sin(rad).toFloat(); cos[b] += a * kotlin.math.cos(rad).toFloat(); sat[b] += a * hsv[1]
    }
    fun hueOf(b: Int) = (Math.toDegrees(kotlin.math.atan2(sin[b].toDouble(), cos[b].toDouble())) + 360.0).toFloat() % 360f
    fun hueDistance(a: Float, b: Float) = kotlin.math.abs(a - b).let { minOf(it, 360f - it) }
    val first = area.indices.maxByOrNull { area[it] } ?: return black
    if (area[first] <= 0f) return black
    val firstHue = hueOf(first)
    val second = area.indices
        .filter { it != first && area[it] >= area[first] * .12f && hueDistance(hueOf(it), firstHue) >= 45f }
        .maxByOrNull { weight[it] }
    fun darkened(hue: Float, saturation: Float, value: Float): Color {
        var c = Color(android.graphics.Color.HSVToColor(floatArrayOf(hue, saturation, value)))
        // white text must read on it wherever it lands; deepen until it does
        while (com.volvasight.muvyn.ui.theme.contrastRatio(Color.White, c) < 7.0) c = lerp(c, Color.Black, .1f)
        return c
    }
    val top = darkened(firstHue, (sat[first] / area[first] * .75f).coerceIn(.28f, .52f), .235f)
    val mid = if (second != null)
        darkened(hueOf(second), (sat[second] / area[second] * .85f).coerceIn(.34f, .66f), .295f)
    else
        darkened(firstHue, (sat[first] / area[first] * .85f).coerceIn(.34f, .58f), .29f)
    return CoverGradient(top, mid, lerp(mid, Color(0xFF0A0A0D), .86f))
}

/**
 * The sideways right pane, one shape for Cover, Vinyl and Poster to Kyra's preview v4:
 * it starts at 54% of the width in every layout (Cover and Vinyl sat too far left), title
 * with the plain quality badge at its right and artist at the top, a wide gap, then the
 * sung words aligned per style (Classic/Night Glass left, the rest centred), the seekbar under the words (the poster rides its curved
 * edge instead, so no second bar there), and every button in two rows at the bottom —
 * transport, then lyrics, queue, translate, style, download, ⋯ and the output, the last
 * four plain with no background behind them — a step smaller than upright. Nothing sits
 * over the artwork. Tapping the pane (the words included: sideways they never open the
 * full lyrics page, that stays upright-only) hides every button but the seekbar —
 * title, artist and words remain, the words taking the buttons' room — and tapping
 * again brings the buttons back. The buttons, seekbar, artist and pills keep their
 * own taps; only a tap nothing else claimed toggles.
 */
@Composable
private fun LandscapePane(
    state: PlayerUiState, save: SaveUi, note: String?, lyrics: LyricsUi, sung: () -> Long, output: OutputInfo,
    onToggle: () -> Unit, onNext: () -> Unit, onPrev: () -> Unit, onShuffle: () -> Unit, onRepeat: () -> Unit,
    position: () -> Long, onSeek: (Long) -> Unit, onSave: () -> Unit, onMore: () -> Unit, onNote: () -> Unit,
    onOpenArtist: (com.volvasight.muvyn.data.source.Song) -> Unit,
    onMode: (NowPlayingMode) -> Unit, onOutput: () -> Unit, onRetryLyrics: () -> Unit,
    onTrim: () -> Unit, onQuality: () -> Unit, translate: Boolean, onTranslate: (Boolean) -> Unit,
    lyricsStyle: com.volvasight.muvyn.data.LyricsStyle, onLyricsStyle: (com.volvasight.muvyn.data.LyricsStyle) -> Unit,
    speed: Float, sleep: SleepState, sleepLeft: () -> Long?, onSleep: () -> Unit,
    speedLabel: String?, onSpeed: () -> Unit, starred: Boolean, onStar: () -> Unit,
    seekbar: Boolean, clean: Boolean, onToggleClean: () -> Unit, modifier: Modifier = Modifier,
) {
    val song = state.current ?: return
    val live = song.isRadio
    val toggleClean by androidx.compose.runtime.rememberUpdatedState(onToggleClean)
    Column(
        modifier.windowInsetsPadding(WindowInsets.navigationBars)
            .pointerInput(Unit) { detectTapGestures { toggleClean() } }
            .padding(start = 24.dp, end = 24.dp, top = 20.dp, bottom = 12.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                song.title, Modifier.weight(1f).basicMarquee(),
                style = MaterialTheme.typography.headlineSmall.copy(fontSize = 22.sp, lineHeight = 28.sp, letterSpacing = (-0.3).sp, fontWeight = FontWeight.Bold),
                maxLines = 1,
            )
            // the quality badge plain at the top right in every sideways layout, clear of
            // the artist and the words; the seekbar below carries only its times
            if (!live && !clean) state.quality?.let {
                QualityPill(
                    it,
                    Modifier.padding(start = 12.dp).clip(RoundedCornerShape(8.dp))
                        .clickable(onClickLabel = "Show audio path", onClick = onQuality).padding(horizontal = 4.dp, vertical = 4.dp),
                )
            }
        }
        ArtistText(
            song,
            MaterialTheme.typography.headlineSmall.copy(fontSize = 20.sp, lineHeight = 26.sp, letterSpacing = (-0.3).sp),
            onOpenArtist,
        )
        if (note != null && !clean) Text(
            note, Modifier.padding(top = 4.dp).fillMaxWidth().clickable(onClickLabel = "Edit note", onClick = onNote)
                .semantics { contentDescription = "Your note: $note" },
            style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp, fontStyle = androidx.compose.ui.text.font.FontStyle.Italic, lineHeight = 20.sp),
            color = Faint, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        if (!clean && (sleep != SleepState.Off || speedLabel != null)) Row(Modifier.padding(top = 6.dp), Arrangement.spacedBy(8.dp)) {
            if (speedLabel != null) InfoPill(Icons.Speed, speedLabel, "Change speed, pitch and style", onSpeed)
            if (sleep != SleepState.Off) SleepPill(sleep, sleepLeft, onSleep)
        }
        // the words, in the room the title and the buttons leave them
        Box(Modifier.weight(1f).fillMaxWidth().padding(top = 22.dp)) {
            val readyLyrics = (lyrics as? LyricsUi.Ready)?.lyrics
            when {
                live -> LiveBar(state.onAir, Modifier.fillMaxWidth())
                lyricsStyle != com.volvasight.muvyn.data.LyricsStyle.Classic && readyLyrics != null -> StyledLyrics(
                    lyricsStyle, readyLyrics, sung, state.isPlaying, speed, translate, compact = true,
                    Modifier.fillMaxSize()
                        .clickable(role = Role.Button, onClickLabel = if (clean) "Show buttons" else "Hide buttons") { onToggleClean() }
                        .semantics { contentDescription = if (clean) "Show buttons" else "Hide buttons" },
                    cleanCenter = clean,
                )
                else -> PosterWords(
                    lyrics, sung, state.isPlaying, speed, translate, onRetryLyrics,
                    // Classic reads from the left, sideways too; clean (buttons hidden) the
                    // words drop to the middle of the pane, above the seekbar — Kyra's red box.
                    // With buttons showing the pane is exactly as approved, untouched.
                    Modifier.fillMaxSize(), fontSize = if (clean) 32f else 27f, cleanCenter = clean,
                    tapLabel = if (clean) "Show buttons" else "Hide buttons",
                ) { onToggleClean() }
            }
        }
        if (seekbar && !live) ProgressBar(state, position, Modifier.fillMaxWidth(), onSeek, onTrim, onQuality, showQuality = false)
        androidx.compose.animation.AnimatedVisibility(
            !clean,
            enter = androidx.compose.animation.fadeIn() + androidx.compose.animation.expandVertically(),
            exit = androidx.compose.animation.fadeOut() + androidx.compose.animation.shrinkVertically(),
        ) {
        Column {
        if (live) Box(Modifier.fillMaxWidth().padding(top = 4.dp), Alignment.Center) {
            PlayButton(state, onToggle, footprint = 60.dp, circle = 54.dp, glyph = 44.dp)
        } else Controls(
            state, onToggle, onNext, onPrev, onShuffle, onRepeat, position, onSeek,
            Modifier.padding(top = 2.dp), compact = true,
        )
        // every remaining button, in the one bottom row
        Row(Modifier.fillMaxWidth().padding(top = 4.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            if (live) {
                if (com.volvasight.muvyn.data.radioSong(state.onAir) != null)
                    ModeButton(Icons.LyricsBubble, "Lyrics", false, onClick = { onMode(NowPlayingMode.Lyrics) }, size = 44.dp)
                IconButton(onStar, Modifier.size(44.dp)) {
                    Icon(if (starred) Icons.Star else Icons.StarOutline, if (starred) "Remove from Your stations" else "Add to Your stations", Modifier.size(24.dp))
                }
            } else {
                ModeButton(Icons.LyricsBubble, "Lyrics", false, onClick = { onMode(NowPlayingMode.Lyrics) }, size = 44.dp)
                ModeButton(Icons.Queue, "Queue", false, onClick = { onMode(NowPlayingMode.Queue) }, size = 44.dp)
                TranslateButton(translate, onTranslate, size = 44.dp, plain = true)
                LyricsStyleButton(lyricsStyle, onLyricsStyle, plain = true)
                if (!song.isLocal) SaveButton(save, onSave, size = 44.dp, plain = true)
                RoundMore(onMore, size = 44.dp, plain = true)
            }
            Box(
                Modifier.size(44.dp).clip(CircleShape).clickable(role = Role.Button, onClickLabel = "Change output", onClick = onOutput)
                    .semantics { contentDescription = "Audio output: ${output.name}" },
                Alignment.Center,
            ) { Icon(outputIcon(output.look), null, Modifier.size(22.dp), tint = Faint) }
        }
        }
        }
    }
}

/**
 * The poster layout, to Kyra's sketch: the hero's edge sweeps down from the left with the lime
 * seekbar riding it, the buttons run down the left (shuffle, previous, play, next, repeat,
 * lyrics, queue — none bigger than the transport row's), and beside them the title, artist,
 * quality and the sung words large, word by word, with their translation small under them.
 * Download, ⋯ and the output sit small in the hero's top-right corner. Cover and Vinyl keep
 * the shared block; the poster is its own layout, so switching to it rearranges the page.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PosterView(
    state: PlayerUiState, save: SaveUi, note: String?, lyrics: LyricsUi, sung: () -> Long, output: OutputInfo,
    onClose: () -> Unit, onToggle: () -> Unit, onNext: () -> Unit, onPrev: () -> Unit,
    onShuffle: () -> Unit, onRepeat: () -> Unit, position: () -> Long, onSeek: (Long) -> Unit,
    onSave: () -> Unit, onMore: () -> Unit, onNote: () -> Unit,
    onOpenArtist: (com.volvasight.muvyn.data.source.Song) -> Unit,
    onMode: (NowPlayingMode) -> Unit, onOutput: () -> Unit, onRetryLyrics: () -> Unit,
    onTrim: () -> Unit, onQuality: () -> Unit, translate: Boolean, onTranslate: (Boolean) -> Unit,
    lyricsStyle: com.volvasight.muvyn.data.LyricsStyle, onLyricsStyle: (com.volvasight.muvyn.data.LyricsStyle) -> Unit, speed: Float,
    sleep: SleepState, sleepLeft: () -> Long?, onSleep: () -> Unit, speedLabel: String?, onSpeed: () -> Unit,
    onArt: (com.volvasight.muvyn.data.NowPlayingArt) -> Unit,
    clean: Boolean = false, onToggleClean: () -> Unit = {},
) {
    val song = state.current ?: return
    var hint by remember { mutableStateOf<String?>(null) }
    var hintTick by remember { mutableStateOf(0) }
    LaunchedEffect(hintTick) { if (hint != null) { kotlinx.coroutines.delay(1_500); hint = null } }
    fun say(text: String) { hint = text; hintTick++ }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val pageWidth = maxWidth
        val pageHeight = maxHeight
        val hero = posterHeroDp(maxHeight.value, POSTER_BODY_MIN_DP, maxHeight.value).dp
        // sideways the hero cannot sit over the body (its 420 dp body alone is taller than
        // the screen, so the hero measured zero): the hero takes the left at full height and
        // the buttons and words the right, the same body either way
        val landscape = maxWidth > maxHeight
        val heroArt: @Composable (androidx.compose.ui.unit.Dp, androidx.compose.ui.unit.Dp) -> Unit = { side, shown ->
            BigCover(
                state, onClose, sleep, sleepLeft, onSleep, speedLabel, onSpeed,
                side = side, shown = shown,
                art = com.volvasight.muvyn.data.NowPlayingArt.Poster, onArt = onArt,
                posterSeek = { PosterSeekbar(state, position, onSeek, onTrim) },
                landscape = landscape,
                corner = if (landscape) null else {{
                    Row(Modifier, Arrangement.spacedBy(2.dp), Alignment.CenterVertically) {
                        if (!song.isLocal) SaveButton(save, onSave)
                        RoundMore(onMore)
                        Box(
                            Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClickLabel = "Change output", onClick = onOutput)
                                .semantics { contentDescription = "Audio output: ${output.name}" },
                            Alignment.Center,
                        ) {
                            Box(Modifier.size(40.dp).clip(CircleShape).background(Color.White.copy(alpha = .16f)), Alignment.Center) {
                                Icon(outputIcon(output.look), null, Modifier.size(20.dp), tint = Color.White)
                            }
                        }
                    }
                }},
            )
        }
        val body: @Composable (Modifier) -> Unit = { bodyModifier ->
            Row(
                bodyModifier.windowInsetsPadding(WindowInsets.navigationBars)
                    .padding(start = 4.dp, end = 16.dp, bottom = 16.dp),
            ) {
                // the buttons down the left, spread over the body's height; every one no
                // bigger than its transport-row self, play's circle a step smaller still
                Column(
                    Modifier.width(72.dp).fillMaxHeight(),
                    Arrangement.SpaceBetween, Alignment.CenterHorizontally,
                ) {
                    ToggleIcon(if (state.smart) Icons.SmartShuffle else Icons.Shuffle, if (state.smart) "Smart shuffle" else "Shuffle", state.shuffle) {
                        say(when { !state.shuffle -> "Shuffle on"; !state.smart -> "Smart shuffle on"; else -> "Shuffle off" })
                        onShuffle()
                    }
                    Box(
                        Modifier.size(56.dp).clip(CircleShape).combinedClickable(
                            role = Role.Button, onClick = onPrev, onLongClickLabel = "Back 10 seconds",
                            onLongClick = { say("-10s"); onSeek((position() - 10_000).coerceAtLeast(0)) },
                        ), Alignment.Center,
                    ) { Icon(Icons.Prev, "Previous song", Modifier.size(36.dp)) }
                    PlayButton(state, onToggle, footprint = 64.dp, circle = 56.dp, glyph = 44.dp)
                    Box(
                        Modifier.size(56.dp).clip(CircleShape).combinedClickable(
                            role = Role.Button, onClick = onNext, onLongClickLabel = "Forward 10 seconds",
                            onLongClick = {
                                say("+10s")
                                val end = state.durationMs
                                onSeek(if (end > 0) (position() + 10_000).coerceAtMost(end) else position() + 10_000)
                            },
                        ), Alignment.Center,
                    ) { Icon(Icons.Next, "Next song", Modifier.size(36.dp)) }
                    ToggleIcon(
                        if (state.repeatMode == RepeatMode.ONE) Icons.RepeatOne else Icons.Repeat,
                        when (state.repeatMode) { RepeatMode.ALL -> "Repeat all"; RepeatMode.ONE -> "Repeat this song"; else -> "Repeat off" },
                        state.repeatMode != RepeatMode.OFF,
                    ) {
                        say(when (state.repeatMode) { RepeatMode.OFF -> "Repeat all songs"; RepeatMode.ALL -> "Repeat this song"; else -> "Repeat off" })
                        onRepeat()
                    }
                    ModeButton(Icons.LyricsBubble, "Lyrics", false) { onMode(NowPlayingMode.Lyrics) }
                    ModeButton(Icons.Queue, "Queue", false) { onMode(NowPlayingMode.Queue) }
                }
                Box(Modifier.weight(1f).fillMaxHeight().padding(start = 8.dp, top = 6.dp)) {
                Column(Modifier.fillMaxSize()) {
                    // title and artist beside the translate/style buttons, never under them:
                    // the old end padding sat inside the marquee, so a long title ran beneath both
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                song.title, Modifier.basicMarquee(),
                                style = MaterialTheme.typography.headlineSmall.copy(fontSize = 22.sp, lineHeight = 28.sp, letterSpacing = (-0.3).sp, fontWeight = FontWeight.Bold),
                                maxLines = 1,
                            )
                            ArtistText(
                                song,
                                MaterialTheme.typography.headlineSmall.copy(fontSize = 20.sp, lineHeight = 26.sp, letterSpacing = (-0.3).sp),
                                onOpenArtist,
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
                            TranslateButton(translate, onTranslate)
                            LyricsStyleButton(lyricsStyle, onLyricsStyle)
                        }
                    }
                    if (note != null) Text(
                        note, Modifier.padding(top = 4.dp).fillMaxWidth().clickable(onClickLabel = "Edit note", onClick = onNote)
                            .semantics { contentDescription = "Your note: $note" },
                        style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp, fontStyle = androidx.compose.ui.text.font.FontStyle.Italic, lineHeight = 20.sp),
                        color = Faint, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    state.quality?.let {
                        QualityPill(
                            it,
                            Modifier.padding(top = 6.dp).clip(RoundedCornerShape(8.dp))
                                .clickable(onClickLabel = "Show audio path", onClick = onQuality).padding(horizontal = 4.dp, vertical = 4.dp),
                        )
                    }
                    val readyLyrics = (lyrics as? LyricsUi.Ready)?.lyrics
                    if (lyricsStyle != com.volvasight.muvyn.data.LyricsStyle.Classic && readyLyrics != null) StyledLyrics(
                        lyricsStyle, readyLyrics, sung, state.isPlaying, speed, translate, compact = true,
                        Modifier.weight(1f).fillMaxWidth().padding(top = 14.dp)
                            .clickable(role = Role.Button, onClickLabel = "Show all lyrics") { onMode(NowPlayingMode.Lyrics) }
                            .semantics { contentDescription = "Show all lyrics" },
                    ) else PosterWords(
                        lyrics, sung, state.isPlaying, speed, translate, onRetryLyrics,
                        Modifier.weight(1f).fillMaxWidth().padding(top = 14.dp),
                    ) { onMode(NowPlayingMode.Lyrics) }
                }
                }
            }
        }
        if (landscape) Box(Modifier.fillMaxSize()) {
            // the hero on the left under its upright curve, seekbar riding the edge;
            // the shared sideways pane on the right, every button at its bottom
            Box(Modifier.width(pageWidth * .54f).fillMaxHeight()) { heroArt(pageWidth, pageHeight) }
            LandscapePane(
                state, save, note, lyrics, sung, output, onToggle, onNext, onPrev, onShuffle, onRepeat,
                position, onSeek, onSave, onMore, onNote, onOpenArtist, onMode, onOutput, onRetryLyrics,
                onTrim, onQuality, translate, onTranslate, lyricsStyle, onLyricsStyle, speed,
                sleep, sleepLeft, onSleep, speedLabel, onSpeed, starred = false, onStar = {},
                seekbar = false, clean = clean, onToggleClean = onToggleClean,
                modifier = Modifier.width(pageWidth * .46f).align(Alignment.CenterEnd).fillMaxHeight(),
            )
        } else Column(Modifier.fillMaxSize()) {
            heroArt(pageWidth, hero + POSTER_SEEKBAR_STRIP_DP.dp)
            body(Modifier.fillMaxWidth().weight(1f))
        }
        androidx.compose.animation.AnimatedVisibility(
            hint != null, Modifier.align(Alignment.BottomCenter).padding(bottom = 24.dp),
            enter = androidx.compose.animation.fadeIn(), exit = androidx.compose.animation.fadeOut(),
        ) {
            Text(
                hint.orEmpty(), Modifier.clip(CircleShape).background(Color.Black.copy(alpha = .6f)).padding(horizontal = 14.dp, vertical = 6.dp),
                style = MaterialTheme.typography.labelLarge, color = Color.White,
            )
        }
    }
}

/**
 * The seekbar riding the hero's curved edge: a lime line following the curve with a thumb on
 * it, dragged or tapped to seek, the times small at the right under the curve's flat end.
 * It claims its own touches, so seeking never cycles the layout or pulls the player closed.
 */
@Composable
private fun PosterSeekbar(state: PlayerUiState, position: () -> Long, onSeek: (Long) -> Unit, onTrim: () -> Unit) {
    // sideways the hero box is wider than tall and the bar rides the upright curve instead
    BoxWithConstraints(Modifier.fillMaxSize()) {
        if (maxWidth > maxHeight) PosterSeekbarVertical(state, position, onSeek, onTrim)
        else PosterSeekbarCurved(state, position, onSeek, onTrim)
    }
}

/**
 * The sideways seekbar: a lime line down the hero's upright curved edge, just right of it,
 * dragged or tapped to seek, the times at its foot. Only touches near the line are its
 * own, so taps elsewhere on the hero still cycle the layout.
 */
@Composable
private fun PosterSeekbarVertical(state: PlayerUiState, position: () -> Long, onSeek: (Long) -> Unit, onTrim: () -> Unit) {
    var drag by remember { mutableStateOf<Float?>(null) }
    val duration = state.durationMs.takeIf { it > 0 } ?: ((state.current?.durationSec ?: 0) * 1000)
    val fraction = drag ?: if (duration > 0) (position().toFloat() / duration).coerceIn(0f, 1f) else 0f
    val accent = MaterialTheme.colorScheme.primary
    val onAccent = MaterialTheme.colorScheme.onPrimary
    val track = LocalContentColor.current.copy(alpha = .35f)
    Box(Modifier.fillMaxSize()) {
        Canvas(
            Modifier.fillMaxSize()
                .pointerInput(duration) {
                    awaitPointerEventScope {
                        while (true) {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            if (down.isConsumed) continue
                            val screenW = size.width / .54f
                            val lineX = posterEdgeX(down.position.y, screenW, size.height.toFloat()) + 17.dp.toPx()
                            if (kotlin.math.abs(down.position.x - lineX) > 28.dp.toPx()) continue
                            val top = 26.dp.toPx(); val bottom = size.height - 26.dp.toPx()
                            fun fracAt(y: Float) = ((y - top) / (bottom - top)).coerceIn(0f, 1f)
                            down.consume()
                            var last = down.position
                            var dragging = false
                            while (true) {
                                val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                                if (change.changedToUp()) {
                                    change.consume()
                                    if (duration > 0) onSeek((fracAt(last.y) * duration).toLong())
                                    break
                                }
                                if (!change.pressed) break
                                if ((change.position - down.position).getDistance() > viewConfiguration.touchSlop) dragging = true
                                if (dragging) {
                                    change.consume()
                                    last = change.position
                                    drag = fracAt(last.y)
                                }
                            }
                            drag = null
                        }
                    }
                }
                .semantics {
                    contentDescription = "Song position"
                    progressBarRangeInfo = ProgressBarRangeInfo(fraction, 0f..1f)
                    setProgress { target ->
                        if (duration > 0) { onSeek((target.coerceIn(0f, 1f) * duration).toLong()); true } else false
                    }
                },
        ) {
            val screenW = size.width / .54f
            val top = 26.dp.toPx(); val bottom = size.height - 26.dp.toPx()
            fun point(f: Float): Offset {
                val y = top + f * (bottom - top)
                return Offset(posterEdgeX(y, screenW, size.height) + 17.dp.toPx(), y)
            }
            val whole = Path().apply {
                var f = 0f
                moveTo(point(0f).x, point(0f).y)
                while (f < 1f) { f = minOf(1f, f + 1f / 48f); val p = point(f); lineTo(p.x, p.y) }
            }
            drawPath(whole, track, style = Stroke(3.5.dp.toPx(), cap = StrokeCap.Round))
            if (fraction > 0f) {
                val played = Path().apply {
                    var f = 0f
                    moveTo(point(0f).x, point(0f).y)
                    while (f < fraction) { f = minOf(fraction, f + 1f / 48f); val p = point(f); lineTo(p.x, p.y) }
                }
                drawPath(played, accent, style = Stroke(3.5.dp.toPx(), cap = StrokeCap.Round))
            }
            val thumb = point(fraction)
            drawCircle(accent, 7.dp.toPx(), thumb)
            drawCircle(onAccent, 3.dp.toPx(), thumb)
        }
        val played = (fraction * duration).toLong()
        Row(
            Modifier.align(Alignment.BottomEnd).padding(end = 8.dp, bottom = 10.dp)
                .let { m -> if (state.trim != null) m.clip(CircleShape).clickable(onClickLabel = "Change trim", onClick = onTrim) else m },
            Arrangement.spacedBy(4.dp), Alignment.CenterVertically,
        ) {
            if (state.trim != null) Icon(Icons.Cut, "Trimmed", Modifier.size(12.dp), tint = Faint)
            Text(
                "${formatTime(played)}  /  -${formatTime(duration - played)}",
                style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp, fontFeatureSettings = "tnum"),
                color = Faint,
            )
        }
    }
}

@Composable
private fun PosterSeekbarCurved(state: PlayerUiState, position: () -> Long, onSeek: (Long) -> Unit, onTrim: () -> Unit) {
    var drag by remember { mutableStateOf<Float?>(null) }
    val duration = state.durationMs.takeIf { it > 0 } ?: ((state.current?.durationSec ?: 0) * 1000)
    val fraction = drag ?: if (duration > 0) (position().toFloat() / duration).coerceIn(0f, 1f) else 0f
    val accent = MaterialTheme.colorScheme.primary
    val onAccent = MaterialTheme.colorScheme.onPrimary
    val track = LocalContentColor.current.copy(alpha = .35f)
    Box(Modifier.fillMaxSize()) {
        Canvas(
            Modifier.fillMaxSize()
                // Only touches near the curved line are the seekbar's. The canvas spans the
                // whole hero so it can draw the curve, but a tap or swipe anywhere else on
                // the artwork must reach the hero behind it — tap cycles the layout, swipe
                // down closes — so those touches are left unconsumed here.
                .pointerInput(duration) {
                    awaitPointerEventScope {
                        while (true) {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            if (down.isConsumed) continue
                            val heroH = size.height - POSTER_SEEKBAR_STRIP_DP.dp.toPx()
                            val lineY = posterEdgeY(down.position.x, size.width.toFloat(), heroH) + 10.dp.toPx()
                            if (kotlin.math.abs(down.position.y - lineY) > 28.dp.toPx()) continue
                            down.consume()
                            var last = down.position
                            var dragging = false
                            while (true) {
                                val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                                if (change.changedToUp()) {
                                    change.consume()
                                    if (duration > 0) onSeek((posterSeekFraction(last.x, size.width.toFloat()) * duration).toLong())
                                    break
                                }
                                if (!change.pressed) break
                                if ((change.position - down.position).getDistance() > viewConfiguration.touchSlop) dragging = true
                                if (dragging) {
                                    change.consume()
                                    last = change.position
                                    drag = posterSeekFraction(last.x, size.width.toFloat())
                                }
                            }
                            drag = null
                        }
                    }
                }
                .semantics {
                    contentDescription = "Song position"
                    progressBarRangeInfo = ProgressBarRangeInfo(fraction, 0f..1f)
                    setProgress { target ->
                        if (duration > 0) { onSeek((target.coerceIn(0f, 1f) * duration).toLong()); true } else false
                    }
                },
        ) {
            val heroH = size.height - POSTER_SEEKBAR_STRIP_DP.dp.toPx()
            val lift = 10.dp.toPx()
            fun point(f: Float): Offset {
                val x = posterSeekX(f, size.width)
                return Offset(x, posterEdgeY(x, size.width, heroH) + lift)
            }
            val whole = Path().apply {
                var f = 0f
                moveTo(point(0f).x, point(0f).y)
                while (f < 1f) { f = minOf(1f, f + 1f / 48f); val p = point(f); lineTo(p.x, p.y) }
            }
            drawPath(whole, track, style = Stroke(3.5.dp.toPx(), cap = StrokeCap.Round))
            if (fraction > 0f) {
                val played = Path().apply {
                    var f = 0f
                    moveTo(point(0f).x, point(0f).y)
                    while (f < fraction) { f = minOf(fraction, f + 1f / 48f); val p = point(f); lineTo(p.x, p.y) }
                }
                drawPath(played, accent, style = Stroke(3.5.dp.toPx(), cap = StrokeCap.Round))
            }
            val thumb = point(fraction)
            drawCircle(accent, 7.dp.toPx(), thumb)
            drawCircle(onAccent, 3.dp.toPx(), thumb)
        }
        val played = (fraction * duration).toLong()
        Row(
            Modifier.align(Alignment.BottomEnd).padding(end = 16.dp, bottom = 2.dp)
                .let { m -> if (state.trim != null) m.clip(CircleShape).clickable(onClickLabel = "Change trim", onClick = onTrim) else m },
            Arrangement.spacedBy(4.dp), Alignment.CenterVertically,
        ) {
            if (state.trim != null) Icon(Icons.Cut, "Trimmed", Modifier.size(12.dp), tint = Faint)
            Text(
                "${formatTime(played)}  /  -${formatTime(duration - played)}",
                style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp, fontFeatureSettings = "tnum"),
                color = Faint,
            )
        }
    }
}

/**
 * The sung words, big and flowing: the line being sung word by word — words already sung in
 * full ink, the ones still to come grey — and the lines after it dimmer underneath, filling
 * the area as in Kyra's reference, never one line alone in a tall empty box. The words light
 * from the same smoothed clock the lyrics page uses: the player's position only ticks twice a
 * second, and reading it raw left every word up to half a second late. The sung line's
 * translation sits small in the accent colour under it. Tapping opens the full lyrics; no
 * lyrics yet says so quietly in the same place, so the page never jumps.
 */
@Composable
private fun PosterWords(
    lyrics: LyricsUi, sung: () -> Long, playing: Boolean, speed: Float, translate: Boolean,
    onRetry: () -> Unit, modifier: Modifier,
    /** The sung words' size: the poster's 38 upright, smaller in the sideways pane. */
    fontSize: Float = 38f, centered: Boolean = false, cleanCenter: Boolean = false, tapLabel: String = "Show all lyrics", onShowAll: () -> Unit,
) {
    val ready = (lyrics as? LyricsUi.Ready)?.lyrics
    val timed = (ready as? com.volvasight.muvyn.data.Lyrics.Timed)?.lines
    val smooth = smoothPosition(sung, playing && timed != null, speed)
    // the line being sung, how far through its words, and the lines coming after it: changes
    // only when a word lights or the line turns, so the frame clock stops here
    val now by remember(timed, smooth) {
        derivedStateOf {
            val lines = timed ?: return@derivedStateOf null
            if (lines.isEmpty()) return@derivedStateOf null
            val sungNow = sungWords(lines, smooth.value) ?: return@derivedStateOf null
            Triple(
                sungNow.index,
                sungNow.words,
                lines.drop(sungNow.index + 1).map { it.text.trim() }.filter { it.isNotEmpty() }.take(4),
            )
        }
    }
    // the translation of every line, asked once when the poster shows timed lyrics and the
    // listener keeps translation on — the same asking the lyrics page does, no sooner
    val lineTexts = remember(timed) { timed?.map { it.text } }
    val translationState = remember(lineTexts, translate) { mutableStateOf<List<String>?>(null) }
    LaunchedEffect(lineTexts, translate) {
        translationState.value = if (translate && lineTexts != null) com.volvasight.muvyn.data.LyricsTranslate.translate(lineTexts) else null
    }
    val translation = now?.let { (i, _, _) -> translationState.value?.getOrNull(i) }?.takeIf { it.isNotBlank() }
    val ink = LocalContentColor.current
    val grey = ink.copy(alpha = .42f)
    val big = MaterialTheme.typography.headlineMedium.copy(
        fontSize = fontSize.sp, lineHeight = (fontSize * 46f / 38f).sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.5).sp,
    )
    Box(
        modifier.clip(RoundedCornerShape(8.dp))
            .clickable(role = Role.Button, onClickLabel = tapLabel, onClick = onShowAll)
            .semantics { contentDescription = tapLabel },
    ) {
        Column(Modifier.fillMaxSize(), verticalArrangement = if (cleanCenter) Arrangement.Center else Arrangement.Top, horizontalAlignment = if (centered) Alignment.CenterHorizontally else Alignment.Start) {
            when {
                now != null -> {
                    val (_, words, upcoming) = now!!
                    Text(
                        androidx.compose.ui.text.buildAnnotatedString {
                            words.forEachIndexed { i, (word, lit) ->
                                if (i > 0) append(" ")
                                withStyle(androidx.compose.ui.text.SpanStyle(color = lerp(grey, ink, lit))) { append(word) }
                            }
                        },
                        style = big, maxLines = 5, overflow = TextOverflow.Ellipsis,
                        textAlign = if (centered) androidx.compose.ui.text.style.TextAlign.Center else null,
                        modifier = if (centered) Modifier.fillMaxWidth() else Modifier,
                    )
                    if (translation != null) Text(
                        translation, Modifier.padding(top = 12.dp),
                        style = MaterialTheme.typography.bodyLarge.copy(fontSize = 15.sp, lineHeight = 21.sp, fontStyle = androidx.compose.ui.text.font.FontStyle.Italic),
                        color = MaterialTheme.colorScheme.primary, maxLines = 3, overflow = TextOverflow.Ellipsis,
                        textAlign = if (centered) androidx.compose.ui.text.style.TextAlign.Center else null,
                    )
                    // the lines still to come, dimmer the further off they are, filling the
                    // area under the sung line instead of leaving it empty
                    upcoming.forEachIndexed { n, text ->
                        Text(
                            text, Modifier.padding(top = if (n == 0 && translation == null) 14.dp else 10.dp),
                            style = big, color = ink.copy(alpha = listOf(.38f, .27f, .18f, .12f)[n]),
                            maxLines = 3, overflow = TextOverflow.Ellipsis,
                            textAlign = if (centered) androidx.compose.ui.text.style.TextAlign.Center else null,
                        )
                    }
                }
                ready is com.volvasight.muvyn.data.Lyrics.Plain -> {
                    val plain = ready.lines.map { it.trim() }.filter { it.isNotEmpty() }
                    plain.firstOrNull()?.let { Text(it, style = big, color = ink, maxLines = 5, overflow = TextOverflow.Ellipsis, textAlign = if (centered) androidx.compose.ui.text.style.TextAlign.Center else null) }
                    plain.drop(1).take(4).forEachIndexed { n, text ->
                        Text(
                            text, Modifier.padding(top = 10.dp), style = big,
                            color = ink.copy(alpha = listOf(.38f, .27f, .18f, .12f)[n]),
                            maxLines = 3, overflow = TextOverflow.Ellipsis,
                            textAlign = if (centered) androidx.compose.ui.text.style.TextAlign.Center else null,
                        )
                    }
                }
                lyrics == LyricsUi.Loading -> Text("Looking for lyrics…", style = MaterialTheme.typography.titleMedium, color = Faint)
                lyrics == LyricsUi.Failed -> Text(
                    "Couldn't load lyrics · Try again",
                    Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClickLabel = "Try again", onClick = onRetry),
                    style = MaterialTheme.typography.titleMedium, color = Faint,
                )
                else -> Text("Lyrics", style = MaterialTheme.typography.titleMedium, color = Faint)
            }
        }
    }
}
