package com.volvasight.muvyn.desktop

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.ui.composed
import androidx.compose.foundation.basicMarquee
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Reduce motion (Settings, Look): what moves snaps, pages only fade, endless decorations stand still. */
val LocalReduceMotion = compositionLocalOf { false }

/** Where the reduce motion choice is kept. */
const val REDUCE_MOTION_KEY = "desktop_reduce_motion"

/**
 * Every duration in the window, Material 3's tokens: small things 150 ms, coming in 250, going out 180, moving 300.
 * Under reduce motion moving is instant and coming and going a short plain fade.
 */
object Motion {
    private val Standard = CubicBezierEasing(0.2f, 0f, 0f, 1f)
    private val Decelerate = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)
    private val Accelerate = CubicBezierEasing(0.3f, 0f, 0.8f, 0.15f)

    fun <T> small(reduce: Boolean): FiniteAnimationSpec<T> = if (reduce) snap() else tween(150, easing = Standard)
    fun <T> enter(reduce: Boolean): FiniteAnimationSpec<T> = if (reduce) tween(120, easing = LinearEasing) else tween(250, easing = Decelerate)
    fun <T> exit(reduce: Boolean): FiniteAnimationSpec<T> = if (reduce) tween(120, easing = LinearEasing) else tween(180, easing = Accelerate)
    fun <T> move(reduce: Boolean): FiniteAnimationSpec<T> = if (reduce) snap() else tween(300, easing = Standard)
    /** The accent mark under the top bar's tabs: a quick move. */
    fun <T> mark(reduce: Boolean): FiniteAnimationSpec<T> = if (reduce) snap() else tween(250, easing = Standard)

    @Composable fun <T> small(): FiniteAnimationSpec<T> = small(LocalReduceMotion.current)
    @Composable fun <T> enter(): FiniteAnimationSpec<T> = enter(LocalReduceMotion.current)
    @Composable fun <T> exit(): FiniteAnimationSpec<T> = exit(LocalReduceMotion.current)
    @Composable fun <T> move(): FiniteAnimationSpec<T> = move(LocalReduceMotion.current)

    /** How far a new page slides in from: the right going deeper, the left going back; a tab only fades. */
    fun pageShift(move: Move, reduce: Boolean): Dp = when {
        reduce -> 0.dp
        move == Move.Deeper -> 24.dp
        move == Move.Back -> (-24).dp
        else -> 0.dp
    }
}

/** A title too long for its room scrolls slowly, over and over; under reduce motion it stays put, cut at the edge. */
fun androidx.compose.ui.Modifier.titleMarquee(velocity: Dp = 40.dp, spacing: Dp = 40.dp) = composed {
    if (LocalReduceMotion.current) this
    else basicMarquee(iterations = Int.MAX_VALUE, initialDelayMillis = 2500, repeatDelayMillis = 2500, spacing = androidx.compose.foundation.MarqueeSpacing(spacing), velocity = velocity)
}
