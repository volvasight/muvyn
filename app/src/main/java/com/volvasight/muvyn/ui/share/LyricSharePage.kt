@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.volvasight.muvyn.ui.share

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.statusBarsIgnoringVisibility
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.volvasight.muvyn.data.LocalMusic
import com.volvasight.muvyn.data.Lyrics
import com.volvasight.muvyn.data.lyricLineEndMs
import com.volvasight.muvyn.data.source.Song
import com.volvasight.muvyn.data.source.isLocal
import com.volvasight.muvyn.data.source.isRadio
import com.volvasight.muvyn.ui.Icons
import com.volvasight.muvyn.ui.components.LocalImageClient
import com.volvasight.muvyn.ui.components.Pill
import com.volvasight.muvyn.ui.components.coverBitmap
import com.volvasight.muvyn.ui.components.tintOf
import com.volvasight.muvyn.ui.settings.Segments
import com.volvasight.muvyn.ui.theme.LocalAccent
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The lines offered for sharing, blank ones left out, times moved by the listener's lyrics shift. */
internal fun shareLinesOf(lyrics: Lyrics, shift: Int): List<ShareLine> = when (lyrics) {
    is Lyrics.Plain -> lyrics.lines.filter { it.isNotBlank() }.map { ShareLine(it.trim(), null, null) }
    is Lyrics.Timed -> lyrics.lines.mapIndexedNotNull { i, line ->
        if (line.text.isBlank()) null else {
            val start = (line.atMs - shift).coerceAtLeast(0)
            val end = (lyricLineEndMs(lyrics.lines, i) - shift).coerceAtLeast(start + 500)
            val words = if (line.words.isNotEmpty() && line.words.joinToString("") { it.text }.trim() == line.text) {
                line.words.mapNotNull { w ->
                    w.text.trim().takeIf { it.isNotEmpty() }?.let {
                        ShareWord(it, (w.startMs - shift).coerceAtLeast(0), (w.endMs - shift).coerceAtLeast(0))
                    }
                }
            } else emptyList()
            ShareLine(line.text, start, end, words.ifEmpty { spreadWords(line.text, start, end) })
        }
    }
}

/** Whether the video can carry sound, and why not when it can't. */
private sealed interface Sound {
    data object Checking : Sound
    data class Ready(val segment: AudioSegment) : Sound
    data object NotDownloaded : Sound
    data object Untimed : Sound
}

/**
 * Share lyrics: pick 1–10 lines in a row, a background and a shape, then save or share a picture — or a video
 * where the words light up as they are sung. The picked lines decide the video's length (first line's start
 * to a breath after the last, at most a minute); the 15/20/30 s presets are only a quick way to pick about
 * that much song, and picking lines by hand switches the preset off ("Auto") so the span rules. The page
 * always says the real length before anything renders.
 *
 * The video carries sound only from a file already on the phone (downloaded or local). A streaming song is
 * never fetched quietly: the page says so up front and offers one plainly-labelled tap that downloads the
 * song first (through the app's usual save, so it stays in Saved) and then makes the video with sound;
 * sharing silent stays possible below it. Rendering runs in the background with progress and a cancel, and
 * never touches playback.
 *
 * [sungMs] is where the song is now (whole-song ms) to start from the line being sung;
 * [savedAudioPath] looks up a downloaded song's file, null when it isn't downloaded;
 * [downloadSong] saves the song like the app's own download button and returns its file, reporting 0..1
 * progress — only ever called from that labelled tap. [art] is the Now playing layout in use, so the
 * picture/video shows the player the same way — vinyl deck with its turning label and tonearm, poster hero,
 * or plain cover.
 */
