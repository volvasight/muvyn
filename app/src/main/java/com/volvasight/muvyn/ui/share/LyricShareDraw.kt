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
 * player across the top the way the listener has it ([art] — the vinyl deck with its cover label and
 * tonearm, the poster's hero, or the plain cover), the picked lines big under it, the song's name and
 * artist centred along the bottom, MUVYN small at the top. The preview, the picture and the video all
 * come through here and [lyricShareLayout], so the player looks the same in every shape and every frame.
 *
 * [atMs] is the song moment being shown (whole-song ms): words already sung are lit, the word being sung takes
 * the accent, the rest stay dim. Null lights everything, for the still picture. [shownLines] holds back later
 * lines of untimed lyrics, which arrive one after another in the video; their space is kept so nothing jumps.
 * In a video the vinyl's label turns by [labelAngleDeg] and its needle walks with [armProgress] through
 * the song; the poster and cover heroes push in slowly by [heroZoom]. A still picture keeps them at rest.
 */
fun drawLyricFrame(
    context: Context, width: Int, height: Int, bg: LyricShareBackground,
    cover: Bitmap?, tint: Color?, accent: Color,
    title: String, artist: String, lines: List<ShareLine>,
    atMs: Long? = null, shownLines: Int = lines.size,
    art: SharePlayerArt = SharePlayerArt.Vinyl,
    labelAngleDeg: Float = 0f, armProgress: Float = 0f, heroZoom: Float = 1f,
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
            if (art == SharePlayerArt.Cover) {
                // the Cover layout's own background, mirrored: the cover's dominant-colour
                // gradient in one field, the same three stops Now playing paints — no blur.
                val gradient = com.volvasight.muvyn.ui.nowplaying.coverGradientColors(cover)
                c.drawRect(0f, 0f, w, h, Paint().apply {
                    shader = LinearGradient(
                        0f, 0f, 0f, h,
                        intArrayOf(gradient.top.toArgb(), gradient.mid.toArgb(), gradient.bottom.toArgb()),
                        floatArrayOf(0f, .5f, 1f), Shader.TileMode.CLAMP,
                    )
                })
            } else if (cover != null) {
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

    // one layout for the preview, the picture and every video frame: watermark small at the top, the
    // player under it, the words big below it, the song's name and artist centred along the bottom
    val place = lyricShareLayout(width, height, lines.size, art)
    val side = place.sideMargin
    val inner = place.lyricBand.width
    // the player first, so the watermark stays readable where its edge passes behind it
    when (art) {
        SharePlayerArt.Vinyl -> drawShareVinyl(c, place, cover, tint, accent, em, labelAngleDeg, armProgress)
        SharePlayerArt.Poster -> drawSharePoster(c, place, cover, tint, accent, heroZoom)
        SharePlayerArt.Cover -> drawShareCover(c, place, cover, tint, accent, em, heroZoom)
    }
    drawWatermark(c, font, em, side, place.watermark.top, ink, shadow = art != SharePlayerArt.Cover)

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
        // a long pick (up to ten lines) sits closer together, so the words stay as big as the band allows
        val gap = (if (layouts.size > 4) .3f else .55f) * em
        val block = layouts.sumOf { it.height } + gap * (layouts.size - 1).coerceAtLeast(0)
        val clipped = layouts.any { it.getEllipsisCount(it.lineCount - 1) > 0 }
        if ((block <= place.lyricBand.height && !clipped) || size < .55f) {
            var y = place.lyricBand.centerY - block / 2
            // a short accent tick over the words, when the block leaves room for it under the disc
            val tickY = y - .85f * em
            if (tickY > place.hero.bottom + .25f * em) {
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
 * The share's vinyl, drawn the way Now playing's is: a black grooved disc with song bands, a diagonal sheen
 * and a lime hairline inside the rim, the cover as its label (54% of the diameter, turned by
 * [labelAngleDeg] in a video) under a lime ring, the spindle hole in the middle, and the tonearm over
 * it with its needle on the groove at [armProgress] through the song. With no cover to show, the label
 * is the cover colour or the accent, deepened.
 */
internal fun drawShareVinyl(
    c: Canvas, place: LyricShareLayout, cover: Bitmap?, tint: Color?, accent: Color, em: Float,
    labelAngleDeg: Float, armProgress: Float,
) {
    val cx = place.hero.centerX; val cy = place.hero.centerY; val r = place.hero.width / 2
    val labelR = place.label.width / 2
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
    // the cover as the label, turning with the record in a video
    c.save()
    c.clipPath(Path().apply { addCircle(cx, cy, labelR, Path.Direction.CW) })
    c.rotate(labelAngleDeg, cx, cy)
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
    drawShareTonearm(c, place, cx, cy, armProgress)
}

/**
 * The tonearm over the share's disc, after the player's: a polished tube on a cylinder base at the
 * layout's pivot, counterweight stub behind it, headshell along the groove tangent with its lime
 * stripe, needle walking in as [armProgress] grows. Sizes follow the deck width, as in the player.
 */
private fun drawShareTonearm(c: Canvas, place: LyricShareLayout, cx: Float, cy: Float, armProgress: Float) {
    val deckW = place.hero.width / 1.22f
    val px = place.armPivotX; val py = place.armPivotY
    val swing = Math.toRadians((90f - shareArmSwingDeg(armProgress)).toDouble())
    val nx = px + (kotlin.math.cos(swing) * place.armLength).toFloat()
    val ny = py + (kotlin.math.sin(swing) * place.armLength).toFloat()
    fun fill(color: Color) = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color.toArgb() }
    fun line(color: Color, x0: Float, y0: Float, x1: Float, y1: Float, width: Float) {
        c.drawLine(x0, y0, x1, y1, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color.toArgb(); strokeWidth = width; strokeCap = Paint.Cap.ROUND
        })
    }
    // the arm's shadow on the record, then the counterweight stub behind the base
    val dx = (nx - px) / place.armLength; val dy = (ny - py) / place.armLength
    line(Color.Black.copy(alpha = .35f), px + deckW * .006f, py + deckW * .010f, nx + deckW * .006f, ny + deckW * .010f, deckW * .016f)
    val stubX = px - dx * deckW * .085f; val stubY = py - dy * deckW * .085f
    line(Color(0xFF3A3F47), px, py, stubX, stubY, deckW * .026f)
    c.drawCircle(stubX, stubY, deckW * .030f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = RadialGradient(
            stubX - deckW * .012f, stubY - deckW * .012f, deckW * .048f,
            intArrayOf(Color(0xFF7D848F).toArgb(), Color(0xFF2B2F36).toArgb(), Color(0xFF101216).toArgb()),
            null, Shader.TileMode.CLAMP,
        )
    })
    // the tube: dark underside, mid metal, a bright line along its top
    line(Color(0xFF20232A), px, py + deckW * .004f, nx, ny + deckW * .004f, deckW * .015f)
    c.drawLine(px, py, nx, ny, Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = LinearGradient(
            px, py, nx, ny,
            intArrayOf(Color(0xFFD7DBE2).toArgb(), Color(0xFF9AA1AD).toArgb(), Color(0xFF6B727E).toArgb()),
            null, Shader.TileMode.CLAMP,
        )
        strokeWidth = deckW * .0125f; strokeCap = Paint.Cap.ROUND
    })
    line(Color.White.copy(alpha = .75f), px, py - deckW * .004f, nx, ny - deckW * .004f, maxOf(1f, deckW * .003f))
    // headshell along the groove tangent, mirrored with the deck so the lime stripe stays at
    // the end away from the tube, stylus point under it
    val tangent = Math.toDegrees(kotlin.math.atan2((ny - cy).toDouble(), (nx - cx).toDouble())).toFloat() - 90f
    c.save()
    c.rotate(tangent, nx, ny)
    val shell = RectF(nx - deckW * .056f, ny - deckW * .017f, nx + deckW * .052f, ny + deckW * .017f)
    c.drawRoundRect(shell, deckW * .010f, deckW * .010f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = LinearGradient(
            nx, shell.top, nx, shell.bottom,
            intArrayOf(Color(0xFF3C414B).toArgb(), Color(0xFF17191E).toArgb(), Color(0xFF0B0C0F).toArgb()),
            null, Shader.TileMode.CLAMP,
        )
    })
    c.drawRoundRect(
        RectF(nx + deckW * .032f, shell.top, nx + deckW * .042f, shell.bottom),
        deckW * .004f, deckW * .004f, fill(ShareLime.copy(alpha = .9f)),
    )
    c.restore()
    c.drawCircle(nx, ny, deckW * .008f, fill(Color(0xFF101216)))
    c.drawCircle(nx, ny, deckW * .003f, fill(Color.White))
    // the base: a machined cylinder with its lime index dot
    c.drawCircle(px + deckW * .005f, py + deckW * .010f, deckW * .052f, fill(Color.Black.copy(alpha = .45f)))
    c.drawCircle(px, py, deckW * .050f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = RadialGradient(
            px - deckW * .020f, py - deckW * .024f, deckW * .09f,
            intArrayOf(Color(0xFF565D68).toArgb(), Color(0xFF23262C).toArgb(), Color(0xFF0C0D10).toArgb()),
            null, Shader.TileMode.CLAMP,
        )
    })
    c.drawCircle(px, py, deckW * .032f, fill(Color(0xFF17191E)))
    c.drawCircle(px, py, deckW * .014f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = RadialGradient(
            px - deckW * .007f, py - deckW * .007f, deckW * .026f,
            intArrayOf(Color(0xFF8B929D).toArgb(), Color(0xFF2B2F36).toArgb()), null, Shader.TileMode.CLAMP,
        )
    })
    c.drawCircle(px - deckW * .036f, py - deckW * .036f, deckW * .0055f, fill(ShareLime))
}

