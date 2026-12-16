package com.volvasight.muvyn.ui.share

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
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
 * One frame of a shared lyric picture/video, drawn with the same ink and watermark as the share card: the
 * vinyl across the top with the cover as its label, the picked lines big under it, the song's name and artist
 * centred along the bottom, MUVYN small at the top. The preview, the picture and the video all come through
 * here and [lyricShareLayout], so the disc is in every shape and every frame.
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
                    shader = LinearGradient(0f, 0f, 0f, h, Color.Black.copy(alpha = .48f).toArgb(), Color.Black.copy(alpha = .80f).toArgb(), Shader.TileMode.CLAMP)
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
    fun layout(text: CharSequence, p: TextPaint, widthPx: Float, maxLines: Int, align: android.text.Layout.Alignment = android.text.Layout.Alignment.ALIGN_CENTER): StaticLayout {
        val natural = p.fontMetrics.let { it.descent - it.ascent }
        return StaticLayout.Builder.obtain(text, 0, text.length, p, widthPx.toInt().coerceAtLeast(1))
            .setAlignment(align)
            .setMaxLines(maxLines).setEllipsize(TextUtils.TruncateAt.END).setIncludePad(false)
            .setLineSpacing(1.16f * p.textSize - natural, 1f)
            .setBreakStrategy(LineBreaker.BREAK_STRATEGY_BALANCED).build()
    }
    fun StaticLayout.drawAt(x: Float, y: Float) { c.save(); c.translate(x, y); draw(c); c.restore() }

    // one layout for the preview, the picture and every video frame: watermark small at the top, the vinyl
    // under it, the words big below the disc, the song's name and artist centred along the bottom
    val place = lyricShareLayout(width, height, lines.size)
    val side = place.sideMargin
    val inner = place.lyricBand.width
    // the disc first, so the watermark stays readable where the disc's edge passes behind it
    drawShareVinyl(c, place, cover, tint, accent, em)
    drawWatermark(c, font, em, side, place.watermark.top, ink)

    val name = layout(title, paint(place.titleEm, ink.text), place.footerText.width, 1)
    val who = layout(artist, paint(place.artistEm, ink.soft, 400), place.footerText.width, 1)
    val nameTop = place.footer.centerY - (name.height + who.height) / 2
    name.drawAt(place.footerText.left, nameTop)
    who.drawAt(place.footerText.left, nameTop + name.height)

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
    var size = place.lyricTextEm
    while (true) {
        val p = paint(size, ink.text)
        val layouts = lines.mapIndexed { i, line -> layout(lineText(line, i), p, inner, 3) }
        val gap = .55f * em
        val block = layouts.sumOf { it.height } + gap * (layouts.size - 1).coerceAtLeast(0)
        val clipped = layouts.any { it.getEllipsisCount(it.lineCount - 1) > 0 }
        if ((block <= place.lyricBand.height && !clipped) || size < .8f) {
            var y = place.lyricBand.centerY - block / 2
            // a short accent tick over the words, when the block leaves room for it under the disc
            val tickY = y - .85f * em
            if (tickY > place.vinyl.bottom + .25f * em) {
                val tick = if (bg == LyricShareBackground.ACCENT) ink.text else accent
                c.drawRoundRect(
                    w / 2 - .85f * em, tickY, w / 2 + .85f * em, tickY + .17f * em, .085f * em, .085f * em,
                    Paint(Paint.ANTI_ALIAS_FLAG).apply { color = tick.toArgb() },
                )
            }
            layouts.forEachIndexed { i, l ->
                if (i < shownLines) l.drawAt(place.lyricBand.left, y)
                y += l.height + gap
            }
            break
        }
        size *= .92f
    }
    return out
}

/** MUVYN's lime, the same hairline Now playing's vinyl wears. */
private val ShareLime = Color(0xFFC6FF3D)

/**
 * The poster's vinyl, drawn the way Now playing's is: a black grooved disc with song bands, a diagonal sheen
 * and a lime hairline inside the rim, the cover as its label (47% of the diameter) under a lime ring, and the
 * spindle hole in the middle. With no cover to show, the label is the cover colour or the accent, deepened.
 */
