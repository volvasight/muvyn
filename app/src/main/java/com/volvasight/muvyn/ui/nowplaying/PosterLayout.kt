package com.volvasight.muvyn.ui.nowplaying

import com.volvasight.muvyn.data.LyricLine

/*
 * Poster layout geometry: a tall artwork hero whose lower edge sweeps down from the left and
 * flattens to the right (the reverse of the old Sonora curve), the seekbar riding that edge,
 * transport buttons down the left and the sung words large beside them. The curved-poster idea
 * came from Sonora (GPL-3.0, github.com/kenzojulian111/Sanora-Music-Player); the code here is
 * MUVYN's own, to Kyra's sketch and reference. See licenses/Sonora-NOTICE.txt.
 */

/** The poster hero's share of the screen height, leaving the rest to buttons and words. */
internal const val POSTER_HERO_SHARE = .52f

/** The least room the poster's body (button column, title, words) is given, in dp. */
internal const val POSTER_BODY_MIN_DP = 420f

/**
 * The poster hero's height in dp: [POSTER_HERO_SHARE] of the screen, but never so tall that the
 * body below it ([bodyDp] of buttons and words) is pushed off the bottom. [titleTopDp] is kept
 * for the old shared-block callers; the poster no longer shares that block, so a cap at the
 * screen height simply never binds.
 */
internal fun posterHeroDp(screenDp: Float, bodyDp: Float, titleTopDp: Float): Float =
    minOf(screenDp * POSTER_HERO_SHARE, (screenDp - bodyDp).coerceAtLeast(0f), titleTopDp.coerceAtLeast(0f))

/**
 * The hero's lower edge at [x] across a box [width] wide and [height] tall, all in the same
 * unit: high on the left, sweeping down and flattening to the right — an exponential fall of
 * 28% of the width with a decay of 28% of the width, as in the approved preview.
 */
internal fun posterEdgeY(x: Float, width: Float, height: Float): Float {
    if (width <= 0f) return height
    val t = (x / width).coerceIn(0f, 1f)
    return height - .282f * width * kotlin.math.exp(-t / .278f)
}

/** Where along the curved seekbar a touch at [x] lands, as a share of the song: the bar is inset 3.3% each side. */
internal fun posterSeekFraction(x: Float, width: Float): Float {
    if (width <= 0f) return 0f
    val inset = .033f * width
    return ((x - inset) / (width - 2 * inset)).coerceIn(0f, 1f)
}

/** The seekbar's x for a song [fraction] played, the inverse of [posterSeekFraction]. */
internal fun posterSeekX(fraction: Float, width: Float): Float {
    val inset = .033f * width
    return inset + fraction.coerceIn(0f, 1f) * (width - 2 * inset)
}

/**
 * The words of the line being sung and whether each has been sung at [atMs], for the poster's
 * big flowing words. Word timings when the source knows them; without them the line's words
 * light in turn across the line's span (to [nextAtMs], or a plain four seconds). A blank line
 * (an intro, a break) shows the note, as the peek does.
 */
internal fun posterWords(line: LyricLine, nextAtMs: Long?, atMs: Long): List<Pair<String, Boolean>> {
    if (line.text.isBlank()) return listOf("♪" to true)
    if (line.words.isNotEmpty()) {
        return line.words.mapNotNull { w ->
            w.text.trim().takeIf { it.isNotEmpty() }?.let { it to (atMs >= w.startMs) }
        }.ifEmpty { listOf(line.text.trim() to true) }
    }
    val words = line.text.trim().split(Regex("\\s+"))
    val end = nextAtMs?.takeIf { it > line.atMs } ?: (line.atMs + 4_000)
    val fraction = ((atMs - line.atMs).toFloat() / (end - line.atMs)).coerceIn(0f, 1f)
    val sung = (fraction * words.size).toInt().coerceIn(0, words.size)
    return words.mapIndexed { i, w -> w to (i < sung) }
}