/** The cover filling [dst] centre-cropped, pushed in by [zoom]; no cover: the tint or accent, deepened. */
private fun drawCoverFill(c: Canvas, dst: RectF, cover: Bitmap?, tint: Color?, accent: Color, zoom: Float) {
    if (cover == null) {
        val base = tint ?: accent
        c.drawRect(dst, Paint().apply {
            shader = LinearGradient(dst.centerX(), dst.top, dst.centerX(), dst.bottom, base.toArgb(), lerp(base, Color.Black, .45f).toArgb(), Shader.TileMode.CLAMP)
        })
        return
    }
    // the middle of the cover, cropped to the box's shape and tightened by the zoom
    val boxRatio = dst.width() / dst.height().coerceAtLeast(1f)
    var srcW = cover.width.toFloat(); var srcH = cover.height.toFloat()
    if (srcW / srcH > boxRatio) srcW = srcH * boxRatio else srcH = srcW / boxRatio
    srcW /= zoom.coerceAtLeast(1f); srcH /= zoom.coerceAtLeast(1f)
    val left = (cover.width - srcW) / 2; val top = (cover.height - srcH) / 2
    c.drawBitmap(
        cover,
        Rect(left.toInt(), top.toInt(), (left + srcW).toInt(), (top + srcH).toInt()),
        dst, Paint(Paint.FILTER_BITMAP_FLAG),
    )
}

