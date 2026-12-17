package com.volvasight.muvyn.ui.share

/**
 * The pure choices behind sharing lyrics as a picture or a short video: which lines, which shape, and how long
 * the video runs. No Android here, so the rules are unit-tested directly.
 */

/** The shape of the shared picture/video. Pictures are 1080 px on the long side; videos 720 px wide. */
enum class LyricShareRatio(val label: String, val pictureW: Int, val pictureH: Int, val videoW: Int, val videoH: Int) {
    STORY("9:16", 608, 1080, 720, 1280),
    SQUARE("1:1", 1080, 1080, 720, 720),
    PORTRAIT("4:5", 864, 1080, 720, 900),
}

/** What sits behind the words. */
enum class LyricShareBackground(val label: String) {
    COVER_BLUR("Blurred cover"), ACCENT("Your colour"), DARK("Black"),
}

/** One word and when it is sung, in whole-song milliseconds. */
data class ShareWord(val text: String, val startMs: Long, val endMs: Long)

/**
 * One lyric line offered for sharing. [startMs]/[endMs] are null for lyrics with no timing; [words] carries the
 * word timings when the source knew them (or times spread evenly over the line when it only knew the line).
 */
data class ShareLine(val text: String, val startMs: Long?, val endMs: Long?, val words: List<ShareWord> = emptyList())

const val MAX_SHARE_LINES = 10

/** The longest a lyric video may run, however many lines are picked: past this the render and the file get heavy. */
const val MAX_VIDEO_MS = 60_000L

/** Quick length presets for the video, in ms. A preset only picks lines for you (see [selectionForPreset]);
 *  the picked lines' own span is always the video's real length, so the result can land a line either side. */
val VIDEO_PRESET_MS = listOf(15_000L, 20_000L, 30_000L)

/**
 * The lines picked after tapping [tapped]: tapping next to the picked block grows it (up to [MAX_SHARE_LINES]),
 * tapping a picked end shrinks it, tapping anywhere else starts again from that line. Always 1–10 lines in a row,
 * so the video is one stretch of the song.
 */
fun nextSelection(current: IntRange?, tapped: Int, lineCount: Int): IntRange {
    if (lineCount <= 0) return 0..0
    val t = tapped.coerceIn(0, lineCount - 1)
    if (current == null) return t..t
    val size = current.last - current.first + 1
    return when {
        // an eleventh line in a row is refused: the picked block stays as it is, it does not start again
        (t == current.first - 1 || t == current.last + 1) && size >= MAX_SHARE_LINES -> current
        t == current.first - 1 -> t..current.last
        t == current.last + 1 -> current.first..t
        t == current.first && size > 1 -> (current.first + 1)..current.last
        t == current.last && size > 1 -> current.first..(current.last - 1)
        t in current -> t..t
        else -> t..t
    }
}

/** How long an untimed line stays on screen in the video. */
const val PLAIN_LINE_MS = 2_500L

/**
 * The stretch of the song a video of the picked lines covers: [startMs]..[endMs] in whole-song time. The picked
 * lines decide the length — first line's start to a breath after the last line ends — held to [MAX_VIDEO_MS] and
 * to the song's own end. [wantedMs] is that span before either hold, so the page can say honestly when the video
 * is cut short instead of pretending the whole pick fits.
 */
data class VideoWindow(
    val startMs: Long, val endMs: Long, val timed: Boolean,
    val wantedMs: Long = endMs - startMs,
    /** The song itself ends before the picked lines do, so the video ends with the song. */
    val cutBySongEnd: Boolean = false,
) {
    val durationMs: Long get() = (endMs - startMs).coerceAtLeast(1)
    /** True when the picked lines sing for longer than a video may run, so only the first [MAX_VIDEO_MS] are kept. */
    val trimmed: Boolean get() = wantedMs > durationMs && !cutBySongEnd
}

/**
 * The video's stretch for the picked [lines] (already the 1–10 chosen). Timed lyrics run from the first line's
 * start to a breath after the last line ends, capped at [MAX_VIDEO_MS] and at [songDurationMs] when the song's
 * length is known (0 or null: unknown, no hold); untimed lyrics simply show each line for [PLAIN_LINE_MS],
 * starting at 0, and carry no song position (so no sound can be cut for them).
 */
fun videoWindow(lines: List<ShareLine>, songDurationMs: Long? = null): VideoWindow {
    val first = lines.firstOrNull()
    val start = first?.startMs
    if (first == null || start == null) {
        val wanted = PLAIN_LINE_MS * lines.size.coerceAtLeast(1)
        return VideoWindow(0, minOf(wanted, MAX_VIDEO_MS), timed = false, wantedMs = wanted)
    }
    val lastEnd = lines.last().endMs ?: (lines.last().startMs ?: start) + PLAIN_LINE_MS
    // a short breath after the last word, and never a blink
    val wantedEnd = maxOf(lastEnd + 400, start + 2_000)
    var end = minOf(wantedEnd, start + MAX_VIDEO_MS)
    var cutBySongEnd = false
    if (songDurationMs != null && songDurationMs > start && end > songDurationMs) {
        end = songDurationMs
        cutBySongEnd = wantedEnd > songDurationMs
    }
    return VideoWindow(start, end, timed = true, wantedMs = wantedEnd - start, cutBySongEnd = cutBySongEnd)
}

