package com.volvasight.muvyn.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.volvasight.muvyn.R
import com.volvasight.muvyn.ui.theme.NeonLime
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.roundToInt

/*
 * The animated splash: MUVYN's own ribbon-M logo on deep black. The system's still splash already shows the same logo;
 * the app's first frame draws it in the same place over the real screen, which is already composed and loading
 * underneath. The ribbon draws itself in from the left, "Move with Music" rises under it, then the whole thing fades
 * into the page. One clock, one Canvas, drawn in the draw step only. It takes no touches: the first touch anywhere
 * ends it and still reaches the app. It plays on a cold start only, never with the system's animations off, and is
 * not seen by screen readers.
 */

/** Where the app opened. Kept for MainActivity's call; the ribbon plays the same over every page. */
enum class SplashPage { HOME, WELCOME }

/** Handed over by MainActivity on a cold start. [icon]: the centre of the system splash's icon, once Android says where it is. */
class SplashStart {
    val icon = mutableStateOf<Offset?>(null)
}

/** Plays on a fresh start of the screen ([fresh]: no saved state), once per process, and never with animations removed. */
fun shouldPlaySplash(fresh: Boolean, playedBefore: Boolean, animationsOff: Boolean) = fresh && !playedBefore && !animationsOff

/** Where parts of the page are, in root pixels. Only written while a splash plays; other features wait for it to end. */
internal object SplashTargets {
    @Volatile var active = false
    val rects = mutableStateMapOf<String, Rect>()
    fun start() { rects.clear(); active = true }
    fun report(key: String, rect: Rect) { if (active) rects[key] = rect }
}

/** Tells the splash where this element is, as [key]. Costs nothing once the splash is over. */
fun Modifier.splashTarget(key: String?): Modifier = if (key == null) this else onGloballyPositioned {
    if (SplashTargets.active) SplashTargets.report(key, Rect(it.localToRoot(Offset.Zero), it.localToRoot(Offset(it.size.width.toFloat(), it.size.height.toFloat()))))
}

// ---- the timeline, in ms ----

internal val SplashEase = CubicBezierEasing(.2f, 0f, 0f, 1f)
internal val SplashDecelerate = CubicBezierEasing(.05f, .7f, .1f, 1f)

internal object SplashTime {
    /** The ribbon has drawn itself in. */
    const val DRAWN = 560f
    /** The tagline has risen. */
    const val TAGLINE = 820f
    /** The fade into the page starts. */
    const val FADE0 = 880f
    const val END = 1180f
    /** Gone after this, whatever the frames did. */
    const val CAP_MS = 2000L
}

internal fun prog(t: Float, from: Float, to: Float) = ((t - from) / (to - from)).coerceIn(0f, 1f)
/** How much of the ribbon is drawn, left to right. */
internal fun logoReveal(t: Float) = SplashEase.transform(prog(t, 0f, SplashTime.DRAWN))
/** The soft lime glow behind the ribbon, growing as it draws. */
internal fun logoGlow(t: Float) = SplashDecelerate.transform(prog(t, 60f, 640f))
/** "Move with Music" fading and rising under the logo. */
internal fun taglineIn(t: Float) = SplashDecelerate.transform(prog(t, 380f, SplashTime.TAGLINE))
/** The whole splash fading into the page under it. */
internal fun endFade(t: Float) = 1f - prog(t, SplashTime.FADE0, SplashTime.END)

private val SplashBg = Color(0xFF101014)
private const val TAGLINE = "Move with Music"

/**
 * Draws the splash over [content] on a cold start ([start] not null). The first touch anywhere ends it and goes on to
 * the app; after that the touch watcher has returned and does nothing. [page] and [name] are kept for the call site;
 * the ribbon plays the same whatever is underneath.
 */
@Composable
fun SplashHost(start: SplashStart?, page: () -> SplashPage?, name: String = "", content: @Composable BoxScope.() -> Unit) {
    var done by rememberSaveable { mutableStateOf(false) }
    val on = start != null && !done
    Box(
        // always the same modifier: taking it off mid-touch would cancel that touch for the app
        Modifier.fillMaxSize().pointerInput(Unit) {
            if (start == null || done) return@pointerInput
            // seen before the app sees it, and not consumed: the app still gets the touch
            awaitPointerEventScope { awaitPointerEvent(PointerEventPass.Initial) }
            done = true
        },
    ) {
        content()
        if (on) SplashOverlay(start!!) { done = true }
    }
}

@Composable
private fun SplashOverlay(start: SplashStart, onDone: () -> Unit) {
    val clock = remember { Animatable(0f) }
    val logo = androidx.compose.ui.graphics.ImageBitmap.imageResource(R.drawable.splash_logo)
    val measurer = rememberTextMeasurer()
    // on in composition, before the page's first layout, so its first positions are heard
    remember { SplashTargets.start() }
    LaunchedEffect(Unit) {
        try {
            withTimeoutOrNull(SplashTime.CAP_MS) {
                clock.animateTo(SplashTime.END, tween(SplashTime.END.toInt(), easing = LinearEasing))
            }
        } finally {
            SplashTargets.active = false
        }
        onDone()
    }
    // no semantics and no pointer input: screen readers and touches go straight to the page under it
    Canvas(Modifier.fillMaxSize()) {
        val t = clock.value
        val fade = endFade(t)
        drawRect(SplashBg, alpha = fade)
        val c = start.icon.value ?: center
        // the system splash shows the icon at 240 dp; drawing the same picture at the same size keeps the handover still
        val side = 240.dp.toPx()
        val glow = logoGlow(t)
        if (glow > 0f) {
            val r = side * .62f * (.7f + .3f * glow)
            drawCircle(
                Brush.radialGradient(listOf(NeonLime.copy(alpha = .20f * glow * fade), Color.Transparent), c, r),
                r, c,
            )
        }
        val reveal = logoReveal(t)
        if (reveal > 0f) {
            val topLeft = Offset(c.x - side / 2, c.y - side / 2)
            scale(.94f + .06f * reveal, c) {
                clipRect(topLeft.x, topLeft.y, topLeft.x + side * reveal, topLeft.y + side) {
                    drawImage(
                        logo,
                        dstOffset = IntOffset(topLeft.x.roundToInt(), topLeft.y.roundToInt()),
                        dstSize = IntSize(side.roundToInt(), side.roundToInt()),
                        alpha = fade,
                    )
                }
            }
        }
        val tag = taglineIn(t)
        if (tag > 0f) {
            val style = TextStyle(color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 2.sp)
            val layout = measurer.measure(TAGLINE, style, constraints = Constraints(maxWidth = size.width.toInt().coerceAtLeast(1)))
            val at = Offset(
                c.x - layout.size.width / 2f,
                c.y + side * .30f + (1f - tag) * 14.dp.toPx(),
            )
            drawText(layout, topLeft = at, alpha = tag * fade)
        }
        // a thin lime line under the tagline, drawn with the ribbon's own progress
        val lineW = 56.dp.toPx() * reveal
        if (lineW > 0f) {
            drawRect(
                NeonLime,
                Offset(c.x - lineW / 2, c.y + side * .30f + 34.dp.toPx()),
                Size(lineW, 3.dp.toPx()),
                alpha = tag * fade,
            )
        }
    }
}
