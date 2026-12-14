package com.volvasight.muvyn.ios

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import com.volvasight.muvyn.data.source.Song
import com.volvasight.muvyn.data.source.youtube.YouTubeSource
import com.volvasight.muvyn.player.SimpleQueue
import io.ktor.http.Url
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import platform.Foundation.NSLog

/** Everything the pages share. */
class Services(scope: CoroutineScope) {
    val source = YouTubeSource(Http)
    val queue = SimpleQueue { source.related(it) }
    val player = Player(source, queue, scope)

    init {
        bindLockScreen(player, scope)
        AudioSession.observeInterruptions(player)
    }

    fun addToQueue(song: Song, next: Boolean) {
        if (player.state.value.song == null) player.play(song, listOf(song)) else if (next) queue.playNext(song) else queue.add(song)
    }
}

/** A search asked for by the muvyn://search?q=… link (used by the test picture). */
internal var linkSearch by mutableStateOf<String?>(null)
internal var linkRun by mutableIntStateOf(0)

fun handleUrl(url: String) {
    val q = try { Url(url).parameters["q"] } catch (e: Exception) { null } ?: return
    linkSearch = q; linkRun++
}

private enum class Page { NowPlaying, Queue }

@Composable
fun App() = MuvynTheme {
    val scope = rememberCoroutineScope()
    val services = remember { Services(scope) }
    val state by services.player.state.collectAsState()
    var submitted by remember { mutableStateOf("") }
    var run by remember { mutableIntStateOf(0) }
    var pages by remember { mutableStateOf(listOf<Page>()) }
    // the test picture starts the app with `-search <words>`: the simulator asks before it opens a link, which would cover the page
    LaunchedEffect(Unit) {
        val a = platform.Foundation.NSProcessInfo.processInfo.arguments
        val at = a.indexOf("-search")
        if (at >= 0) (a.getOrNull(at + 1) as? String)?.let { submitted = it; run++ }
        // the CI play check starts the app with `-play <videoId>` and reads the position from the log
        val p = a.indexOf("-play")
        if (p >= 0) (a.getOrNull(p + 1) as? String)?.let { id ->
            val song = Song(id, id, "", 0, null)
            services.player.play(song, listOf(song))
            while (true) {
                delay(2_000)
                val s = services.player.state.value
                NSLog("muvyn play at ${s.positionMs} ms, playing ${s.playing}, error ${s.error}".replace("%", "%%"))
            }
        }
    }
    LaunchedEffect(linkRun) { linkSearch?.let { submitted = it; run++; pages = emptyList() } }
    Box(Modifier.fillMaxSize().background(Palette.bg).windowInsetsPadding(WindowInsets.safeDrawing)) {
        Column(Modifier.fillMaxSize()) {
            SearchPage(services, state, submitted, run, { submitted = it; run++ }, Modifier.weight(1f))
            MiniPlayer(state, services.player::toggle, { pages = listOf(Page.NowPlaying) })
        }
        when (pages.lastOrNull()) {
            Page.NowPlaying -> NowPlayingPage(services.player, state, { pages = pages.dropLast(1) }, { pages = pages + Page.Queue })
            Page.Queue -> QueuePage(services, { pages = pages.dropLast(1) })
            null -> {}
        }
        // a swipe from the left edge closes the page on top, as everywhere on iPhone
        if (pages.isNotEmpty()) Box(
            Modifier.align(Alignment.CenterStart).fillMaxHeight().width(24.dp).pointerInput(pages.size) {
                var total = 0f
                detectHorizontalDragGestures(onDragStart = { total = 0f }, onDragEnd = { if (total > 80f) pages = pages.dropLast(1) }) { _, d -> total += d }
            },
        )
    }
}
