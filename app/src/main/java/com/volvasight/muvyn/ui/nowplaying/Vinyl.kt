// The vinyl deck's size — disc diameter, cover-label share and the label's turn rate — follows
// Sonora's vinyl layout (https://github.com/kenzojulian111/Sanora-Music-Player, GPL-3.0), see
// licenses/Sonora-NOTICE.txt. MUVYN mirrors the deck to the right and uses a much shorter
// tonearm across the top of the record. The rendering below is MUVYN's own.
package com.volvasight.muvyn.ui.nowplaying

import android.util.LruCache
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.volvasight.muvyn.data.source.Song
import com.volvasight.muvyn.ui.components.Cover
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * MUVYN's vinyl, sized like Sonora's deck (see the notice at the top of this file) but mirrored to
 * the right: the record lives in a deck across the top of Now playing, 1.22 screen-widths across
 * with its centre at 83% of the width, so its right side runs off the screen and its left rim sits
 * near 22%. The cover is the label — 54% of the disc across — and turns at 15 degrees a second
 * while the disc itself, a cached bitmap texture of sweep-lit grooves, stands still. The tonearm
 * is much shorter than Sonora's: it pivots at 15% across and 13% down the deck — up in the
 * corner — and reaches only to the upper grooves, around 10 to 11 o'clock, instead of down the
 * record's left side: about 24% of the deck long upright (the 56% arm before it reached the
 * middle-left). It lifts and swings out to its rest angle on the outer groove when the song
 * changes or playback pauses, settles onto the groove to play, and eases 15 degrees back over
 * the song, the needle walking in along the top of the record, always on the vinyl and never
 * anywhere near the label.
 *
 * Everything is drawn here — no borrowed artwork — over the page's one full-screen background and
 * behind the header and every control, whose sizes and places are the one shared layout's.
 *
 * The pure geometry and spin maths sit above the composable so they are unit-tested directly.
 */

/** A point in the same units as the width and height handed to [vinylGeometry] (pixels on screen, dp in tests). */
data class VinylPoint(val x: Float, val y: Float)

/** Where the deck, the record, its label and the tonearm sit on a screen of a given size. */
data class VinylGeometry(
    val deckHeight: Float,
    val center: VinylPoint,
    val radius: Float,
    val labelRadius: Float,
    val pivot: VinylPoint,
    val armLength: Float,
    val armRest: Float,
    val armPlay: Float,
    val armWalk: Float,
)

fun vinylGeometry(width: Float, height: Float): VinylGeometry {
    val w = width.coerceAtLeast(1f)
    val h = height.coerceAtLeast(1f)
    // turned sideways [width] is the left pane the deck is given, full height; upright it is
    // the band across the top, as tall as the width wants, at most 63% of the screen
    val wide = w > h
    val deck = if (wide) h else minOf(1.28f * w, .63f * h)
    // sideways the record stands nearly full height in its pane, a little nearer than before
    val diameter = if (wide) minOf(.94f * h, .92f * w) else minOf(.997f * deck, 1.22f * w)
    // centre at 83% across and half the deck down upright: right side off screen, left rim
    // near 22% of the width (the mirror of the old left-hand deck). Sideways the disc sits
    // in its pane, centre a little left of the pane's middle, clear of the words beside it
    val center = VinylPoint((if (wide) .46f else .83f) * w, deck / 2)
    // the short arm's pivot, up in the left corner upright (13% down the deck); sideways
    // it moves in to 20% of the pane so the base and needle clear the screen's edge
    val pivot = VinylPoint((if (wide) .20f else .15f) * w, (if (wide) .12f else .13f) * deck)
    val radius = diameter / 2
    return VinylGeometry(
        deckHeight = deck,
        center = center,
        radius = radius,
        // the cover label is 54% of the disc across
        labelRadius = .27f * diameter,
        pivot = pivot,
        // just long enough to reach the grooves from the corner: upright the pivot-to-centre
        // distance less .855 of the radius, so the needle's innermost groove sits at .855R
        // however the deck is proportioned — about 24% of the deck. Sideways the pivot sits
        // well inside the screen (Kyra: the needle was at the very edge) and the arm is a
        // short 26% of the height, landing the needle naturally on the left grooves
        armLength = if (wide) .26f * h
            else (hypot(center.x - pivot.x, center.y - pivot.y) - .855f * radius).coerceAtLeast(1f),
        armRest = if (wide) VINYL_ARM_REST_WIDE else VINYL_ARM_REST,
        armPlay = if (wide) VINYL_ARM_PLAY_WIDE else VINYL_ARM_PLAY,
        armWalk = if (wide) VINYL_ARM_WALK_WIDE else VINYL_ARM_WALK,
    )
}