/**
 * The block a length preset picks, starting from [current]'s first line: lines are added after it (then before
 * it, when the song runs out) until their span reaches [presetMs], at most [MAX_SHARE_LINES] of them; a block
 * already longer than the preset sheds lines from its end instead. The span is the lines' own — a preset is a
 * quick way to pick about that much song, never a hard cut through a line, so the video that follows runs for
 * the span itself (see [videoWindow]) and can land a little over or under the preset. Untimed lines have no
 * span to measure, so each counts as [PLAIN_LINE_MS].
 */
fun selectionForPreset(lines: List<ShareLine>, current: IntRange, presetMs: Long): IntRange {
    if (lines.isEmpty()) return 0..0
    var first = current.first.coerceIn(0, lines.size - 1)
    var last = current.last.coerceIn(first, lines.size - 1)
    fun spanMs(): Long {
        val start = lines[first].startMs
        if (start == null) return PLAIN_LINE_MS * (last - first + 1)
        val end = lines[last].endMs ?: (lines[last].startMs ?: start) + PLAIN_LINE_MS
        return maxOf(end + 400, start + 2_000) - start
    }
    // too long for the preset: shed from the end, but never below the one line the pick started from
    while (last > first && spanMs() > presetMs) last--
    // too short: grow forwards first, then backwards when the lyrics run out, until the span reaches the preset
    while (spanMs() < presetMs && last - first + 1 < MAX_SHARE_LINES) {
        when {
            last < lines.size - 1 -> last++
            first > 0 -> first--
            else -> break
        }
    }
    return first..last
}

/** A video length as the page says it: whole seconds when it lands on one, else one decimal ("23.4 s"). */
fun videoLengthLabel(durationMs: Long): String {
    val tenths = (durationMs + 50) / 100
    return if (tenths % 10L == 0L) "${tenths / 10} s" else "${tenths / 10}.${tenths % 10} s"
}

/** Word times spread evenly over [text]'s words across [startMs]..[endMs], for lines timed only as a whole. */
fun spreadWords(text: String, startMs: Long, endMs: Long): List<ShareWord> {
    val parts = text.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
    if (parts.isEmpty()) return emptyList()
    val span = (endMs - startMs).coerceAtLeast(parts.size.toLong())
    return parts.mapIndexed { i, word ->
        ShareWord(word, startMs + span * i / parts.size, startMs + span * (i + 1) / parts.size)
    }
}

/** How a word stands at [atMs]: 0 not yet sung, 1 sung, in between while it is being sung. */
fun wordLight(word: ShareWord, atMs: Long): Float = when {
    atMs < word.startMs -> 0f
    atMs >= word.endMs -> 1f
    else -> (atMs - word.startMs).toFloat() / (word.endMs - word.startMs).coerceAtLeast(1)
}

/**
 * For untimed lyrics, which of [count] lines have appeared [elapsedMs] into a video of [totalMs]: lines arrive
 * one after another and stay, so the last line is up for the final stretch.
 */
fun plainLinesShown(count: Int, elapsedMs: Long, totalMs: Long): Int {
    if (count <= 0) return 0
    val each = (totalMs / count).coerceAtLeast(1)
    return (elapsedMs / each + 1).toInt().coerceIn(1, count)
}

/** Frames in a video of [durationMs] at [fps]. */
fun frameCount(durationMs: Long, fps: Int = 30): Int = ((durationMs * fps + 999) / 1000).toInt().coerceAtLeast(1)

/** A rectangle in the shared picture's own pixels. */
data class ShareRect(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top
    val centerX: Float get() = (left + right) / 2
    val centerY: Float get() = (top + bottom) / 2
    fun overlaps(other: ShareRect): Boolean =
        width > 0 && height > 0 && other.width > 0 && other.height > 0 &&
            left < other.right && other.left < right && top < other.bottom && other.top < bottom
}

/** Which Now playing layout a shared picture/video mirrors: the listener's active one. */
enum class SharePlayerArt { Cover, Vinyl, Poster }

/** The share vinyl label's turn in a video, degrees at [elapsedMs]: the player's 15 degrees a second. */
fun shareLabelAngleDeg(elapsedMs: Long): Float = (elapsedMs.coerceAtLeast(0) * 15f / 1000f) % 360f

/** The poster/cover hero's slow push-in over a video: 1 at the start, 1.07 at the end, held after it. */
fun shareHeroZoom(elapsedMs: Long, durationMs: Long): Float =
    1f + .07f * (elapsedMs.toFloat() / durationMs.coerceAtLeast(1)).coerceIn(0f, 1f)

/** The tonearm's swing in a share at [progress] through the song: settled at 75 degrees across the top of the disc, easing 15 back as the needle walks in, as in the player. */
fun shareArmSwingDeg(progress: Float): Float = 75f - 15f * progress.coerceIn(0f, 1f)