/**
 * The poster's hero in the share, after the player's: the artwork full width from the top, its
 * lower edge sweeping down from the left and flattening to the right, the accent seekbar riding
 * just under that edge, shaded at the top for the watermark and at the bottom into the page.
 * In a video it pushes in slowly by [heroZoom].
 */
internal fun drawSharePoster(c: Canvas, place: LyricShareLayout, cover: Bitmap?, tint: Color?, accent: Color, heroZoom: Float) {
    val hero = place.hero
    val w = hero.width
    // the same exponential edge as the player's poster (see posterEdgeY), in frame units
    fun edgeY(x: Float) = hero.bottom - .282f * w * kotlin.math.exp(-(x / w).coerceIn(0f, 1f) / .278f)
    c.save()
    c.clipPath(Path().apply {
        moveTo(0f, 0f)
        lineTo(0f, edgeY(0f))
        var x = 0f
        while (x < w) { x = minOf(w, x + w / 48f); lineTo(x, edgeY(x)) }
        lineTo(w, 0f)
        close()
    })
    drawCoverFill(c, RectF(hero.left, hero.top, hero.right, hero.bottom), cover, tint, accent, heroZoom)
    c.drawRect(hero.left, hero.top, hero.right, hero.top + .30f * hero.height, Paint().apply {
        shader = LinearGradient(0f, hero.top, 0f, hero.top + .30f * hero.height, Color.Black.copy(alpha = .55f).toArgb(), Color.Transparent.toArgb(), Shader.TileMode.CLAMP)
    })
    c.drawRect(hero.left, hero.bottom - .28f * hero.height, hero.right, hero.bottom, Paint().apply {
        shader = LinearGradient(0f, hero.bottom - .28f * hero.height, 0f, hero.bottom, Color.Transparent.toArgb(), Color.Black.copy(alpha = .45f).toArgb(), Shader.TileMode.CLAMP)
    })
    c.restore()
    // the curved seekbar under the edge, played part in the accent, as on the player
    val lift = .026f * w
    fun seekPath(from: Float, to: Float) = Path().apply {
        var f = from
        val x0 = .033f * w + f * .934f * w
        moveTo(x0, edgeY(x0) + lift)
        while (f < to) {
            f = minOf(to, f + 1f / 48f)
            val x = .033f * w + f * .934f * w
            lineTo(x, edgeY(x) + lift)
        }
    }
    val bar = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = .009f * w; strokeCap = Paint.Cap.ROUND
    }
    c.drawPath(seekPath(0f, 1f), Paint(bar).apply { color = Color.White.copy(alpha = .35f).toArgb() })
    c.drawPath(seekPath(0f, .62f), Paint(bar).apply { color = accent.toArgb() })
    val thumbX = .033f * w + .62f * .934f * w
    c.drawCircle(thumbX, edgeY(thumbX) + lift, .017f * w, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accent.toArgb() })
}

/** The plain cover in the share: square, rounded, soft shadow, pushing in slowly by [heroZoom] in a video. */
internal fun drawShareCover(c: Canvas, place: LyricShareLayout, cover: Bitmap?, tint: Color?, accent: Color, em: Float, heroZoom: Float) {
    val hero = place.hero
    val dst = RectF(hero.left, hero.top, hero.right, hero.bottom)
    val radius = .045f * hero.width
    c.drawRoundRect(dst, radius, radius, Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.Black.copy(alpha = .35f).toArgb()
        setShadowLayer(.8f * em, 0f, .5f * em, android.graphics.Color.argb(110, 0, 0, 0))
    })
    c.save()
    c.clipPath(Path().apply { addRoundRect(dst, radius, radius, Path.Direction.CW) })
    drawCoverFill(c, dst, cover, tint, accent, heroZoom)
    c.restore()
    c.drawRoundRect(dst, radius, radius, Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = maxOf(1f, .03f * em); color = Color.White.copy(alpha = .18f).toArgb()
    })
}