/** How far through the song, 0..1; a song with no known length (radio) sits at the outer groove. */
fun vinylProgress(positionMs: Long, durationMs: Long): Float =
    if (durationMs <= 0) 0f else (positionMs.toFloat() / durationMs).coerceIn(0f, 1f)

/**
 * The tonearm's swing from straight down toward the record, degrees. The short arm lies across
 * the top of the disc, so the angles are wide: 82 at rest on the outer groove (about 10:40 on
 * the record), 75 settled to play, easing 15 back across the song as the needle walks in along
 * the upper grooves toward 10 o'clock — the swing shrinking, not growing, is what carries it
 * inward from up there.
 */
const val VINYL_ARM_REST = 82f
const val VINYL_ARM_PLAY = 75f
const val VINYL_ARM_WALK = 15f

/**
 * Sideways the short arm hangs down the record's left side from a pivot well inside the
 * screen: -16 at rest on the outer left groove, -10 settled to play (about .79R, as in
 * the approved preview), swinging 5 further across the song (the walk is negative because
 * here swinging right is what carries the needle inward) — never at the screen's edge,
 * never long, never reaching across the top.
 */
const val VINYL_ARM_REST_WIDE = -16f
const val VINYL_ARM_PLAY_WIDE = -10f
const val VINYL_ARM_WALK_WIDE = -5f

/** The arm's swing while playing at [progress], needle down: settled, then easing back as the needle walks in. */
fun vinylArmAngle(progress: Float, geometry: VinylGeometry): Float =
    geometry.armPlay - geometry.armWalk * progress.coerceIn(0f, 1f)

/**
 * Where the needle touches for an arm swung [swingDeg] from straight down: one arm's length from
 * the pivot, pointing right and a little down across the top of the record. At rest it sits on
 * the outer groove; playing, it walks in along the upper grooves as the swing eases back.
 */
fun vinylNeedle(swingDeg: Float, geometry: VinylGeometry): VinylPoint {
    val a = Math.toRadians((90f - swingDeg).toDouble())
    return VinylPoint(
        geometry.pivot.x + (cos(a) * geometry.armLength).toFloat(),
        geometry.pivot.y + (sin(a) * geometry.armLength).toFloat(),
    )
}

/** The groove the needle rides at [progress] while playing, as a distance from the record's centre. */
fun vinylGrooveRadius(progress: Float, geometry: VinylGeometry): Float {
    val n = vinylNeedle(vinylArmAngle(progress, geometry), geometry)
    return hypot(n.x - geometry.center.x, n.y - geometry.center.y)
}

/** The label's turn: where it points and how fast it is going, degrees and degrees a second. */
data class VinylSpin(val angleDeg: Float = 0f, val speedDegPerSec: Float = 0f)

/** The label turns 15 degrees a second while playing — one turn every 24 seconds, like a real deck. */
const val VINYL_FULL_SPEED = 15f

/**
 * The spin [dtMs] later. Playing spins it up over about two thirds of a second, pausing lets it
 * coast down a little slower, and the angle only ever moves by the speed it actually had — so
 * resuming picks up exactly where the coast left it, never jumping. With the system's animations
 * off ([reducedMotion]) the label stands still at whatever angle it had.
 */
fun advanceVinylSpin(spin: VinylSpin, playing: Boolean, dtMs: Float, reducedMotion: Boolean = false): VinylSpin {
    if (reducedMotion) return spin.copy(speedDegPerSec = 0f)
    val dt = dtMs.coerceIn(0f, 100f) / 1000f
    if (dt == 0f) return spin
    val target = if (playing) VINYL_FULL_SPEED else 0f
    val rate = if (playing) 24f else 18f
    val speed = when {
        spin.speedDegPerSec < target -> minOf(target, spin.speedDegPerSec + rate * dt)
        spin.speedDegPerSec > target -> maxOf(target, spin.speedDegPerSec - rate * dt)
        else -> target
    }
    val angle = (spin.angleDeg + (spin.speedDegPerSec + speed) / 2 * dt) % 360f
    return VinylSpin(angle, speed)
}

