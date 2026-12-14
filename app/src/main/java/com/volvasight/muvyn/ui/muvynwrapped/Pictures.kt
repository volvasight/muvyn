package com.volvasight.muvyn.ui.muvynwrapped

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.core.content.res.ResourcesCompat
import com.volvasight.muvyn.MusicApp
import com.volvasight.muvyn.R
import com.volvasight.muvyn.data.db.SongEntity
import com.volvasight.muvyn.data.muvynwrapped.CardId
import com.volvasight.muvyn.ui.components.loadCover
import com.volvasight.muvyn.data.ThemeMode
import com.volvasight.muvyn.ui.share.CardInk
import com.volvasight.muvyn.ui.theme.MusicTheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.volvasight.muvyn.ui.share.drawWatermark
import com.volvasight.muvyn.ui.theme.Accent
import com.volvasight.muvyn.ui.theme.AccentChoice
import com.volvasight.muvyn.ui.theme.accentFor
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.android.awaitFrame
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.TimeUnit

private const val WIDTH = 1080
private const val HEIGHT = 1920
private const val EM = WIDTH / 20f

/** Above the page's words, where the watermark goes; on screen the progress bar sits there. Its bottom is about 47 dp down. */
internal val WatermarkBand = 52.dp

/**
 * [id] as a 1080 x 1920 picture: the page itself, still and in its end state, in the app's theme with the user's accent, and the
 * MUVYN watermark drawn over it afterwards. Gives up with an exception when the picture is not done within 10 s.
 * Nothing here keeps the picture: the caller recycles it.
 */
suspend fun captureStoryCard(activity: Activity, id: CardId, state: MuvynWrappedState): Bitmap {
    val c = (activity.application as MusicApp).container
    val accent = accentFor(AccentChoice.of(c.settings.accent.value), c.settings.accentColor.value, activity)
    // a cut-off for this path only; the shared client has none, and the player streams covers through it
    val client = c.imageClient.newBuilder().callTimeout(5, TimeUnit.SECONDS).build()
    return captureStoryCard(activity, id, state, accent, mode = c.settings.theme.value, black = c.settings.pureBlack.value) {
        loadCover(client, it.thumbnailUrl, it.thumbPath, activity.contentResolver)
    }
}

/** [limitMs] is the whole budget; the cover gets half of it. */
internal suspend fun captureStoryCard(
    activity: Activity, id: CardId, state: MuvynWrappedState, accent: Accent, limitMs: Long = 10_000,
    mode: ThemeMode = ThemeMode.DARK, black: Boolean = false, cover: suspend (SongEntity) -> Unit,
): Bitmap = withContext(Dispatchers.Main) { withTimeout(limitMs) {
    // the cover goes into memory first so the page shows it (or its colours) at once; one that doesn't come in time leaves
    // the placeholder. Its own scope: a download stuck in a blocking call is left behind (it only fills the cache if it ever ends).
    val song = state.stats.topSong?.song
    if ((id == CardId.TOP_SONG || id == CardId.TYPE) && song != null) {
        val load = CoroutineScope(Dispatchers.IO).async { cover(song) }
        withTimeoutOrNull(limitMs / 2) { load.await() }
    }

    val drawn = CompletableDeferred<GraphicsLayer>()
    val chrome = StoryChrome()
    val view = ComposeView(activity).apply {
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        setContent {
            // fontScale 1: the picture is the same whatever the phone's text size
            CompositionLocalProvider(LocalDensity provides Density(WIDTH / 360f, 1f)) {
                MusicTheme(mode, accent, black) {
                    val layer = rememberGraphicsLayer()
                    CompositionLocalProvider(LocalChrome provides chrome, LocalPageInsets provides PageInsets(WatermarkBand + 12.dp, 28.dp)) {
                        Box(Modifier.size(360.dp, 640.dp).drawWithContent { layer.record { this@drawWithContent.drawContent() }; drawLayer(layer); drawn.complete(layer) }) {
                            StoryTheme { StoryCard(id, state, still = true) }
                        }
                    }
                }
            }
        }
    }
    val decor = activity.window.decorView as ViewGroup
    // behind the app's own views: covered, yet drawn every frame like any child. One moved off screen would not be drawn.
    decor.addView(view, 0, FrameLayout.LayoutParams(WIDTH, HEIGHT))
    try {
        val shot = drawn.await().also { awaitFrame(); awaitFrame() }.toImageBitmap().asAndroidBitmap()
        // on a phone the shot is a hardware bitmap, which can't be drawn on
        val out = try { shot.copy(Bitmap.Config.ARGB_8888, true) } finally { shot.recycle() }
            ?: throw IllegalStateException("Not enough memory for the picture")
        try {
            // the page's own ink, so the mark reads on the cream and light pages too
            val ink = chrome.ink[id] ?: Color.White
            val bars = accent.forTheme(ink.luminance() > .5f)
            drawWatermark(Canvas(out), ResourcesCompat.getFont(activity, R.font.albertsans), EM, 1.6f * EM, 1.7f * EM, CardInk(ink, ink, ink, ink, bars))
        } catch (e: Exception) {
            out.recycle()
            throw IllegalStateException("Couldn't draw the watermark", e)
        }
        out
    } finally {
        decor.removeView(view)
    }
} }