private fun drawShareVinyl(c: Canvas, place: LyricShareLayout, cover: Bitmap?, tint: Color?, accent: Color, em: Float) {
    val cx = place.vinyl.centerX; val cy = place.vinyl.centerY; val r = place.vinyl.width / 2
    val labelR = place.vinylLabel.width / 2
    fun fill(color: Color) = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color.toArgb() }
    fun ring(color: Color, width: Float) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = width; this.color = color.toArgb()
    }
    // a soft shadow under the disc, layered so its edge dissolves into the background
    for (i in 3 downTo 1) {
        c.drawCircle(cx, cy + r * .018f * i, r * (1f + .012f * i), fill(Color.Black.copy(alpha = .12f)))
    }
    // the disc itself, lit from the top left and falling to near-black at the rim
    c.drawCircle(cx, cy, r, Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = RadialGradient(
            cx - .35f * r, cy - .35f * r, 1.45f * r,
            intArrayOf(Color(0xFF2E333B).toArgb(), Color(0xFF16181D).toArgb(), Color(0xFF060607).toArgb()),
            null, Shader.TileMode.CLAMP,
        )
    })
    // the grooves outside the label: fine rings, their light coming and going around the record
    for (i in 0..50) {
        val light = .04f + .05f * kotlin.math.abs(kotlin.math.sin(i * 1.7f))
        val colour = if (i % 2 == 0) Color.White.copy(alpha = light) else Color.Black.copy(alpha = light + .06f)
        c.drawCircle(cx, cy, r * (.515f + i * .0086f), ring(colour, maxOf(1f, r * .0035f)))
    }
    // the wider bands between songs, with a hairline of light on their outer edge
    for (band in listOf(.62f, .75f, .87f)) {
        c.drawCircle(cx, cy, r * band, ring(Color.Black.copy(alpha = .38f), r * .022f))
        c.drawCircle(cx, cy, r * (band + .013f), ring(Color.White.copy(alpha = .07f), maxOf(1f, r * .003f)))
    }
    // a diagonal sheen across the grooves, clipped to the disc
    c.save()
    c.clipPath(Path().apply { addCircle(cx, cy, r, Path.Direction.CW) })
    c.drawRect(cx - r, cy - r, cx + r, cy + r, Paint().apply {
        shader = LinearGradient(
            cx - r, cy - r, cx + r, cy + r,
            intArrayOf(
                Color.Transparent.toArgb(), Color.White.copy(alpha = .10f).toArgb(), Color.Transparent.toArgb(),
                Color.White.copy(alpha = .05f).toArgb(), Color.Transparent.toArgb(),
            ),
            null, Shader.TileMode.CLAMP,
        )
    })
    c.restore()
    // the rim and the lime hairline just inside it
    c.drawCircle(cx, cy, r * .994f, ring(Color.White.copy(alpha = .22f), r * .014f))
    c.drawCircle(cx, cy, r * .982f, ring(ShareLime.copy(alpha = .45f), maxOf(1f, r * .004f)))
    // the cover as the label
    c.save()
    c.clipPath(Path().apply { addCircle(cx, cy, labelR, Path.Direction.CW) })
    if (cover != null) {
        val side = minOf(cover.width, cover.height)
        val src = Rect((cover.width - side) / 2, (cover.height - side) / 2, (cover.width + side) / 2, (cover.height + side) / 2)
        val dst = RectF(cx - labelR, cy - labelR, cx + labelR, cy + labelR)
        c.drawBitmap(cover, src, dst, Paint(Paint.FILTER_BITMAP_FLAG))
    } else {
        val base = tint ?: accent
        c.drawRect(cx - labelR, cy - labelR, cx + labelR, cy + labelR, Paint().apply {
            shader = LinearGradient(cx, cy - labelR, cx, cy + labelR, base.toArgb(), lerp(base, Color.Black, .45f).toArgb(), Shader.TileMode.CLAMP)
        })
    }
    c.restore()
    c.drawCircle(cx, cy, labelR, ring(ShareLime.copy(alpha = .9f), maxOf(2f, .07f * em)))
    c.drawCircle(cx, cy, labelR - .12f * em, ring(Color.Black.copy(alpha = .28f), .12f * em))
    // the spindle hole, with MUVYN's lime at its centre
    c.drawCircle(cx, cy, r * .045f, fill(Color(0xFF0B0B0C)))
    c.drawCircle(cx, cy, r * .045f, ring(Color.White.copy(alpha = .28f), maxOf(1f, r * .004f)))
    c.drawCircle(cx, cy, r * .013f, fill(ShareLime))
}