/** Clear air wanted between the record's bottom edge and the title under it, dp. */
const val VINYL_BODY_GAP_DP = 20f

/**
 * Most the gaps inside the block may tighten on a short screen (peek/progress/controls/tools tops),
 * dp in all. It has to cover the poster's taller lyric preview (24 dp) on top of a navigation inset
 * already inside the block's measure, or the poster's title creeps up above the other layouts'.
 */
const val VINYL_BODY_MAX_RECLAIM_DP = 38f

/**
 * The tallest layout's block (Poster's, big lyric preview and all) as it usually measures
 * un-tightened, dp, before any navigation inset. The shared title top is figured from this
 * constant — never from the block a layout happens to measure — so Cover, Vinyl and Poster
 * get the identical top by construction: no per-layout input (body measure, preview height,
 * reclaim feedback) can move one layout's title against another's. Figuring the top from each
 * layout's own measure, however normalised, is what kept failing that in CI.
 */
const val SHARED_BLOCK_TALLEST_DP = 390f

/**
 * How much taller that block stands per unit of font scale over 1: its words (title, artist,
 * note, lyric preview, times, output name — about 180 dp of line height in the tallest
 * layout) grow with the listener's text size while its buttons do not. Font scale is the
 * same in every layout, so figuring it in keeps the top identical by construction while a
 * short phone with large text still fits the whole block — with the constant alone the
 * tools row ran off the bottom there, the gaps already tightened to their limit.
 */
const val SHARED_BLOCK_FONT_GROWTH_DP = 180f

/** The tallest block at [fontScale], dp. */
fun sharedBlockTallestDp(fontScale: Float = 1f): Float =
    SHARED_BLOCK_TALLEST_DP + SHARED_BLOCK_FONT_GROWTH_DP * (fontScale - 1f).coerceAtLeast(0f)

/**
 * The one title top every layout shares on a [widthDp] x [heightDp] screen with a
 * [navInsetDp] navigation inset under the block: 20 dp clear of the disc's bottom edge,
 * giving up only what the tallest block (gaps fully tightened, tools row 6 dp above the
 * inset) cannot hold. A function of the screen and the font scale alone — both the same
 * in every layout, so identical in every layout.
 */
fun sharedTitleTopDp(widthDp: Float, heightDp: Float, navInsetDp: Float = 0f, fontScale: Float = 1f): Float {
    if (widthDp <= 0f || heightDp <= 0f) return 0f
    val geo = vinylGeometry(widthDp, heightDp)
    val desiredTop = geo.center.y + geo.radius + VINYL_BODY_GAP_DP
    return minOf(desiredTop, heightDp - (sharedBlockTallestDp(fontScale) + navInsetDp.coerceAtLeast(0f)) + 14f + VINYL_BODY_MAX_RECLAIM_DP)
}

/**
 * Where the block under the artwork (title, artist, lyric peek, seekbar, times, transport, tools)
 * sits in every layout — Cover, Vinyl and Poster share the one place, the vinyl's: its top at
 * [titleTopDp], [shiftDp] further down than the cover height alone puts it, and the gaps inside
 * it tightened by [reclaimDp] in all ([gapFraction] of the most they may tighten) when the
 * screen is too short for the shift alone. The top is figured here, from the un-tightened body,
 * so it holds still while a layout switch re-measures the block (the poster's taller preview
 * arriving, its gaps not yet tightened). Button sizes never change; only the air between rows
 * does, and only as much as the record's bottom edge needs.
 */
data class VinylBodyLayout(val shiftDp: Float, val reclaimDp: Float, val titleTopDp: Float = 0f) {
    val gapFraction: Float get() = (reclaimDp / VINYL_BODY_MAX_RECLAIM_DP).coerceIn(0f, 1f)
}

/** One gap inside the block, tightened from [baseDp] toward [minDp] by [layout]'s fraction. */
fun vinylGapDp(baseDp: Float, minDp: Float, layout: VinylBodyLayout): Float =
    baseDp - (baseDp - minDp) * layout.gapFraction

