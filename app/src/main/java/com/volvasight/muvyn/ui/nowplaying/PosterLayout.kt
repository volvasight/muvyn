package com.volvasight.muvyn.ui.nowplaying

/*
 * Poster layout geometry, after Sonora (GPL-3.0,
 * github.com/kenzojulian111/Sanora-Music-Player): a tall curved artwork hero with the sung lyric
 * below it. The code here is MUVYN's own; see licenses/Sonora-NOTICE.txt.
 */

/** The poster hero's share of the screen height, as in Sonora's curved poster. */
internal const val POSTER_HERO_SHARE = .61f

/**
 * The poster hero's height in dp: [POSTER_HERO_SHARE] of the screen, but never so tall that the
 * controls below (whose size and place are MUVYN's own) would be pushed off the bottom, and never
 * past the title row's top at [titleTopDp] — the shared block sits at the vinyl's place in every
 * layout, and on a tall phone 61% of the screen would run the hero's curved edge over the title.
 * The curve itself ends 26 dp and more above the hero's bottom, so capping the box at the title
 * still leaves clear air between the artwork's edge and the words.
 */
internal fun posterHeroDp(screenDp: Float, bodyDp: Float, titleTopDp: Float): Float =
    minOf(screenDp * POSTER_HERO_SHARE, (screenDp - bodyDp).coerceAtLeast(0f), titleTopDp.coerceAtLeast(0f))
