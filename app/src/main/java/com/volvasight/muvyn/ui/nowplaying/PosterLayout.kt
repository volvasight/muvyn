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

/** The layout switch's touch area, the same in every layout. */
internal const val LAYOUT_SWITCH_SIZE_DP = 48f

/** How far the layout switch sits from the left edge, the same in every layout. */
internal const val LAYOUT_SWITCH_START_DP = 16f

/**
 * How far above the title row the layout switch's bottom sits. The switch is anchored to the
 * title row in every layout — not to the artwork box, whose height changes with the layout
 * (the poster's hero runs taller than the cover) — and the title row itself sits at the one
 * shared place in Cover, Vinyl and Poster, so the switch keeps the one bottom-left place in
 * all three: 28 dp clear above the title row, opposite its ⋯, and well above the poster's big
 * lyric preview under the title.
 */
internal const val LAYOUT_SWITCH_ABOVE_TITLE_DP = 28f

/** Where the layout switch's touch area lands, in dp from the screen's top-left. */
internal data class LayoutSwitchBoundsDp(val left: Float, val top: Float, val right: Float, val bottom: Float)

/**
 * The layout switch's bounds on a screen whose title row starts at [titleTopDp]: the one
 * bottom-left place described at [LAYOUT_SWITCH_ABOVE_TITLE_DP], whatever layout is showing
 * and however tall its artwork box is.
 */
internal fun layoutSwitchBoundsDp(titleTopDp: Float): LayoutSwitchBoundsDp {
    val bottom = titleTopDp - LAYOUT_SWITCH_ABOVE_TITLE_DP
    return LayoutSwitchBoundsDp(
        LAYOUT_SWITCH_START_DP, bottom - LAYOUT_SWITCH_SIZE_DP,
        LAYOUT_SWITCH_START_DP + LAYOUT_SWITCH_SIZE_DP, bottom,
    )
}
