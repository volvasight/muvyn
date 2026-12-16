package com.volvasight.muvyn.ui.share

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.text.LineBreaker
import android.text.SpannableString
import android.text.Spanned
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.core.content.res.ResourcesCompat
import com.volvasight.muvyn.R
import com.volvasight.muvyn.ui.components.blurOf

/**
 * One frame of a shared lyric picture/video, drawn with the same ink and watermark as the share card: the picked
 * lines big in the middle, the song's name and artist at the bottom, MUVYN small at the top.
 *
 * [atMs] is the song moment being shown (whole-song ms): words already sung are lit, the word being sung takes
 * the accent, the rest stay dim. Null lights everything, for the still picture. [shownLines] holds back later
 * lines of untimed lyrics, which arrive one after another in the video; their space is kept so nothing jumps.
 */
fun drawLyricFrame(
    context: Context, width: Int, height: Int, bg: LyricShareBackground,
    cover: Bitmap?, tint: Color?, accent: Color,
    title: String, artist: String, lines: List<ShareLine>,
    atMs: Long? = null, shownLines: Int = lines.size,
): Bitmap {
    val w = width.toFloat(); val h = height.toFloat()
    val em = w / 20f
    val ink = when (bg) {
        LyricShareBackground.COVER_BLUR -> CardInk(Color(0xFF22262E), Color.Black, Color.White, Color.White.copy(alpha = .82f), Color.White)
        LyricShareBackground.ACCENT -> cardInk(CardBackground.ACCENT, tint, accent)
        LyricShareBackground.DARK -> cardInk(CardBackground.BLACK, tint, accent)
    }
    val out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val c = Canvas(out)
    when (bg) {
        LyricShareBackground.COVER_BLUR -> {
            if (cover != null) {
                val blurred = blurOf(cover, 48)
                val scale = maxOf(w / blurred.width, h / blurred.height)
                val dw = blurred.width * scale; val dh = blurred.height * scale
                c.drawBitmap(blurred, null, RectF((w - dw) / 2, (h - dh) / 2, (w + dw) / 2, (h + dh) / 2), Paint(Paint.FILTER_BITMAP_FLAG))
                if (blurred !== cover) blurred.recycle()
                c.drawRect(0f, 0f, w, h, Paint().apply {
                    shader = LinearGradient(0f, 0f, 0f, h, Color.Black.copy(alpha = .42f).toArgb(), Color.Black.copy(alpha = .74f).toArgb(), Shader.TileMode.CLAMP)
                })
            } else {
                val base = tint ?: ink.top
                c.drawRect(0f, 0f, w, h, Paint().apply {
                    shader = LinearGradient(0f, 0f, 0f, h, base.toArgb(), lerp(base, Color.Black, .55f).toArgb(), Shader.TileMode.CLAMP)
                })
            }
        }
        LyricShareBackground.ACCENT -> c.drawRect(0f, 0f, w, h, Paint().apply { color = ink.top.toArgb() })
        LyricShareBackground.DARK -> c.drawRect(0f, 0f, w, h, Paint().apply {
            shader = LinearGradient(0f, 0f, 0f, h, Color(0xFF14161A).toArgb(), Color(0xFF050506).toArgb(), Shader.TileMode.CLAMP)
        })
    }

    val font = ResourcesCompat.getFont(context, R.font.albertsans)
    fun paint(size: Float, color: Color, weight: Int = 700) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = font; textSize = size * em; this.color = color.toArgb(); letterSpacing = -.02f
        if (android.os.Build.VERSION.SDK_INT >= 26) fontVariationSettings = "'wght' $weight"
    }
    fun layout(text: CharSequence, p: TextPaint, widthPx: Float, maxLines: Int): StaticLayout {
        val natural = p.fontMetrics.let { it.descent - it.ascent }
        return StaticLayout.Builder.obtain(text, 0, text.length, p, widthPx.toInt().coerceAtLeast(1))
            .setMaxLines(maxLines).setEllipsize(TextUtils.TruncateAt.END).setIncludePad(false)
            .setLineSpacing(1.16f * p.textSize - natural, 1f)
            .setBreakStrategy(LineBreaker.BREAK_STRATEGY_BALANCED).build()
    }
    fun StaticLayout.drawAt(x: Float, y: Float) { c.save(); c.translate(x, y); draw(c); c.restore() }

    val side = 1.5f * em
    val inner = w - 2 * side
    val wmBottom = drawWatermark(c, font, em, side, 1.4f * em, ink)

    // the song's name at the bottom, with a small cover beside it when there is one
    val thumb = 2.3f * em
    val footerBottom = h - 1.4f * em
    val footerTop = footerBottom - thumb
    val textX = if (cover != null) side + thumb + .7f * em else side
    val name = layout(title, paint(.92f, ink.text), w - side - textX, 1)
    val who = layout(artist, paint(.8f, ink.soft, 400), w - side - textX, 1)
    val nameTop = footerBottom - (thumb + name.height + who.height) / 2
    name.drawAt(textX, nameTop)
    who.drawAt(textX, nameTop + name.height)
    if (cover != null) {
        val r = RectF(side, footerTop, side + thumb, footerBottom)
        c.save()
        c.clipPath(Path().apply { addRoundRect(r, .35f * em, .35f * em, Path.Direction.CW) })
        val s = minOf(cover.width, cover.height)
        val src = Rect((cover.width - s) / 2, (cover.height - s) / 2, (cover.width + s) / 2, (cover.height + s) / 2)
        c.drawBitmap(cover, src, r, Paint(Paint.FILTER_BITMAP_FLAG))
        c.restore()
    }

    // the words, centred in the space between the watermark and the song's name; smaller until they fit
    val roomTop = wmBottom + 1.2f * em
    val room = (footerTop - 1.2f * em - roomTop).coerceAtLeast(em)
    fun lineText(line: ShareLine, index: Int): CharSequence {
        if (line.words.isEmpty()) return line.text
        // the same joined words whether lit, dim or still held back, so the block never changes shape
        val joined = line.words.joinToString(" ") { it.text.trim() }
        if (index >= shownLines || atMs == null) return joined
        val span = SpannableString(joined)
        var at = 0
        for (word in line.words) {
            val text = word.text.trim()
            val light = wordLight(word, atMs)
            val colour = when {
                light >= 1f -> ink.text
                light > 0f && bg != LyricShareBackground.ACCENT -> accent
                light > 0f -> ink.text
                else -> ink.text.copy(alpha = .38f)
            }
            if (text.isNotEmpty()) {
                span.setSpan(ForegroundColorSpan(colour.toArgb()), at, at + text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                if (light > 0f && light < 1f && bg == LyricShareBackground.ACCENT) {
                    span.setSpan(BackgroundColorSpan(ink.text.copy(alpha = .25f).toArgb()), at, at + text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
            }
            at += text.length + 1
        }
        return span
    }
    var size = 1.62f
    while (true) {
        val p = paint(size, ink.text)
        val layouts = lines.mapIndexed { i, line -> layout(lineText(line, i), p, inner, 3) }
        val gap = .55f * em
        val block = layouts.sumOf { it.height } + gap * (layouts.size - 1).coerceAtLeast(0)
        val clipped = layouts.any { it.getEllipsisCount(it.lineCount - 1) > 0 }
        if ((block <= room && !clipped) || size < .72f) {
            var y = roomTop + (room - block).coerceAtLeast(0f) / 2
            layouts.forEachIndexed { i, l ->
                if (i < shownLines) l.drawAt(side, y)
                y += l.height + gap
            }
            break
        }
        size *= .92f
    }
    return out
}