/**
 * The shared block's placement on a [widthDp] x [heightDp] screen whose block measures [bodyDp]
 * tall with [currentReclaimDp] of gap-tightening already in that measure. The cover height alone
 * puts the block's top at the shown cover height + 16, which on a tall phone leaves the title
 * touching the record's bottom edge (and under the poster's taller hero) while empty space sits
 * under the tools row. Here the block moves down until its top is [VINYL_BODY_GAP_DP] clear of
 * the disc — the same top in Cover, Vinyl and Poster, whatever each block measures, the poster's
 * taller lyric preview absorbed by its gaps tightening a little more. The top itself comes
 * from [sharedTitleTopDp] — the screen and the navigation inset alone, no per-layout input —
 * so it is identical in Cover, Vinyl and Poster by construction, on the first frame and after
 * every re-measure; the hero, capped at that top, never runs over the words. Only the gaps
 * answer to this layout's measure: they tighten by however much this block overruns the
 * screen's bottom from the shared top. Working from the un-tightened body height keeps that
 * stable frame to frame: re-measuring with the returned reclaim gives the same layout back.
 */
fun vinylBodyLayout(widthDp: Float, heightDp: Float, bodyDp: Float, currentReclaimDp: Float, navInsetDp: Float = 0f, fontScale: Float = 1f): VinylBodyLayout {
    if (widthDp <= 0f || heightDp <= 0f) return VinylBodyLayout(0f, 0f)
    val titleTop = sharedTitleTopDp(widthDp, heightDp, navInsetDp, fontScale)
    // the body as it measures with no tightening, so the current gaps don't feed back into the
    // answer; not measured yet, the block as it usually measures stands in
    val body0 = if (bodyDp <= 0f) sharedBlockTallestDp(fontScale) - 24f
        else bodyDp + currentReclaimDp.coerceIn(0f, VINYL_BODY_MAX_RECLAIM_DP)
    // the tools row's bottom from that top, kept 6 dp above the screen's bottom edge
    // (a nav inset inside the measure cancels out)
    val overrun = titleTop + body0 - 20f - (heightDp - 6f)
    val reclaim = overrun.coerceIn(0f, VINYL_BODY_MAX_RECLAIM_DP)
    // how far down that is from where the cover height alone puts the block, for the record
    val shown0 = minOf((heightDp - body0 - 16f).coerceAtLeast(0f), widthDp + 88f)
    val shift = (titleTop - (shown0 + 16f)).coerceAtLeast(0f)
    return VinylBodyLayout(shift, reclaim, titleTop)
}

/** The spin, kept by Now playing so opening lyrics or the queue and coming back does not restart the turn. */
class VinylSpinState {
    var spin by mutableStateOf(VinylSpin())
}

private val Lime = Color(0xFFC6FF3D)

/**
 * The disc's face as one bitmap: sweep-lit black vinyl, hundreds of fine grooves, smoother track
 * bands and a polished rim. Rendered once per size and cached — the disc never turns, only the
 * cover label on it does, so nothing here is redrawn per frame.
 */
private val discTextures = LruCache<Int, ImageBitmap>(2)