@Composable
fun LyricSharePage(
    song: Song, lyrics: Lyrics, shift: Int, sungMs: Long,
    savedAudioPath: suspend (String) -> String?,
    art: com.volvasight.muvyn.data.NowPlayingArt = com.volvasight.muvyn.data.NowPlayingArt.Cover,
    downloadSong: suspend (Song, (Float) -> Unit) -> String? = { _, _ -> null },
    onBack: () -> Unit,
) {
    val playerArt = when (art) {
        com.volvasight.muvyn.data.NowPlayingArt.Cover -> SharePlayerArt.Cover
        com.volvasight.muvyn.data.NowPlayingArt.Vinyl -> SharePlayerArt.Vinyl
        com.volvasight.muvyn.data.NowPlayingArt.Poster -> SharePlayerArt.Poster
    }
    // where the tonearm's needle sits at a song moment; unknown length parks it at the outer groove
    val songMs = song.durationSec * 1000L
    fun armAt(atMs: Long): Float = if (songMs > 0) (atMs.toFloat() / songMs).coerceIn(0f, 1f) else 0f
    val context = LocalContext.current
    val client = LocalImageClient.current
    val accent = LocalAccent.current.dark
    val scope = rememberCoroutineScope()
    val lines = remember(lyrics, shift) { shareLinesOf(lyrics, shift) }
    val timed = lines.firstOrNull()?.startMs != null

    var video by remember { mutableStateOf(false) }
    var ratio by remember { mutableStateOf(LyricShareRatio.STORY) }
    var bg by remember { mutableStateOf(LyricShareBackground.COVER_BLUR) }
    var picked by remember(lines) {
        val at = if (timed) lines.indexOfLast { (it.startMs ?: 0) <= sungMs }.coerceAtLeast(0) else 0
        mutableStateOf(if (lines.isEmpty()) 0..0 else at..at)
    }
    // the length preset in force, 15 s until told otherwise; null is "Auto" — the picked lines alone decide.
    // A preset only re-picks lines (see selectionForPreset); it never cuts a line or stretches the video
    var presetMs by remember { mutableStateOf<Long?>(VIDEO_PRESET_MS.first()) }
    fun applyPreset(ms: Long) {
        presetMs = ms
        if (lines.isNotEmpty()) picked = selectionForPreset(lines, picked, ms)
    }
    val chosen = remember(lines, picked) { lines.subList(picked.first, minOf(picked.last + 1, lines.size)) }
    val window = remember(chosen, songMs) { videoWindow(chosen, songMs.takeIf { it > 0 }) }

    val coverArt by produceState<Pair<Bitmap?, androidx.compose.ui.graphics.Color?>?>(null, song.id) {
        value = withContext(Dispatchers.Default) {
            val cover = coverBitmap(client, song.thumbnailUrl, song.localThumbPath, context.contentResolver)
            cover to cover?.let(::tintOf)
        }
    }
    val sound by produceState<Sound>(Sound.Checking, song.id, timed) {
        value = when {
            !timed -> Sound.Untimed
            song.isLocal -> LocalMusic.uriOf(song.id)?.let { Sound.Ready(AudioSegment.FromUri(it)) } ?: Sound.NotDownloaded
            else -> {
                val path = runCatching { savedAudioPath(song.id) }.getOrNull()
                if (path != null && File(path).isFile) Sound.Ready(AudioSegment.FromFile(path)) else Sound.NotDownloaded
            }
        }
    }
    // the file the download-first tap brought in, once it has: from then on the video has its sound
    var downloadedPath by remember(song.id) { mutableStateOf<String?>(null) }
    val effectiveSound = downloadedPath?.takeIf { timed }?.let { Sound.Ready(AudioSegment.FromFile(it)) } ?: sound

    // a half-size frame as the preview; for a video, the moment half-way through
    val preview by produceState<Bitmap?>(null, coverArt, ratio, bg, chosen, video, accent, playerArt) {
        val (cover, tint) = coverArt ?: return@produceState
        if (chosen.isEmpty()) return@produceState
        value = withContext(Dispatchers.Default) {
            val atMs = if (video && window.timed) window.startMs + window.durationMs / 2 else null
            val shown = if (video && !window.timed) plainLinesShown(chosen.size, window.durationMs / 2, window.durationMs) else chosen.size
            drawLyricFrame(
                context, ratio.pictureW / 2, ratio.pictureH / 2, bg, cover, tint, accent,
                song.title, song.artist, chosen, atMs, shown,
                art = playerArt,
                labelAngleDeg = if (video) shareLabelAngleDeg(window.durationMs / 2) else 0f,
                armProgress = armAt(if (window.timed) window.startMs + if (video) window.durationMs / 2 else 0 else sungMs),
                heroZoom = if (video) shareHeroZoom(window.durationMs / 2, window.durationMs) else 1f,
            )
        }
    }

    var job by remember { mutableStateOf<Job?>(null) }
    var progress by remember { mutableFloatStateOf(0f) }
    var message by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val busy = job != null
    BackHandler { if (busy) job?.cancel() else onBack() }

    // one render, from a snapshot of the page as it stood when the tap landed, so changing the pick while
    // a download or render runs cannot move the goalposts under it. [progressFrom] is where its progress
    // starts on the bar (after a download, the bar is already part-way)
    suspend fun doMake(
        share: Boolean, segment: AudioSegment?, progressFrom: Float,
        asVideo: Boolean, pickedRatio: LyricShareRatio, pickedBg: LyricShareBackground,
        pickedLines: List<ShareLine>, pickedWindow: VideoWindow,
    ) {
        try {
            val (cover, tint) = coverArt ?: (null to null)
            val dir = File(context.cacheDir, "shares").apply { mkdirs() }
            val stamp = System.currentTimeMillis()
            var file: File
            var withSound = false
            var madeVideo = asVideo
            var videoError: String? = null
            suspend fun makePicture(): File {
                val picture = File(dir, "muvyn-lyrics-$stamp.png")
                withContext(Dispatchers.Default) {
                    val bitmap = drawLyricFrame(
                        context, pickedRatio.pictureW, pickedRatio.pictureH, pickedBg, cover, tint, accent,
                        song.title, song.artist, pickedLines,
                        art = playerArt,
                        armProgress = armAt(if (pickedWindow.timed) pickedWindow.startMs else sungMs),
                    )
                    picture.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
                    bitmap.recycle()
                }
                progress = 1f
                return picture
            }
            if (!asVideo) {
                file = makePicture()
            } else {
                file = File(dir, "muvyn-lyrics-$stamp.mp4")
                // one frame kept at a time: redrawn only when the lit word or shown line changes
                var lastKey = -1
                var lastFrame: Bitmap? = null
                try {
                    withSound = withContext(Dispatchers.Default) {
                        renderLyricVideo(
                            context, file, pickedRatio, pickedWindow.durationMs,
                            segment, pickedWindow.startMs,
                            frameAt = { elapsed ->
                                val atMs = pickedWindow.startMs + elapsed
                                val shown = if (pickedWindow.timed) pickedLines.size
                                    else plainLinesShown(pickedLines.size, elapsed, pickedWindow.durationMs)
                                // redrawn when a word lights, a line arrives, or the player has moved
                                // a tenth of a second's worth (label turn, needle, hero push-in)
                                val key = (if (pickedWindow.timed) {
                                    pickedLines.sumOf { line ->
                                        line.words.count { it.startMs <= atMs } + line.words.count { it.endMs <= atMs }
                                    }
                                } else shown) * 1000 + (elapsed / 100).toInt()
                                val kept = lastFrame
                                if (kept != null && key == lastKey) kept else {
                                    val frame = drawLyricFrame(
                                        context, pickedRatio.videoW, pickedRatio.videoH, pickedBg, cover, tint, accent,
                                        song.title, song.artist, pickedLines,
                                        if (pickedWindow.timed) atMs else null, shown,
                                        art = playerArt,
                                        labelAngleDeg = shareLabelAngleDeg(elapsed),
                                        armProgress = armAt(if (pickedWindow.timed) atMs else sungMs + elapsed),
                                        heroZoom = shareHeroZoom(elapsed, pickedWindow.durationMs),
                                    )
                                    lastFrame = frame; lastKey = key
                                    kept?.recycle()
                                    frame
                                }
                            },
                            onProgress = { progress = progressFrom + it * (1f - progressFrom) },
                        )
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // every encoder try on this phone failed: say so plainly, and still leave a share —
                    // the picture — instead of nothing
                    videoError = e.message
                    madeVideo = false
                    file = makePicture()
                } finally { lastFrame?.recycle() }
            }
            val galleryUri = saveLyricShareToGallery(context, file, madeVideo)
            message = when {
                videoError != null ->
                    "Couldn't make the video on this phone" +
                        (videoError?.takeIf { it.isNotBlank() }?.let { " — ${it.take(160)}" } ?: "") +
                        ". Saved a picture to Pictures/MUVYN instead."
                galleryUri == null ->
                    "Made it, but it couldn't be saved to the gallery." +
                        if (share) " Sharing the temporary copy." else ""
                madeVideo && segment != null && !withSound ->
                    "Saved to Movies/MUVYN, without sound — the song file couldn't be read."
                madeVideo -> "Saved to Movies/MUVYN"
                else -> "Saved to Pictures/MUVYN"
            }
            if (share) shareLyricFile(context, galleryUri ?: lyricShareFileUri(context, file), madeVideo)
        } catch (e: CancellationException) {
            message = "Cancelled — nothing was saved."
        } catch (e: Exception) {
            error = "Couldn't make it. ${e.message ?: "Try again."}"
        }
    }

    fun make(share: Boolean) {
        if (busy || chosen.isEmpty() || coverArt == null) return
        message = null; error = null; progress = 0f
        val segment = (effectiveSound as? Sound.Ready)?.segment
        val asVideo = video
        val pickedRatio = ratio; val pickedBg = bg; val pickedLines = chosen; val pickedWindow = window
        job = scope.launch {
            try {
                doMake(share, segment, 0f, asVideo, pickedRatio, pickedBg, pickedLines, pickedWindow)
            } finally {
                job = null
            }
        }
    }

    // the one labelled tap for a streaming song: download it first (the app's usual save, so it stays in
    // Saved and the next share needs no download), then make and share the video with its sound. Nothing
    // is fetched before this tap, and the silent share below stays available either way
    fun downloadThenShare() {
        if (busy || chosen.isEmpty() || coverArt == null) return
        message = "Downloading the song first — it stays in Saved, so the next share already has its sound."
        error = null; progress = 0f
        val pickedRatio = ratio; val pickedBg = bg; val pickedLines = chosen; val pickedWindow = window
        job = scope.launch {
            try {
                val path = downloadSong(song) { progress = it * .4f }
                if (path == null || !File(path).isFile) {
                    message = null
                    error = "Couldn't download the song. Check your connection and try again, " +
                        "or share the video without sound below."
                    return@launch
                }
                downloadedPath = path
                message = null; progress = .4f
                doMake(
                    share = true, segment = AudioSegment.FromFile(path), progressFrom = .4f,
                    asVideo = true, pickedRatio, pickedBg, pickedLines, pickedWindow,
                )
            } catch (e: CancellationException) {
                message = "Cancelled — nothing was saved."
            } catch (e: Exception) {
                message = null
                error = "Couldn't download the song. ${e.message ?: "Check your connection and try again."}"
            } finally {
                job = null
            }
        }
    }

    val listState = rememberLazyListState()
    LaunchedEffect(lines) { if (picked.first > 0) listState.scrollToItem(picked.first) }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.windowInsetsPadding(WindowInsets.statusBarsIgnoringVisibility).navigationBarsPadding()) {
            Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 8.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
                IconButton(onBack, Modifier.size(48.dp)) { Icon(Icons.Back, "Back") }
                Text("Share lyrics", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            }
            Column(Modifier.padding(horizontal = 20.dp)) {
                Box(Modifier.fillMaxWidth().height(230.dp), Alignment.Center) {
                    val img = preview
                    if (img != null) Image(
                        img.asImageBitmap(), "Preview",
                        Modifier.fillMaxHeight().aspectRatio(ratio.pictureW.toFloat() / ratio.pictureH).clip(RoundedCornerShape(12.dp)),
                        contentScale = ContentScale.Fit,
                    ) else Box(
                        Modifier.fillMaxHeight().aspectRatio(ratio.pictureW.toFloat() / ratio.pictureH)
                            .clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh),
                    )
                }
                Row(Modifier.fillMaxWidth().padding(top = 12.dp), Arrangement.spacedBy(10.dp)) {
                    Segments(listOf("Picture", "Video"), if (video) 1 else 0, Modifier.weight(1.2f), fill = true) {
                        val toVideo = it == 1
                        // arriving at the video, the preset in force picks its lines at once, so the
                        // length below is already the real one; a hand-picked block (Auto) is left alone
                        if (toVideo && !video) presetMs?.let(::applyPreset)
                        video = toVideo
                    }
                    Segments(LyricShareRatio.entries.map { it.label }, ratio.ordinal, Modifier.weight(1.5f), fill = true) {
                        ratio = LyricShareRatio.entries[it]
                    }
                }
                Row(Modifier.fillMaxWidth().padding(top = 10.dp), Arrangement.spacedBy(10.dp)) {
                    // as in Make a picture: the Cover layout's swatch is the player's gradient
                    val coverGradient = remember(coverArt) {
                        com.volvasight.muvyn.ui.nowplaying.coverGradientColors(coverArt?.first)
                    }
                    LyricShareBackground.entries.forEach { b ->
                        val ink = when (b) {
                            LyricShareBackground.COVER_BLUR -> cardInk(CardBackground.COVER, coverArt?.second, accent)
                            LyricShareBackground.ACCENT -> cardInk(CardBackground.ACCENT, coverArt?.second, accent)
                            LyricShareBackground.DARK -> cardInk(CardBackground.BLACK, coverArt?.second, accent)
                        }
                        val swatch = if (b == LyricShareBackground.COVER_BLUR && playerArt == SharePlayerArt.Cover)
                            listOf(coverGradient.top, coverGradient.mid, coverGradient.bottom) else listOf(ink.top, ink.bottom)
                        val on = b == bg
                        Column(
                            Modifier.weight(1f).clickable(role = Role.RadioButton) { bg = b }
                                .semantics { contentDescription = b.label },
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Box(
                                Modifier.fillMaxWidth().height(34.dp)
                                    .border(2.dp, if (on) MaterialTheme.colorScheme.primary else androidx.compose.ui.graphics.Color.Transparent, RoundedCornerShape(10.dp))
                                    .padding(if (on) 3.dp else 0.dp).clip(RoundedCornerShape(if (on) 7.dp else 10.dp))
                                    .background(Brush.verticalGradient(swatch)),
                            )
                            Text(
                                b.label, Modifier.padding(top = 4.dp), style = MaterialTheme.typography.labelMedium,
                                color = if (on) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                Text(
                    "Tap lines to pick 1–10 in a row. Tap next to them to add one, tap an end to drop it." +
                        if (video) " The video runs for the picked lines, start to end." else "",
                    Modifier.padding(top = 12.dp, bottom = 4.dp),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            LazyColumn(
                Modifier.weight(1f).fillMaxWidth(), state = listState,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
            ) {
                itemsIndexed(lines) { i, line ->
                    val on = i in picked
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                            .background(if (on) MaterialTheme.colorScheme.primary.copy(alpha = .14f) else androidx.compose.ui.graphics.Color.Transparent)
                            // picking by hand takes over from any preset: the lines' span alone decides
                            .clickable(role = Role.Checkbox) {
                                picked = nextSelection(picked, i, lines.size)
                                presetMs = null
                            }
                            .semantics { contentDescription = "Line ${i + 1}: ${line.text}" }
                            .padding(horizontal = 14.dp, vertical = 11.dp),
                        Arrangement.spacedBy(10.dp), Alignment.CenterVertically,
                    ) {
                        Box(
                            Modifier.size(24.dp).clip(CircleShape)
                                .background(if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHigh),
                            Alignment.Center,
                        ) {
                            Text(
                                if (on) "${i - picked.first + 1}" else "",
                                style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onPrimary,
                            )
                        }
                        Text(
                            line.text, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium,
                            color = if (on) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        line.startMs?.let {
                            Text(
                                "%d:%02d".format(it / 60_000, it / 1000 % 60),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
            Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 16.dp)) {
                if (video) {
                    // quick lengths: tapping one re-picks lines to about that much song; Auto hands the
                    // length back to the lines picked by hand. Either way the text under it is the real
                    // length of the picked span, shown before anything renders
                    Segments(
                        VIDEO_PRESET_MS.map { "${it / 1000} s" } + "Auto",
                        presetMs?.let { VIDEO_PRESET_MS.indexOf(it) }?.takeIf { it >= 0 } ?: VIDEO_PRESET_MS.size,
                        Modifier.fillMaxWidth().padding(bottom = 10.dp), fill = true,
                    ) { at ->
                        if (at < VIDEO_PRESET_MS.size) applyPreset(VIDEO_PRESET_MS[at]) else presetMs = null
                    }
                    val head = "Video · ${videoLengthLabel(window.durationMs)} · " +
                        "${chosen.size} ${if (chosen.size == 1) "line" else "lines"}"
                    val cutNote = when {
                        window.trimmed ->
                            " Only the first ${MAX_VIDEO_MS / 1000} seconds fit — the last picked lines " +
                                "won't be sung in it. Pick fewer lines for the whole pick."
                        window.cutBySongEnd -> " It ends where the song ends."
                        else -> ""
                    }
                    Text(
                        when (effectiveSound) {
                            Sound.Checking -> head + cutNote
                            is Sound.Ready ->
                                "$head · with the song's sound, cut from the file on your phone." + cutNote
                            Sound.NotDownloaded ->
                                "$head · no sound yet: this song isn't downloaded, and streaming audio " +
                                    "isn't fetched quietly. Download it first for the music in the video, " +
                                    "or share it silent below." + cutNote
                            Sound.Untimed ->
                                "$head · no sound: these lyrics have no timing, so the lines appear " +
                                    "one after another." + cutNote
                        },
                        Modifier.padding(bottom = 10.dp),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    // the download is offered, never done quietly: one labelled tap downloads the song
                    // (it stays in Saved) and then shares the video with sound
                    if (!busy && effectiveSound == Sound.NotDownloaded && !song.isLocal && !song.isRadio) {
                        Pill(
                            null, "Download first, then share with sound",
                            MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.onPrimaryContainer,
                            { downloadThenShare() },
                            Modifier.fillMaxWidth().padding(bottom = 10.dp)
                                .alpha(if (chosen.isEmpty() || coverArt == null) .5f else 1f),
                        )
                    }
                }
                message?.let {
                    Text(it, Modifier.padding(bottom = 10.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                error?.let {
                    Text(it, Modifier.padding(bottom = 10.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
                if (busy) {
                    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                        LinearProgressIndicator(progress = { progress }, Modifier.weight(1f))
                        Text("${(progress * 100).toInt()}%", style = MaterialTheme.typography.labelLarge)
                        TextButton({ job?.cancel() }) { Text("Cancel") }
                    }
                } else Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp)) {
                    Pill(
                        null, "Save to gallery", MaterialTheme.colorScheme.surfaceContainerHigh, MaterialTheme.colorScheme.onSurface,
                        { make(share = false) }, Modifier.weight(1f).alpha(if (chosen.isEmpty() || coverArt == null) .5f else 1f),
                    )
                    Pill(
                        Icons.Share, if (video) "Share video" else "Share picture",
                        MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.onPrimary,
                        { make(share = true) }, Modifier.weight(1f).alpha(if (chosen.isEmpty() || coverArt == null) .5f else 1f),
                    )
                }
            }
        }
    }
}