/**
 * Where everything sits in one shared lyric picture/video frame, in pixels: the watermark small at the
 * top, the player the way the listener has it — the vinyl deck with its cover label and tonearm, the
 * poster's full-width hero, or the plain cover — across the top, the picked lines big under it, and the
 * song's name and artist centred in a footer along the bottom. The preview and the rendered
 * picture/video all draw through this one layout, so what is previewed is what is saved. Text sizes
 * are in em, a twentieth of the width.
 */
data class LyricShareLayout(
    val art: SharePlayerArt,
    val sideMargin: Float,
    val watermark: ShareRect,
    /** The player's picture: the disc, the poster hero, or the cover. */
    val hero: ShareRect,
    /** The cover on the disc, 54% of its diameter as in the player; the hero itself for poster and cover. */
    val label: ShareRect,
    /** The tonearm's pivot and length for the vinyl; zeroes for the other layouts. */
    val armPivotX: Float,
    val armPivotY: Float,
    val armLength: Float,
    val lyricBand: ShareRect,
    val footer: ShareRect,
    val footerText: ShareRect,
    val lyricTextEm: Float,
    val titleEm: Float,
    val artistEm: Float,
)

fun lyricShareLayout(width: Int, height: Int, lineCount: Int, art: SharePlayerArt): LyricShareLayout {
    val w = width.toFloat().coerceAtLeast(1f)
    val h = height.toFloat().coerceAtLeast(1f)
    val em = w / 20f
    val side = 1.6f * em
    // clear of the bars a story is viewed under, whichever way the frame is shaped
    val topMargin = maxOf(1.4f * em, .055f * h)
    val bottomMargin = maxOf(1.4f * em, .05f * h)
    val watermark = ShareRect(side, topMargin, w - side, topMargin + .95f * em)
    val footerHeight = 2.3f * em
    val footer = ShareRect(side, h - bottomMargin - footerHeight, w - side, h - bottomMargin)

    var label: ShareRect
    var pivotX = 0f
    var pivotY = 0f
    var armLength = 0f
    val hero = when (art) {
        SharePlayerArt.Vinyl -> {
            // the player's deck scaled as one piece, mirrored right like the player — disc 1.22
            // deck-widths, label 54% of it, the much shorter tonearm pivoting .68 deck-widths
            // left and .474 above the centre (up in the corner, as in the player), .307 long so
            // its needle rides the upper grooves — sized so the whole composition fits the
            // frame's width and the disc ends by 52% of its height, leaving the words their band below;
            // the composition (arm base left to disc right) is centred
            val deckW = minOf(.705f * w, (.52f * h - topMargin) / 1.27f).coerceAtLeast(1f)
            val disc = 1.22f * deckW
            val centerX = w / 2 + .085f * deckW
            val centerY = topMargin + .66f * deckW
            val discRect = ShareRect(centerX - disc / 2, centerY - disc / 2, centerX + disc / 2, centerY + disc / 2)
            val labelSide = .54f * disc
            label = ShareRect(centerX - labelSide / 2, centerY - labelSide / 2, centerX + labelSide / 2, centerY + labelSide / 2)
            pivotX = centerX - .68f * deckW
            pivotY = centerY - .474f * deckW
            armLength = .307f * deckW
            discRect
        }
        SharePlayerArt.Poster -> {
            // the poster's hero: full width from the very top, its lower edge curved in the draw,
            // a little over half the frame tall so the words keep the rest
            val heroRect = ShareRect(0f, 0f, w, .52f * h)
            label = heroRect
            heroRect
        }
        SharePlayerArt.Cover -> {
            // the plain cover, square and centred under the watermark, never so tall the words starve
            val coverSide = minOf(.86f * w, .54f * h - topMargin - 1.2f * em).coerceAtLeast(1f)
            val top = topMargin + 1.2f * em
            val coverRect = ShareRect((w - coverSide) / 2, top, (w + coverSide) / 2, top + coverSide)
            label = coverRect
            coverRect
        }
    }
    // the words own everything between the player and the footer, clear of both
    val lyricBand = ShareRect(side, hero.bottom + .55f * em, w - side, footer.top - .55f * em)
    return LyricShareLayout(
        art = art,
        sideMargin = side,
        watermark = watermark,
        hero = hero,
        label = label,
        armPivotX = pivotX,
        armPivotY = pivotY,
        armLength = armLength,
        lyricBand = lyricBand,
        footer = footer,
        footerText = footer,
        // fewer picked lines, bigger words; the draw still shrinks them until the block fits the band
        lyricTextEm = when (lineCount.coerceIn(1, MAX_SHARE_LINES)) {
            1 -> 2.05f
            2 -> 1.9f
            3 -> 1.75f
            4 -> 1.6f
            5 -> 1.45f
            6 -> 1.32f
            7 -> 1.2f
            8 -> 1.1f
            9 -> 1.0f
            else -> .92f
        },
        titleEm = 1.02f,
        artistEm = .86f,
    )
}