private fun discTexture(edge: Int): ImageBitmap {
    discTextures.get(edge)?.let { return it }
    val bitmap = ImageBitmap(edge, edge)
    val r = edge / 2f
    val c = Offset(r, r)
    CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(bitmap), Size(edge.toFloat(), edge.toFloat())) {
        // the face: black vinyl under a sweep of room light, bright wedges opposite each other
        drawCircle(
            Brush.sweepGradient(
                listOf(
                    Color(0xFF26282E), Color(0xFF0B0B0D), Color(0xFF17181C), Color(0xFF050506),
                    Color(0xFF2A2C33), Color(0xFF0B0B0D), Color(0xFF141519), Color(0xFF26282E),
                ),
                center = c,
            ),
            r, c,
        )
        // a soft falloff so the rim reads darker than the middle, like a real pressing
        drawCircle(
            Brush.radialGradient(
                listOf(Color.Transparent, Color.Transparent, Color.Black.copy(alpha = .38f)),
                center = c, radius = r,
            ),
            r, c,
        )
        // fine grooves from just outside the label to the rim; each ring's brightness breathes a
        // little (deterministic pseudo-noise) so the surface reads as cut, not flat
        var i = 0
        val rings = 170
        while (i <= rings) {
            val gr = r * (.555f + i * (.415f / rings))
            val n = kotlin.math.abs(sin(i * 12.9898f) * 43758.5453f) % 1f
            val light = .02f + .05f * n
            drawCircle(
                if (i % 2 == 0) Color.White.copy(alpha = light) else Color.Black.copy(alpha = light + .06f),
                gr, c, style = Stroke(width = maxOf(.7f, r * .0018f)),
            )
            i++
        }
        // track bands: smoother, darker stretches with a polished edge line
        for (band in listOf(.64f, .75f, .86f)) {
            drawCircle(Color.Black.copy(alpha = .30f), r * band, c, style = Stroke(width = r * .018f))
            drawCircle(Color.White.copy(alpha = .11f), r * (band + .010f), c, style = Stroke(width = maxOf(.8f, r * .0022f)))
            drawCircle(Color.White.copy(alpha = .05f), r * (band - .010f), c, style = Stroke(width = maxOf(.8f, r * .0022f)))
        }
        // specular sweep: two soft wedges of light across the grooves, many translucent arcs so
        // the falloff is photographic; fixed to the room, it never turns
        val disc = Path().apply { addOval(Rect(c.x - r, c.y - r, c.x + r, c.y + r)) }
        clipPath(disc) {
            for ((base, peak) in listOf(118f to .15f, 298f to .09f)) {
                var k = -26
                while (k <= 26) {
                    val fall = 1f - kotlin.math.abs(k) / 27f
                    drawArc(
                        Color.White.copy(alpha = peak * fall * fall),
                        startAngle = base + k * 1.35f, sweepAngle = 1.6f, useCenter = true,
                        topLeft = c - Offset(r, r), size = Size(2 * r, 2 * r),
                    )
                    k++
                }
            }
        }
        // dead wax just outside the label, then the rim: bright where it catches the light,
        // dark opposite, with MUVYN's lime hairline just inside it
        drawCircle(Color.White.copy(alpha = .06f), r * .545f, c, style = Stroke(width = r * .016f))
        drawArc(
            Color.White.copy(alpha = .50f), startAngle = 150f, sweepAngle = 130f, useCenter = false,
            topLeft = c - Offset(r * .996f, r * .996f), size = Size(2 * r * .996f, 2 * r * .996f),
            style = Stroke(width = maxOf(1f, r * .004f)),
        )
        drawArc(
            Color.Black.copy(alpha = .85f), startAngle = -30f, sweepAngle = 130f, useCenter = false,
            topLeft = c - Offset(r * .996f, r * .996f), size = Size(2 * r * .996f, 2 * r * .996f),
            style = Stroke(width = maxOf(1f, r * .005f)),
        )
        drawCircle(Lime.copy(alpha = .32f), r * .985f, c, style = Stroke(width = maxOf(.8f, r * .0028f)))
    }
    bitmap.prepareToDraw()
    discTextures.put(edge, bitmap)
    return bitmap
}

/**
 * The vinyl deck behind everything else Now playing draws: the record, the cover turning as its
 * label, the tonearm with its needle on the groove. It only animates while it is on screen (Now
 * playing open, cover mode, app in front) and stops once a pause has coasted to rest.
 */
