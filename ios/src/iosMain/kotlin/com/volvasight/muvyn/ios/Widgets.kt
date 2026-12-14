package com.volvasight.muvyn.ios

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.volvasight.muvyn.data.source.Song
import com.volvasight.muvyn.data.source.artAt
import io.ktor.client.HttpClient
import io.ktor.client.engine.darwin.Darwin
import io.ktor.client.request.get
import io.ktor.client.statement.readRawBytes
import org.jetbrains.skia.Image as SkiaImage

internal val Http = HttpClient(Darwin)

private val covers = HashMap<String, ImageBitmap>()

/** A song's cover, fetched with the app's own client. shortcut: a plain in-memory map, emptied when it passes 150; upgrade to a disk cache if scrolling re-downloads too much. */
@Composable
fun Cover(song: Song, size: Dp, large: Boolean = false, modifier: Modifier = Modifier) {
    val url = song.thumbnailUrl?.let { artAt(it, large) }
    val bmp by produceState(url?.let { covers[it] }, url) {
        if (value == null && url != null) value = try {
            val img = SkiaImage.makeFromEncoded(Http.get(url).readRawBytes()).toComposeImageBitmap()
            if (covers.size > 150) covers.clear()
            covers[url] = img
            img
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { null }
    }
    val shape = RoundedCornerShape(if (large) 14.dp else 8.dp)
    Box(modifier.size(size).clip(shape).background(Palette.high)) {
        bmp?.let { Image(it, null, Modifier.size(size), contentScale = ContentScale.Crop) }
    }
}

enum class Glyph { Play, Pause, Next, Prev, Queue, Back }

/** The few icons the pages need, drawn here so no icon library comes along. */
@Composable
fun GlyphIcon(g: Glyph, size: Dp, tint: Color = Palette.ink) = Canvas(Modifier.size(size)) {
    val w = this.size.width; val h = this.size.height
    fun tri(x0: Float, x1: Float) = drawPath(Path().apply {
        moveTo(x0, h * 0.15f); lineTo(x1, h * 0.5f); lineTo(x0, h * 0.85f); close()
    }, tint)
    when (g) {
        Glyph.Play -> tri(w * 0.22f, w * 0.85f)
        Glyph.Pause -> { drawRect(tint, Offset(w * 0.2f, h * 0.15f), Size(w * 0.2f, h * 0.7f)); drawRect(tint, Offset(w * 0.6f, h * 0.15f), Size(w * 0.2f, h * 0.7f)) }
        Glyph.Next -> { tri(w * 0.1f, w * 0.72f); drawRect(tint, Offset(w * 0.76f, h * 0.15f), Size(w * 0.12f, h * 0.7f)) }
        Glyph.Prev -> { tri(w * 0.9f, w * 0.28f); drawRect(tint, Offset(w * 0.12f, h * 0.15f), Size(w * 0.12f, h * 0.7f)) }
        Glyph.Queue -> for (i in 0..2) drawRect(tint, Offset(w * 0.12f, h * (0.22f + i * 0.24f)), Size(w * 0.76f, h * 0.1f))
        Glyph.Back -> drawPath(Path().apply {
            moveTo(w * 0.65f, h * 0.15f); lineTo(w * 0.3f, h * 0.5f); lineTo(w * 0.65f, h * 0.85f)
        }, tint, style = androidx.compose.ui.graphics.drawscope.Stroke(width = w * 0.1f))
    }
}

fun mmss(ms: Long): String { val s = ms / 1000; return "${s / 60}:${(s % 60).toString().padStart(2, '0')}" }
