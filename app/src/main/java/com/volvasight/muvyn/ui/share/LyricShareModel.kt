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

const val MAX_SHARE_LINES = 4
const val MAX_VIDEO_MS = 15_000L

/**
 * The lines picked after tapping [tapped]: tapping next to the picked block grows it (up to [MAX_SHARE_LINES]),
 * tapping a picked end shrinks it, tapping anywhere else starts again from that line. Always 1–4 lines in a row,
 * so the video is one stretch of the song.
 */
fun nextSelection(current: IntRange?, tapped: Int, lineCount: Int): IntRange {
    if (lineCount <= 0) return 0..0
    val t = tapped.coerceIn(0, lineCount - 1)
    if (current == null) return t..t
    val size = current.last - current.first + 1
    return when {
        // a fifth line in a row is refused: the picked block stays as it is, it does not start again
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

/** The stretch of the song a video of [lines] covers: [startMs]..[endMs] in whole-song time, at most 15 s. */
data class VideoWindow(val startMs: Long, val endMs: Long, val timed: Boolean) {
    val durationMs: Long get() = (endMs - startMs).coerceAtLeast(1)
    /** True when the picked lines sing for longer than a video may run, so only the first 15 s are kept. */
    val trimmed: Boolean get() = timed && durationMs >= MAX_VIDEO_MS
}

/**
 * The video's stretch for the picked [lines] (already the 1–4 chosen). Timed lyrics run from the first line's
 * start to a breath after the last line ends, capped at [MAX_VIDEO_MS]; untimed lyrics simply show each line
 * for [PLAIN_LINE_MS], starting at 0, and carry no song position (so no sound can be cut for them).
 */
fun videoWindow(lines: List<ShareLine>): VideoWindow {
    val first = lines.firstOrNull()
    val start = first?.startMs
    if (first == null || start == null) {
        return VideoWindow(0, PLAIN_LINE_MS * lines.size.coerceAtLeast(1), timed = false)
    }
    val lastEnd = lines.last().endMs ?: (lines.last().startMs ?: start) + PLAIN_LINE_MS
    // a short breath after the last word, but never past the cap and never a blink
    val end = minOf(maxOf(lastEnd + 400, start + 2_000), start + MAX_VIDEO_MS)
    return VideoWindow(start, end, timed = true)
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

/**
 * Where everything sits in one shared lyric picture/video frame, in pixels: the watermark small at the top,
 * the vinyl — a grooved disc with the cover as its big label — across the top, cropped a little by the top
 * edge, the picked lines big under it, and the song's name and artist centred in a footer along the bottom.
 * The preview and the rendered picture/video all draw through this one layout, so what is previewed is what
 * is saved. Text sizes are in em, a twentieth of the width.
 */
data class LyricShareLayout(
    val sideMargin: Float,
    val watermark: ShareRect,
    /** The disc across the top; its top runs a little off the frame, the rest is in view. */
    val vinyl: ShareRect,
    /** The cover on the disc: 47% of its diameter, the same share as Now playing's vinyl, fully in view. */
    val vinylLabel: ShareRect,
    val lyricBand: ShareRect,
    val footer: ShareRect,
    val footerText: ShareRect,
    val lyricTextEm: Float,
    val titleEm: Float,
    val artistEm: Float,
)

fun lyricShareLayout(width: Int, height: Int, lineCount: Int): LyricShareLayout {
    val w = width.toFloat().coerceAtLeast(1f)
    val h = height.toFloat().coerceAtLeast(1f)
    val em = w / 20f
    val side = 1.6f * em
    // clear of the bars a story is viewed under, whichever way the frame is shaped
    val topMargin = maxOf(1.4f * em, .055f * h)
    val bottomMargin = maxOf(1.4f * em, .05f * h)
    val watermark = ShareRect(side, topMargin, w - side, topMargin + .95f * em)
    // the disc: as wide as the frame allows and never more than half its height, centred across, its centre
    // 30% of its diameter below the top margin so the top is cropped but the label sits clear under the
    // watermark; whatever the shape, the words below keep the rest of the frame
    val disc = minOf(.98f * w, .50f * h)
    val discCenterY = topMargin + .30f * disc
    val vinyl = ShareRect((w - disc) / 2, discCenterY - disc / 2, (w + disc) / 2, discCenterY + disc / 2)
    val label = .47f * disc
    val vinylLabel = ShareRect((w - label) / 2, discCenterY - label / 2, (w + label) / 2, discCenterY + label / 2)
    // the name and artist centred along the bottom; the cover itself is already on the disc
    val footerHeight = 2.3f * em
    val footer = ShareRect(side, h - bottomMargin - footerHeight, w - side, h - bottomMargin)
    // the words own everything between the disc and the footer, clear of both
    val lyricBand = ShareRect(side, vinyl.bottom + .55f * em, w - side, footer.top - .55f * em)
    return LyricShareLayout(
        sideMargin = side,
        watermark = watermark,
        vinyl = vinyl,
        vinylLabel = vinylLabel,
        lyricBand = lyricBand,
        footer = footer,
        footerText = footer,
        // fewer picked lines, bigger words; the draw still shrinks them until the block fits the band
        lyricTextEm = when (lineCount.coerceIn(1, MAX_SHARE_LINES)) {
            1 -> 2.05f
            2 -> 1.9f
            3 -> 1.75f
            else -> 1.6f
        },
        titleEm = 1.02f,
        artistEm = .86f,
    )
}