@Composable
fun VinylArt(
    song: Song,
    playing: Boolean,
    position: () -> Long,
    durationMs: Long,
    reducedMotion: Boolean,
    holder: VinylSpinState,
    modifier: Modifier = Modifier,
) {
    var progress by remember { mutableFloatStateOf(vinylProgress(position(), durationMs)) }
    // a seek while paused (or with animations off) still moves the needle: read the place on every recompose
    SideEffect { progress = vinylProgress(position(), durationMs) }
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    val shown by lifecycle.currentStateFlow.collectAsStateWithLifecycle(minActiveState = androidx.lifecycle.Lifecycle.State.CREATED)
    val inFront = shown.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)
    LaunchedEffect(playing, reducedMotion, inFront) {
        if (reducedMotion) {
            holder.spin = advanceVinylSpin(holder.spin, playing = false, dtMs = 0f, reducedMotion = true)
            return@LaunchedEffect
        }
        if (!inFront) return@LaunchedEffect
        var last = withFrameNanos { it }
        while (playing || holder.spin.speedDegPerSec > 0f) {
            val t = withFrameNanos { it }
            val dtMs = (t - last) / 1_000_000f
            last = t
            holder.spin = advanceVinylSpin(holder.spin, playing, dtMs)
            progress = vinylProgress(position(), durationMs)
        }
    }
    // the arm's swing and lift: lifted and at rest before the first play, down on the groove while
    // playing, lifted a touch back when paused; a new song lifts, swings home and settles again
    val wide = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp >
        androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp
    val armRest = if (wide) VINYL_ARM_REST_WIDE else VINYL_ARM_REST
    val armPlay = if (wide) VINYL_ARM_PLAY_WIDE else VINYL_ARM_PLAY
    val armWalk = if (wide) VINYL_ARM_WALK_WIDE else VINYL_ARM_WALK
    val arm = remember { Animatable(armRest) }
    val lift = remember { Animatable(1f) }
    var played by remember { mutableStateOf(false) }
    var previousId by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(song.id, playing, reducedMotion, armRest, armPlay) {
        val changed = previousId != null && previousId != song.id
        previousId = song.id
        val target = when {
            playing -> armPlay
            // paused, the needle lifts a touch back toward its rest angle — the wider swing,
            // up the top of the record, for this short arm
            played -> armPlay + 2f
            else -> armRest
        }
        if (reducedMotion) {
            arm.snapTo(target)
            lift.snapTo(if (playing) 0f else 1f)
        } else {
            if ((!playing || changed) && lift.value < 1f) lift.animateTo(1f, tween(95))
            if (playing && changed) arm.animateTo(armRest, tween(140))
            if (arm.value != target) arm.animateTo(target, tween(if (played) 145 else if (changed) 190 else 330))
            if (playing && lift.value > 0f) lift.animateTo(0f, tween(110))
        }
        if (playing) played = true
    }
    BoxWithConstraints(modifier.clipToBounds()) {
        val geoDp = vinylGeometry(maxWidth.value, maxHeight.value)
        val label = (geoDp.labelRadius * 2).dp
        val density = LocalDensity.current
        val edge = with(density) { (geoDp.radius * 2).dp.roundToPx() }.coerceIn(1, 1024)
        val disc by produceState(discTextures.get(edge), edge) {
            value = discTextures.get(edge) ?: withContext(Dispatchers.Default) { runCatching { discTexture(edge) }.getOrNull() }
        }
        Canvas(Modifier.fillMaxSize()) {
            val g = vinylGeometry(size.width, size.height)
            val c = Offset(g.center.x, g.center.y)
            val r = g.radius
            // cast shadow: soft layers offset down-right, denser near the rim, dissolving outward
            for (i in 12 downTo 1) {
                drawCircle(
                    Color.Black.copy(alpha = .05f),
                    r * (1f + .004f * i), c + Offset(r * .009f * i, r * .014f * i),
                )
            }
            // the record's edge wall under the face, so the disc has thickness
            drawCircle(Color(0xFF050506), r, c + Offset(0f, r * .010f))
            drawCircle(Color(0xFF1A1C20), r, c + Offset(0f, r * .005f))
            val image = disc
            if (image != null) {
                drawImage(
                    image,
                    dstOffset = IntOffset((c.x - r).roundToInt(), (c.y - r).roundToInt()),
                    dstSize = IntSize((2 * r).roundToInt(), (2 * r).roundToInt()),
                )
            } else {
                drawCircle(Color(0xFF111113), r, c)
            }
        }
        // the cover as the label, turning with the record
        Cover(
            song.id, song.thumbnailUrl, song.localThumbPath, label,
            Modifier
                .offset(x = (geoDp.center.x - geoDp.labelRadius).dp, y = (geoDp.center.y - geoDp.labelRadius).dp)
                .graphicsLayer { rotationZ = holder.spin.angleDeg },
            radius = label / 2, label = song.title,
        )
        Canvas(Modifier.fillMaxSize()) {
            val g = vinylGeometry(size.width, size.height)
            val c = Offset(g.center.x, g.center.y)
            val w = size.width
            // the paper label's edge: a soft shadow where paper meets vinyl, a light catch
            // opposite, then the lime ring and the spindle with its metal collar
            drawCircle(Color.Black.copy(alpha = .45f), g.labelRadius + w * .003f, c + Offset(w * .002f, w * .004f), style = Stroke(width = w * .008f))
            drawArc(
                Color.White.copy(alpha = .32f), startAngle = 140f, sweepAngle = 120f, useCenter = false,
                topLeft = c - Offset(g.labelRadius, g.labelRadius), size = Size(2 * g.labelRadius, 2 * g.labelRadius),
                style = Stroke(width = maxOf(1f, w * .003f)),
            )
            drawCircle(Lime.copy(alpha = .85f), g.labelRadius, c, style = Stroke(width = maxOf(1.5f, w * .004f)))
            drawCircle(
                Brush.radialGradient(listOf(Color(0xFF6A7078), Color(0xFF23262B), Color(0xFF0B0B0C)), center = c - Offset(w * .008f, w * .008f), radius = w * .035f),
                g.radius * .030f, c,
            )
            drawCircle(Color(0xFF050506), g.radius * .014f, c)
            drawCircle(Color.White.copy(alpha = .35f), g.radius * .014f, c, style = Stroke(width = maxOf(.8f, w * .002f)))

            // sideways the whole arm — base, tube, headshell — is drawn smaller: at the
            // portrait scale its base and tip read huge against the sideways disc
            val aw = w * if (size.width > size.height) .62f else 1f
            // the tonearm: polished metal tube on a cylinder base, casting its own shadow; the
            // needle walks in with the song while it is down, and the shadow grows as it lifts
            val swing = arm.value - armWalk * progress * (1f - lift.value)
            val needlePoint = vinylNeedle(swing, g)
            val needle = Offset(needlePoint.x, needlePoint.y)
            val pivot = Offset(g.pivot.x, g.pivot.y)
            val dir = (needle - pivot) / g.armLength
            var perp = Offset(-dir.y, dir.x)
            if (perp.y > 0) perp = -perp
            val ctrl = (pivot + needle) / 2f + perp * (g.armLength * .018f)
            fun armPath(shift: Offset) = Path().apply {
                moveTo(pivot.x + shift.x, pivot.y + shift.y)
                quadraticBezierTo(ctrl.x + shift.x, ctrl.y + shift.y, needle.x + shift.x, needle.y + shift.y)
            }
            val shadowShift = Offset(aw * .004f, aw * (.006f + .010f * lift.value))
            for (i in 3 downTo 1) {
                drawPath(
                    armPath(shadowShift * i.toFloat()),
                    Color.Black.copy(alpha = .08f),
                    style = Stroke(width = aw * (.013f + .0025f * i), cap = StrokeCap.Round),
                )
            }
            // counterweight: a stub and a fat metal cylinder behind the base
            val stub = pivot - dir * (aw * .085f)
            drawLine(Color.Black.copy(alpha = .35f), pivot + shadowShift, stub + shadowShift, strokeWidth = aw * .030f, cap = StrokeCap.Round)
            drawLine(
                Brush.linearGradient(listOf(Color(0xFF8B929D), Color(0xFF3A3F47), Color(0xFF14161A)), start = pivot + perp * aw * .02f, end = pivot - perp * aw * .02f),
                pivot, stub, strokeWidth = aw * .026f, cap = StrokeCap.Round,
            )
            drawCircle(
                Brush.radialGradient(listOf(Color(0xFF7D848F), Color(0xFF2B2F36), Color(0xFF101216)), center = stub - Offset(aw * .012f, aw * .012f), radius = aw * .048f),
                aw * .030f, stub,
            )
            drawCircle(Color.White.copy(alpha = .22f), aw * .030f, stub, style = Stroke(width = maxOf(1f, aw * .003f)))
            drawCircle(Color.Black.copy(alpha = .5f), aw * .017f, stub, style = Stroke(width = maxOf(1f, aw * .003f)))
            // the tube: dark underside, mid metal, then a thin bright highlight line along its top
            drawPath(armPath(Offset(0f, aw * .004f)), Color(0xFF20232A), style = Stroke(width = aw * .015f, cap = StrokeCap.Round))
            drawPath(
                armPath(Offset.Zero),
                Brush.linearGradient(listOf(Color(0xFFD7DBE2), Color(0xFF9AA1AD), Color(0xFF6B727E)), start = pivot, end = needle),
                style = Stroke(width = aw * .0125f, cap = StrokeCap.Round),
            )
            drawPath(
                armPath(perp * (aw * .004f)),
                Color.White.copy(alpha = .75f),
                style = Stroke(width = maxOf(1f, aw * .003f), cap = StrokeCap.Round),
            )
            // headshell: black shell along the groove tangent, mirrored with the deck so its lime
            // stripe stays at the end away from the tube; gradient, finger lift and screws flip
            // across the shell with it
            val tangent = Math.toDegrees(atan2((needle.y - c.y).toDouble(), (needle.x - c.x).toDouble())).toFloat() - 90f
            rotate(degrees = tangent, pivot = needle) {
                drawRoundRect(
                    Color.Black.copy(alpha = .40f),
                    topLeft = needle + Offset(-aw * .052f, -aw * .023f), size = Size(aw * .108f, aw * .034f),
                    cornerRadius = CornerRadius(aw * .010f, aw * .010f),
                )
                drawRoundRect(
                    Brush.linearGradient(listOf(Color(0xFF3C414B), Color(0xFF17191E), Color(0xFF0B0C0F)), start = needle + Offset(0f, aw * .018f), end = needle + Offset(0f, -aw * .018f)),
                    topLeft = needle + Offset(-aw * .056f, -aw * .017f), size = Size(aw * .108f, aw * .034f),
                    cornerRadius = CornerRadius(aw * .010f, aw * .010f),
                )
                drawRoundRect(
                    Color.White.copy(alpha = .20f),
                    topLeft = needle + Offset(-aw * .056f, aw * .008f), size = Size(aw * .108f, aw * .009f),
                    cornerRadius = CornerRadius(aw * .007f, aw * .007f),
                )
                drawLine(Color(0xFF9AA1AD), needle + Offset(aw * .026f, aw * .017f), needle + Offset(aw * .046f, aw * .034f), strokeWidth = maxOf(1.5f, aw * .004f), cap = StrokeCap.Round)
                for (sx in listOf(-aw * .036f, -aw * .016f)) {
                    drawCircle(Color(0xFF565D68), aw * .0045f, needle + Offset(sx, 0f))
                    drawCircle(Color.White.copy(alpha = .5f), aw * .0018f, needle + Offset(sx - aw * .0015f, aw * .0015f))
                }
                drawRoundRect(
                    Lime.copy(alpha = .9f),
                    topLeft = needle + Offset(aw * .032f, -aw * .017f), size = Size(aw * .010f, aw * .034f),
                    cornerRadius = CornerRadius(aw * .004f, aw * .004f),
                )
            }
            // the stylus point itself, a bright tip in a dark collar
            drawCircle(Color(0xFF101216), aw * .008f, needle)
            drawCircle(Color.White, aw * .003f, needle)
            // the base: a machined cylinder — plinth shadow, brushed top, inner bearing, lime index dot
            drawCircle(Color.Black.copy(alpha = .45f), aw * .052f, pivot + Offset(aw * .005f, aw * .010f))
            drawCircle(
                Brush.radialGradient(listOf(Color(0xFF565D68), Color(0xFF23262C), Color(0xFF0C0D10)), center = pivot - Offset(aw * .020f, aw * .024f), radius = aw * .09f),
                aw * .050f, pivot,
            )
            drawArc(
                Color.White.copy(alpha = .5f), startAngle = 150f, sweepAngle = 120f, useCenter = false,
                topLeft = pivot - Offset(aw * .050f, aw * .050f), size = Size(aw * .100f, aw * .100f),
                style = Stroke(width = maxOf(1f, aw * .003f)),
            )
            drawCircle(Color(0xFF17191E), aw * .032f, pivot)
            drawCircle(Color.White.copy(alpha = .14f), aw * .032f, pivot, style = Stroke(width = maxOf(1f, aw * .0025f)))
            drawCircle(
                Brush.radialGradient(listOf(Color(0xFF8B929D), Color(0xFF2B2F36)), center = pivot - Offset(aw * .007f, aw * .007f), radius = aw * .026f),
                aw * .014f, pivot,
            )
            drawCircle(Lime, aw * .0055f, pivot + Offset(-aw * .036f, -aw * .036f))
        }
    }
}
