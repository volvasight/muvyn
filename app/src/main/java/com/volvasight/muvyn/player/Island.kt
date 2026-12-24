package com.volvasight.muvyn.player

import android.animation.ValueAnimator
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.view.Choreographer
import android.view.Gravity
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.URL
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * The island, following the mechanism studied in Tepi (odlaver, MIT — pattern
 * studied, code MUVYN's own): one overlay window hugging the front camera,
 * spring-animated edges, a neck that stays on the lens while the lyric row /
 * mini player hangs below the status bar, content that fades only once the
 * shape has mostly arrived, and drags that follow the finger with an
 * exponential pull. At rest it shrinks to a small visible pill hugging
 * the camera (cover + lime dot) and stays there, tappable, while a song
 * plays minimized. MUVYN only has the plain overlay window (Tepi can use the
 * accessibility one, above the status bar), so the touch area reaches well
 * below and beside the visible pill — taps in the status-bar strip can be
 * eaten by System UI. One switch, one permission, no accessibility. It reads
 * MUVYN's own player directly instead of other apps' notifications.
 */
data class IslandUi(
    val title: String? = null,
    val artist: String = "",
    val line: String? = null,
    val nextLine: String? = null,
    val playing: Boolean = false,
    val coverUrl: String? = null,
    val micOn: Boolean = false,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
)

/** Rest = small visible pill on the camera; Pill = lyric row awake; Expanded = mini player. */
enum class IslandMode { Rest, Pill, Expanded }

/** Tap: rest wakes to the lyric row, row opens the mini player, player rests. */
fun islandTap(mode: IslandMode): IslandMode = when (mode) {
    IslandMode.Rest -> IslandMode.Pill
    IslandMode.Pill -> IslandMode.Expanded
    IslandMode.Expanded -> IslandMode.Rest
}

/** Swipe down expands straight to the mini player. */
fun islandSwipeDown(mode: IslandMode): IslandMode = IslandMode.Expanded

/** Swipe up always puts it back to the small camera pill. */
fun islandSwipeUp(mode: IslandMode): IslandMode = IslandMode.Rest

/** A new song wakes the island; an open mini player keeps its size. */
fun islandSongChanged(mode: IslandMode): IslandMode =
    if (mode == IslandMode.Expanded) IslandMode.Expanded else IslandMode.Pill

/** A new sung line wakes a resting island, but never shrinks an open one. */
fun islandLineChanged(mode: IslandMode): IslandMode = islandSongChanged(mode)

/** ValueAnimator.areAnimatorsEnabled is API 26; before that, assume enabled. */
private fun animatorsEnabled(): Boolean =
    Build.VERSION.SDK_INT < 26 || ValueAnimator.areAnimatorsEnabled()

/** Lyric row rests only after a long pause (Tepi: compact lives while
 *  playing, +20s after pause) — never while a song is playing. */
const val ISLAND_REST_MS = 20_000L

fun islandPillRestsAfterMs(playing: Boolean): Long? =
    if (playing) null else ISLAND_REST_MS

/** Tepi panel sizes: thin 4dp bar, small icons, 64dp button spacing. */
const val ISLAND_SEEK_TRACK_DP = 4
const val ISLAND_ICON_DP = 22
const val ISLAND_PLAY_ICON_DP = 28
const val ISLAND_BUTTON_GAP_DP = 64

/** Idle time before an open mini player rests (Tepi's panel default: 9s). */
const val ISLAND_PANEL_REST_MS = 9_000L

/** Resting pill: Tepi's proportions, ~30dp tall and 2.2x as wide. */
const val ISLAND_REST_HEIGHT_DP = 30
const val ISLAND_REST_WIDTH_DP = 66

/** Fixed awake width: the island never resizes with the lyric. */
const val ISLAND_FIXED_WIDTH_DP = 340

/** Lyric pill is smaller than the panel, like Tepi's compact row. */
const val ISLAND_PILL_WIDTH_DP = 320

/** Tepi's lyric row is 32dp: one line only, never two. */
const val ISLAND_PILL_LYRIC_HEIGHT_DP = 32

/** Base lyric size; long lines shrink from here until they fit one line. */
const val ISLAND_PILL_TEXT_SP = 13.5f
const val ISLAND_PILL_MIN_TEXT_SP = 8f

/** Pure OLED black body, like Tepi — never a washed-out near-black. */
const val ISLAND_BODY_COLOR = 0xFF000000.toInt()

/** One still line (Kyra v0.1.70 screenshot vs Tepi): whitespace tidied,
 *  never wrapped, never a marquee. Long lines fit by shrinking the font. */
fun islandPillLyric(text: String): String = text.trim().replace(Regex("\\s+"), " ")

/** Font size that fits [measuredPx] (measured at [baseSp]) into
 *  [availablePx] on one line, shrinking only, floored for readability. */
fun islandPillTextSizeSp(measuredPx: Float, availablePx: Float, baseSp: Float): Float {
    if (measuredPx <= 0f || availablePx <= 0f || measuredPx <= availablePx) return baseSp
    return max(ISLAND_PILL_MIN_TEXT_SP, baseSp * availablePx / measuredPx)
}

/** The island body never fades away: Rest stays visible on the camera. */
fun islandBodyAlpha(mode: IslandMode): Float = 1f

/** Wake ring strength, mirroring the in-app WakeGlow: a flash when the call
 *  is heard, then breathing while the command window is open; the Penanda
 *  panggilan switch turns both off, and it stops with the window. */
fun islandWakeRingStrength(enabled: Boolean, flash: Float, awaiting: Boolean, breath: Float): Float =
    if (!enabled) 0f else max(flash.coerceIn(0f, 1f), if (awaiting) breath.coerceIn(0f, 1f) else 0f)

/** Touch window padding (side, below) in dp. Rest reaches far below the
 *  camera pill: taps in the status-bar strip are eaten by System UI, so the
 *  wake-up target has to live underneath it (Kyra v0.1.67 video). */
fun islandTouchPadsDp(mode: IslandMode): Pair<Int, Int> = when (mode) {
    IslandMode.Rest -> 56 to 96
    IslandMode.Pill -> 36 to 64
    IslandMode.Expanded -> 16 to 24
}

/** The sung + next line for a playhead, from timed lines or plain fallback. */
fun islandFeedLines(
    timed: List<Pair<Long, String>>,
    plain: List<String>,
    atMs: Long,
): Pair<String?, String?> {
    if (timed.isEmpty()) {
        val lines = plain.map { it.trim() }.filter { it.isNotEmpty() }
        return lines.getOrNull(0) to lines.getOrNull(1)
    }
    val idx = timed.indexOfLast { it.first <= atMs }.coerceAtLeast(0)
    fun clean(i: Int) = timed.getOrNull(i)?.second?.trim()?.takeIf { it.isNotEmpty() }
    return clean(idx) to clean(idx + 1)
}

/** What to do when the switch and Android's overlay permission are checked. */
enum class IslandStartDecision { Start, Stop, WaitForPermission }

fun islandStartDecision(enabled: Boolean, canDraw: Boolean): IslandStartDecision = when {
    !enabled -> IslandStartDecision.Stop
    canDraw -> IslandStartDecision.Start
    else -> IslandStartDecision.WaitForPermission
}

object Island {
    val ui = MutableStateFlow(IslandUi())
    var onToggle: () -> Unit = {}
    var onNext: () -> Unit = {}
    var onPrevious: () -> Unit = {}
    var onMic: () -> Unit = {}
    var onSeek: (Long) -> Unit = {}
    /** True while MUVYN itself is in front: the island hides, it is for minimize. */
    val foreground = MutableStateFlow(true)
    /** Full voice wake marker, forwarded live from FullVoiceSession by the
     *  app screen: each new count pulses the island ring once, [wakeAwaiting]
     *  keeps it breathing through the command window, [wakeGlow] is the
     *  Penanda panggilan switch. */
    val wakePulse = MutableStateFlow(0)
    val wakeAwaiting = MutableStateFlow(false)
    val wakeGlow = MutableStateFlow(true)
    var onClose: () -> Unit = {}

    fun canDraw(context: Context): Boolean = Settings.canDrawOverlays(context)

    fun start(context: Context) {
        if (!canDraw(context)) return
        runCatching { context.startService(Intent(context, IslandService::class.java)) }
    }

    fun startIfAllowed(context: Context, enabled: Boolean): IslandStartDecision {
        val decision = islandStartDecision(enabled, canDraw(context))
        when (decision) {
            IslandStartDecision.Start -> start(context)
            IslandStartDecision.Stop -> stop(context)
            IslandStartDecision.WaitForPermission -> Unit
        }
        return decision
    }

    fun stop(context: Context) {
        runCatching { context.stopService(Intent(context, IslandService::class.java)) }
    }
}

/** Damped spring, integrated per frame like Tepi's; slight overshoot. */
private class IslandSpring(var value: Float, private val eps: Float) {
    var target = value
    var velocity = 0f
        private set
    private var stiffness = 380f
    private var damping = 32f

    fun to(x: Float, k: Float, c: Float) {
        target = x; stiffness = k; damping = c
    }

    fun snap(x: Float) {
        value = x; target = x; velocity = 0f
    }

    fun push(speed: Float) {
        velocity += speed
    }

    fun step(dt: Float): Boolean {
        var left = dt
        while (left > 0f) {
            val h = min(left, 1f / 240f)
            velocity += (stiffness * (target - value) - damping * velocity) * h
            value += velocity * h
            left -= h
        }
        if (abs(target - value) < eps && abs(velocity) < eps * 10f) {
            value = target; velocity = 0f; return false
        }
        return true
    }
}

private data class IslandGeom(val x: Float, val y: Float, val w: Float, val h: Float)

/** One unified body (Tepi's Contour.outline pattern, MIT, code MUVYN's own):
 *  camera neck, concave fillet shoulders, and lyric/panel body are a single
 *  path — never a separate camera pill floating above a separate lyric bar. */
private class IslandCard(context: Context) : FrameLayout(context) {
    var neckWidth = 0f
    var splitY = 0f
    var bottomRadius = 0f
    var fillet = 0f
    /** 0..1 lime wake ring around the body (Full voice heard its name). */
    var wakeRing = 0f
        set(v) { if (field != v) { field = v; invalidate() } }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ISLAND_BODY_COLOR }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
    }
    private val path = android.graphics.Path()
    private val rect = RectF()

    init { setWillNotDraw(false) }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val neck = min(neckWidth, w)
        val nl = (w - neck) / 2f; val nr = nl + neck
        val split = splitY.coerceIn(0f, h)
        val bodyH = h - split
        if (bodyH < 1f || w - neck < 2f || split < 1f) {
            rect.set(0f, 0f, w, h)
            canvas.drawRoundRect(rect, h / 2f, h / 2f, paint)
            drawWakeRing(canvas) { inset ->
                rect.set(inset, inset, w - inset, h - inset)
                canvas.drawRoundRect(rect, (h - 2 * inset) / 2f, (h - 2 * inset) / 2f, ringPaint)
            }
            super.onDraw(canvas); return
        }
        val k = 0.5522848f
        val rb = min(bottomRadius, min(w, bodyH) / 2f)
        val shoulder = (w - neck) / 2f
        val f = min(fillet, min(shoulder - rb, split / 2f)).coerceAtLeast(0f)
        val rt = min(neck / 2f, split - f).coerceAtLeast(0f)
        path.rewind()
        path.moveTo(nl + rt, 0f)
        path.lineTo(nr - rt, 0f)
        path.cubicTo(nr - rt + k * rt, 0f, nr, rt - k * rt, nr, rt)
        path.lineTo(nr, split - f)
        if (f > 0f) path.cubicTo(nr, split - f + k * f, nr + f - k * f, split, nr + f, split)
        path.lineTo(w - rb, split)
        path.cubicTo(w - rb + k * rb, split, w, split + rb - k * rb, w, split + rb)
        path.lineTo(w, h - rb)
        path.cubicTo(w, h - rb + k * rb, w - rb + k * rb, h, w - rb, h)
        path.lineTo(rb, h)
        path.cubicTo(rb - k * rb, h, 0f, h - rb + k * rb, 0f, h - rb)
        path.lineTo(0f, split + rb)
        path.cubicTo(0f, split + rb - k * rb, rb - k * rb, split, rb, split)
        path.lineTo(nl - f, split)
        if (f > 0f) path.cubicTo(nl - f + k * f, split, nl, split - f + k * f, nl, split - f)
        path.lineTo(nl, rt)
        path.cubicTo(nl, rt - k * rt, nl + rt - k * rt, 0f, nl + rt, 0f)
        path.close()
        canvas.drawPath(path, paint)
        // layered lime strokes just inside the unified outline, brightest
        // at the edge like the in-app edge glow
        drawWakeRing(canvas) { canvas.drawPath(path, ringPaint) }
        super.onDraw(canvas)
    }

    /** Three lime layers; [draw] strokes the body outline at an inset. */
    private fun drawWakeRing(canvas: Canvas, draw: (Float) -> Unit) {
        val strength = wakeRing.coerceIn(0f, 1f)
        if (strength <= 0f) return
        val density = resources.displayMetrics.density
        listOf(9f to 0.18f, 5f to 0.38f, 2.5f to 0.95f).forEach { (widthDp, alpha) ->
            ringPaint.strokeWidth = widthDp * density
            ringPaint.color = Color.argb(
                (255 * alpha * strength).toInt(), 198, 255, 61,
            )
            draw(widthDp * density / 2f)
        }
    }
}

/** Root that lets controls be tapped but captures vertical island drags. */
private class IslandTouchRoot(context: Context) : FrameLayout(context) {
    var handler: ((MotionEvent, Boolean) -> Boolean)? = null

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean =
        handler?.invoke(event, true) ?: false

    override fun onTouchEvent(event: MotionEvent): Boolean =
        handler?.invoke(event, false) ?: super.onTouchEvent(event)
}

/** Vector transport/mic icons drawn like the player's, never emoji glyphs. */
private class IslandIconView(context: Context, private val kind: String) : View(context) {
    var tint: Int = Color.WHITE
        set(v) { field = v; invalidate() }
    var playingIcon: Boolean = false
        set(v) { field = v; invalidate() }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = android.graphics.Path()
    private val rect = RectF()
    override fun onDraw(canvas: Canvas) {
        val cx = width / 2f; val cy = height / 2f
        val box = min(width - paddingLeft - paddingRight, height - paddingTop - paddingBottom)
        val u = box / 28f // 28dp design grid, Tepi play size
        paint.color = tint; paint.style = Paint.Style.FILL
        fun tri(x: Float, dir: Float) {
            path.reset()
            path.moveTo(cx + x * u, cy - 8f * u)
            path.lineTo(cx + x * u, cy + 8f * u)
            path.lineTo(cx + (x + 11f * dir) * u, cy)
            path.close(); canvas.drawPath(path, paint)
        }
        when (kind) {
            "prev" -> { canvas.drawRect(cx - 11f*u, cy - 8f*u, cx - 8f*u, cy + 8f*u, paint); tri(8f, -1f) }
            "next" -> { canvas.drawRect(cx + 8f*u, cy - 8f*u, cx + 11f*u, cy + 8f*u, paint); tri(-8f, 1f) }
            "play" -> if (playingIcon) {
                canvas.drawRect(cx - 7f*u, cy - 9f*u, cx - 2.5f*u, cy + 9f*u, paint)
                canvas.drawRect(cx + 2.5f*u, cy - 9f*u, cx + 7f*u, cy + 9f*u, paint)
            } else tri(-6f, 1f)
            "mic" -> {
                paint.style = Paint.Style.STROKE; paint.strokeWidth = 2.2f * u
                paint.strokeCap = Paint.Cap.ROUND
                rect.set(cx - 4.5f*u, cy - 11f*u, cx + 4.5f*u, cy + 3f*u)
                canvas.drawRoundRect(rect, 4.5f*u, 4.5f*u, paint)
                rect.set(cx - 8f*u, cy - 5f*u, cx + 8f*u, cy + 7f*u)
                canvas.drawArc(rect, 0f, 180f, false, paint)
                canvas.drawLine(cx, cy + 7f*u, cx, cy + 11f*u, paint)
                canvas.drawLine(cx - 4f*u, cy + 11f*u, cx + 4f*u, cy + 11f*u, paint)
            }
        }
    }
}

class IslandService : Service() {
    private var window: WindowManager? = null
    private var root: IslandTouchRoot? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var watching: Job? = null
    private var mode = IslandMode.Pill
    private var lastTitle: String? = null
    private var lastLine: String? = null
    private var keptLine: String? = null
    private var keptNext: String? = null
    private var coverFor: String? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (root == null) show()
        return START_STICKY
    }

    /** The front camera's rect on the top edge, or null when there is no cutout. */
    private fun cameraRect(wm: WindowManager): Rect? {
        if (Build.VERSION.SDK_INT < 29) return null
        val cut = if (Build.VERSION.SDK_INT >= 30) {
            runCatching { wm.maximumWindowMetrics.windowInsets.displayCutout }.getOrNull()
        } else {
            @Suppress("DEPRECATION")
            runCatching { wm.defaultDisplay.cutout }.getOrNull()
        } ?: return null
        val top = Rect(cut.boundingRectTop)
        if (top.isEmpty) return null
        if (Build.VERSION.SDK_INT >= 31) {
            runCatching { cut.cutoutPath }.getOrNull()?.let { path ->
                val bounds = RectF()
                path.computeBounds(bounds, true)
                val narrowed = RectF(top)
                if (narrowed.intersect(bounds)) {
                    top.set(
                        narrowed.left.toInt(), narrowed.top.toInt(),
                        narrowed.right.toInt(), narrowed.bottom.toInt(),
                    )
                }
            }
        }
        return top
    }

    private fun statusBarHeight(): Int {
        val id = resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (id != 0) resources.getDimensionPixelSize(id) else 0
    }

    private fun show() {
        val wm = getSystemService(WindowManager::class.java) ?: return
        window = wm
        val density = resources.displayMetrics.density
        fun dp(v: Float) = v * density
        fun dpi(v: Int) = (v * density).toInt()
        val screenW = resources.displayMetrics.widthPixels.toFloat()

        // Tepi's Screen.shape(): pad 5dp around the lens, pill at least 30dp
        // tall centred on the lens, rest 2.2x as wide as tall.
        val pad = dp(5f)
        val camera = cameraRect(wm)
        val hole: RectF = if (camera != null) {
            val h = RectF(camera)
            // a tall strip from the edge is the lens inside it, not the lens
            if (h.top <= 1f && h.height() > h.width() * 1.4f) {
                val rr = h.width() / 2f
                val cy = h.height() / 2f
                h.set(h.centerX() - rr, cy - rr, h.centerX() + rr, cy + rr)
            }
            h
        } else {
            val top = max(dp(4f), (statusBarHeight() - dp(30f)) / 2f)
            RectF(screenW / 2f - dp(10f), top + pad, screenW / 2f + dp(10f), top + dp(30f) - pad)
        }
        val pillH = max(hole.bottom + pad - max(0f, hole.top - pad), dp(30f))
        val pillTop = max(0f, hole.centerY() - pillH / 2f)
        val pillBottom = pillTop + pillH
        val centreX = hole.centerX()
        val restW = pillH * 2.2f
        val statusBottom = max(pillBottom, statusBarHeight().toFloat())
        val split = statusBottom - pillTop // neck height inside the card

        fun label(size: Float, alpha: Int = 255) = TextView(this).apply {
            setTextColor(Color.argb(alpha, 255, 255, 255)); textSize = size; maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        fun cover(sizeDp: Int, radiusDp: Int = 8) = ImageView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dpi(sizeDp), dpi(sizeDp))
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = GradientDrawable().apply {
                cornerRadius = dpi(radiusDp).toFloat(); setColor(Color.argb(255, 42, 42, 50))
            }
            clipToOutline = true
        }
        val controls = ArrayList<View>()
        fun control(glyph: String, action: () -> Unit) = TextView(this).apply {
            text = glyph; setTextColor(Color.WHITE); textSize = 20f
            gravity = Gravity.CENTER
            setPadding(dpi(16), dpi(8), dpi(16), dpi(8))
            setOnClickListener { action() }
            controls.add(this)
        }

        // wings beside the lens, shared by rest and the lyric row
        fun wings(coverView: ImageView, dot: View) = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dpi(5), 0, dpi(9), 0)
            addView(coverView)
            addView(View(this@IslandService), LinearLayout.LayoutParams(0, 1, 1f))
            addView(dot)
        }
        fun limeDot() = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(dpi(7), dpi(7))
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL; setColor(Color.argb(255, 198, 255, 61))
            }
        }

        val restCover = cover(20, 10)
        val restDot = limeDot()
        val rest = FrameLayout(this).apply {
            addView(
                wings(restCover, restDot),
                FrameLayout.LayoutParams(restW.toInt(), pillH.toInt(), Gravity.TOP or Gravity.CENTER_HORIZONTAL),
            )
        }

        // lyric row: wings on the lens, the sung line in a row below the bar
        val pillCover = cover(20, 10)
        val pillDot = limeDot()
        val pillText = label(ISLAND_PILL_TEXT_SP).apply {
            gravity = Gravity.CENTER
            setPadding(dpi(12), 0, dpi(12), 0)
            // one still line like Tepi: long lines shrink to fit, never
            // wrap to two lines and never run as a marquee
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setSingleLine(true)
            typeface = android.graphics.Typeface.DEFAULT_BOLD
        }
        val pill = FrameLayout(this).apply {
            addView(
                wings(pillCover, pillDot),
                FrameLayout.LayoutParams(restW.toInt(), pillH.toInt(), Gravity.TOP or Gravity.CENTER_HORIZONTAL),
            )
            addView(
                pillText,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, dpi(ISLAND_PILL_LYRIC_HEIGHT_DP),
                    Gravity.TOP or Gravity.CENTER_HORIZONTAL,
                ).apply { topMargin = split.toInt() },
            )
        }

        val bigCover = cover(48)
        val title = label(16f)
        val artist = label(13f, 180)
        val line = label(14f).apply {
            setTextColor(Color.argb(255, 198, 255, 61)); gravity = Gravity.CENTER
            ellipsize = android.text.TextUtils.TruncateAt.END; setSingleLine(true)
        }
        val nextLine = label(13f, 160).apply {
            gravity = Gravity.CENTER
            ellipsize = android.text.TextUtils.TruncateAt.END; setSingleLine(true)
        }
        // Tepi-sized transport: plain vector icons, 64dp spacing, no big
        // circles; mic is the player's mic outline, lime while listening
        fun iconButton(kind: String, iconDp: Int, action: () -> Unit) =
            IslandIconView(this, kind).apply {
                layoutParams = LinearLayout.LayoutParams(dpi(48), dpi(48)).apply {
                    leftMargin = dpi((ISLAND_BUTTON_GAP_DP - 48) / 2)
                    rightMargin = dpi((ISLAND_BUTTON_GAP_DP - 48) / 2)
                }
                setPadding(dpi((48 - iconDp) / 2), dpi((48 - iconDp) / 2),
                    dpi((48 - iconDp) / 2), dpi((48 - iconDp) / 2))
                contentDescription = kind
                setOnClickListener { action() }
                controls.add(this)
            }
        val playPause = iconButton("play", ISLAND_PLAY_ICON_DP) { Island.onToggle() }
        val mic = iconButton("mic", ISLAND_ICON_DP) { Island.onMic() }
        val seek = SeekBar(this).apply {
            max = 1000
            progressDrawable = android.graphics.drawable.LayerDrawable(
                arrayOf(
                    GradientDrawable().apply {
                        cornerRadius = dpi(2).toFloat()
                        setColor(Color.argb(70, 255, 255, 255))
                    },
                    android.graphics.drawable.ClipDrawable(
                        GradientDrawable().apply {
                            cornerRadius = dpi(2).toFloat()
                            setColor(Color.argb(255, 198, 255, 61))
                        },
                        Gravity.LEFT,
                        android.graphics.drawable.ClipDrawable.HORIZONTAL,
                    ),
                )
            ).apply {
                setId(0, android.R.id.background)
                setId(1, android.R.id.progress)
                if (Build.VERSION.SDK_INT >= 23) {
                    setLayerHeight(0, dpi(ISLAND_SEEK_TRACK_DP))
                    setLayerHeight(1, dpi(ISLAND_SEEK_TRACK_DP))
                    setLayerGravity(0, Gravity.CENTER_VERTICAL)
                    setLayerGravity(1, Gravity.CENTER_VERTICAL)
                }
            }
            thumb = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.argb(255, 198, 255, 61))
                setSize(dpi(12), dpi(12))
            }
            setPadding(dpi(2), dpi(4), dpi(2), dpi(4))
            controls.add(this)
        }
        var seeking = false
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                if (fromUser) {
                    val d = Island.ui.value.durationMs
                    if (d > 0) Island.onSeek(d * progress / 1000)
                }
            }
            override fun onStartTrackingTouch(bar: SeekBar) { seeking = true }
            override fun onStopTrackingTouch(bar: SeekBar) { seeking = false }
        })
        fun clock(ms: Long): String {
            val t = (ms / 1000).coerceAtLeast(0)
            return "%d:%02d".format(t / 60, t % 60)
        }
        val seekPos = label(11f, 170)
        val seekDur = label(11f, 170).apply { gravity = Gravity.END }
        val expanded = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            // panel body starts below the status bar, like Tepi's frame
            setPadding(dpi(16), (split + dp(12f)).toInt(), dpi(16), dpi(12))
            addView(LinearLayout(this@IslandService).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                addView(bigCover)
                addView(LinearLayout(this@IslandService).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dpi(12), 0, 0, 0)
                    addView(title); addView(artist)
                }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                addView(control("✕") { Island.onClose(); stopSelf() }.apply { textSize = 16f })
            })
            addView(seek, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dpi(20),
            ).apply { topMargin = dpi(6) })
            addView(LinearLayout(this@IslandService).apply {
                orientation = LinearLayout.HORIZONTAL
                addView(seekPos, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                addView(seekDur, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            })
            addView(LinearLayout(this@IslandService).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
                addView(iconButton("prev", ISLAND_ICON_DP) { Island.onPrevious() })
                addView(playPause)
                addView(iconButton("next", ISLAND_ICON_DP) { Island.onNext() })
                addView(mic)
            }.apply { setPadding(0, dpi(6), 0, dpi(2)) })
            addView(line.apply {
                setPadding(0, dpi(8), 0, 0)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, dpi(28),
                )
            })
            addView(nextLine.apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, dpi(24),
                )
            })
        }

        val card = IslandCard(this).apply {
            neckWidth = restW
            splitY = split
            bottomRadius = dp(18f)
            addView(rest, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
            addView(pill, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
            addView(expanded, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT))
        }
        val box = IslandTouchRoot(this).apply {
            addView(card, FrameLayout.LayoutParams(dpi(ISLAND_REST_WIDTH_DP), pillH.toInt()))
        }
        root = box

        val type = if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE
        val params = WindowManager.LayoutParams(
            1, 1, type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.LEFT
            if (Build.VERSION.SDK_INT >= 30) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                fitInsetsTypes = 0
            } else if (Build.VERSION.SDK_INT >= 28) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }

        fun geomFor(m: IslandMode): IslandGeom = when (m) {
            IslandMode.Rest -> IslandGeom(centreX - restW / 2f, pillTop, restW, pillH)
            // fixed size, lyric fits inside: never follows the line's length
            IslandMode.Pill -> {
                val w = min(screenW - dp(16f), dp(ISLAND_PILL_WIDTH_DP.toFloat()))
                IslandGeom(centreX - w / 2f, pillTop, w, split + dp(ISLAND_PILL_LYRIC_HEIGHT_DP.toFloat()))
            }
            IslandMode.Expanded -> {
                val w = min(screenW - dp(16f), dp(ISLAND_FIXED_WIDTH_DP.toFloat()))
                expanded.measure(
                    View.MeasureSpec.makeMeasureSpec(w.toInt(), View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
                )
                IslandGeom(centreX - w / 2f, pillTop, w, expanded.measuredHeight.toFloat())
            }
        }

        // springs per edge, Tepi's tunes: open wide 340/29, tall 300/29, close 420/41
        val sx = IslandSpring(centreX - restW / 2f, 0.3f)
        val sy = IslandSpring(pillTop, 0.3f)
        val sw = IslandSpring(restW, 0.3f)
        val sh = IslandSpring(pillH, 0.3f)
        val contentA = IslandSpring(0f, 0.004f)
        val press = IslandSpring(1f, 0.001f)
        var shownMode = mode
        var target = geomFor(mode)
        // wake ring: flash timeline + breathing, same timing as WakeGlow
        var wakeFlashAt = 0L
        var wakeSeen = Island.wakePulse.value
        fun wakeStrength(now: Long): Float {
            val elapsed = if (wakeFlashAt == 0L) Long.MAX_VALUE else now - wakeFlashAt
            val flash = when {
                elapsed < 180L -> elapsed / 180f
                elapsed < 600L -> 1f - (elapsed - 180L) / 420f
                else -> 0f
            }
            // breath .30..60 over 1.1s each way, like the in-app glow
            val phase = (now % 2_200L) / 1_100f
            val breath = 0.30f + 0.30f * if (phase < 1f) phase else 2f - phase
            return islandWakeRingStrength(
                Island.wakeGlow.value, flash, Island.wakeAwaiting.value, breath,
            )
        }
        var ticking = false
        var lastNs = 0L
        var lateAt = 0L
        var lateGeom: IslandGeom? = null

        fun touchPads(m: IslandMode): Pair<Float, Float> =
            islandTouchPadsDp(m).let { dp(it.first.toFloat()) to dp(it.second.toFloat()) }

        fun placeWindow() {
            val (sidePad, bottomPad) = touchPads(mode)
            // window covers the union of where the shape is and where it is
            // going, so it grows first and only shrinks once settled
            val left = min(sx.value, target.x) - sidePad
            val right = max(sx.value + sw.value, target.x + target.w) + sidePad
            val top = if (min(sy.value, target.y) < dp(16f)) 0f else min(sy.value, target.y)
            val bottom = max(sy.value + sh.value, target.y + target.h) + bottomPad
            val x = left.toInt() - 2
            val y = top.toInt()
            val w = max(1, (right.toInt() + 2 - x))
            val h = max(1, (bottom.toInt() + 2 - y))
            if (params.x != x || params.y != y || params.width != w || params.height != h) {
                params.x = x; params.y = y; params.width = w; params.height = h
                runCatching { wm.updateViewLayout(box, params) }
            }
            val lp = card.layoutParams as FrameLayout.LayoutParams
            lp.width = sw.value.toInt().coerceAtLeast(1)
            lp.height = sh.value.toInt().coerceAtLeast(1)
            lp.leftMargin = (sx.value - x).toInt()
            lp.topMargin = (sy.value - y).toInt()
            card.layoutParams = lp
            // Tepi awake neck is pill + 2x36dp wings = 138dp wide, so neck+shoulders+body read as
            // one shape; only Rest keeps the small 66dp camera pill
            card.neckWidth = if (mode == IslandMode.Rest) min(restW, sw.value)
                else min(dp(138f), sw.value)
            card.splitY = split
            card.fillet = dp(12f) // Tepi's shoulder fillet
            card.bottomRadius = if (mode == IslandMode.Expanded) dp(28f) else dp(18f)
            card.alpha = islandBodyAlpha(mode)
            val p = press.value
            card.pivotX = sw.value / 2f
            card.pivotY = pillH / 2f
            card.scaleX = p; card.scaleY = p
            // crossfade contents; the incoming one waits for the shape
            val a = contentA.value.coerceIn(0f, 1f)
            fun layer(view: View, m: IslandMode) {
                val alpha = when {
                    m == shownMode && m == mode -> 1f
                    m == mode -> a
                    m == shownMode -> 1f - a
                    else -> 0f
                }
                view.alpha = alpha
                view.visibility = if (alpha > 0.01f) View.VISIBLE else View.GONE
                val sc = 0.94f + 0.06f * alpha
                view.pivotX = sw.value / 2f; view.pivotY = 0f
                view.scaleX = sc; view.scaleY = sc
            }
            layer(rest, IslandMode.Rest)
            layer(pill, IslandMode.Pill)
            layer(expanded, IslandMode.Expanded)
            card.invalidate()
        }

        val frame = object : Choreographer.FrameCallback {
            override fun doFrame(ns: Long) {
                val dt = if (lastNs == 0L) 1f / 60f else ((ns - lastNs) / 1e9f).coerceIn(0f, 1f / 20f)
                lastNs = ns
                var moving = false
                lateGeom?.let { g ->
                    if (android.os.SystemClock.uptimeMillis() >= lateAt) {
                        sy.to(g.y, 300f, 29f); sh.to(g.h, 300f, 29f); lateGeom = null
                    }
                    moving = true
                }
                moving = sx.step(dt) or moving
                moving = sy.step(dt) or moving
                moving = sw.step(dt) or moving
                moving = sh.step(dt) or moving
                // content waits until the shape is mostly there
                val grown = min(
                    min(sw.value, target.w) / max(sw.value, target.w),
                    min(sh.value, target.h) / max(sh.value, target.h),
                )
                if (shownMode != mode && contentA.target == 0f && contentA.value <= 0.05f) {
                    shownMode = mode
                    if (grown > 0.6f) contentA.to(1f, 420f, 41f)
                } else if (shownMode == mode && contentA.target == 0f && grown > 0.6f) {
                    contentA.to(1f, 420f, 41f)
                }
                moving = contentA.step(dt) or moving
                moving = press.step(dt) or moving
                val ring = wakeStrength(android.os.SystemClock.uptimeMillis())
                if (ring != card.wakeRing) card.wakeRing = ring
                if (ring > 0f) moving = true
                placeWindow()
                if (moving) {
                    Choreographer.getInstance().postFrameCallback(this)
                } else {
                    ticking = false
                    placeWindow()
                }
            }
        }
        fun kick() {
            if (ticking) return
            ticking = true
            lastNs = 0L
            Choreographer.getInstance().postFrameCallback(frame)
        }

        var restJob: Job? = null
        fun scheduleRest() {
            restJob?.cancel()
            val wait = when (mode) {
                // lyric row stays up the whole song; rests 20s after pause
                IslandMode.Pill -> islandPillRestsAfterMs(Island.ui.value.playing) ?: return
                IslandMode.Expanded -> ISLAND_PANEL_REST_MS
                IslandMode.Rest -> return
            }
            restJob = scope.launch {
                delay(wait)
                if (mode != IslandMode.Rest) {
                    mode = IslandMode.Rest
                    target = geomFor(mode)
                    contentA.to(0f, 900f, 60f)
                    sx.to(target.x, 420f, 41f); sw.to(target.w, 420f, 41f)
                    sy.to(target.y, 420f, 41f); sh.to(target.h, 420f, 41f)
                    kick()
                }
            }
        }

        fun goTo(newMode: IslandMode, animate: Boolean = true) {
            val changed = newMode != mode
            mode = newMode
            target = geomFor(mode)
            box.visibility = if (Island.ui.value.title == null || Island.foreground.value) View.GONE else View.VISIBLE
            if (!animate || !animatorsEnabled()) {
                sx.snap(target.x); sy.snap(target.y); sw.snap(target.w); sh.snap(target.h)
                shownMode = mode; contentA.snap(1f)
                placeWindow()
            } else {
                val opening = target.w * target.h >= sw.value * sh.value
                val wideK = if (opening) 340f else 420f
                val wideC = if (opening) 29f else 41f
                sx.to(target.x, wideK, wideC); sw.to(target.w, wideK, wideC)
                if (opening && changed) {
                    // width leads, height follows after a short lag
                    lateGeom = target
                    lateAt = android.os.SystemClock.uptimeMillis() + 24L
                } else {
                    sy.to(target.y, if (opening) 300f else 420f, if (opening) 29f else 41f)
                    sh.to(target.h, if (opening) 300f else 420f, if (opening) 29f else 41f)
                }
                if (changed) contentA.to(0f, 900f, 60f)
                kick()
            }
            scheduleRest()
        }

        // --- touch: tap steps, vertical drag follows the finger ---
        var downX = 0f
        var downY = 0f
        var pressed = false
        var dragging = false
        var dragTarget: IslandMode? = null
        var dragFrom: IslandGeom? = null
        var dragTo: IslandGeom? = null
        var pull = 0f
        var tracker: VelocityTracker? = null

        fun track(e: MotionEvent) {
            val copy = MotionEvent.obtain(e)
            copy.setLocation(e.rawX, e.rawY)
            tracker?.addMovement(copy)
            copy.recycle()
        }

        fun follow(d: Float) {
            val from = dragFrom ?: return
            val to = dragTo ?: return
            pull = if (d <= 0f) 0f else 1f - exp(-d / dp(140f))
            fun mix(a: Float, b: Float) = a + (b - a) * pull
            sx.snap(mix(from.x, to.x)); sy.snap(mix(from.y, to.y))
            sw.snap(mix(from.w, to.w)); sh.snap(mix(from.h, to.h))
            // outgoing fades by pull/0.35, incoming after it
            val entering = ((pull - 0.35f) / 0.45f).coerceIn(0f, 1f)
            shownMode = mode
            contentA.snap(entering)
            // temporarily aim the layers at the drag target
            val keep = mode
            mode = dragTarget ?: mode
            placeWindow()
            mode = keep
            card.invalidate()
        }

        box.handler = handler@{ e, intercept ->
            when (e.actionMasked) {
                MotionEvent.ACTION_OUTSIDE -> {
                    if (!intercept && mode == IslandMode.Expanded) goTo(IslandMode.Rest)
                    false
                }
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX; downY = e.rawY
                    pressed = true; dragging = false; pull = 0f
                    tracker?.recycle(); tracker = VelocityTracker.obtain(); track(e)
                    if (animatorsEnabled()) {
                        press.to(0.965f, 1400f, 60f); kick()
                    }
                    // Intercept only once a vertical drag is proven; taps on
                    // controls must still reach them. At the root we MUST
                    // claim the DOWN, else no child consumed it and Android
                    // ends the gesture stream — Rest/Pill taps died that way.
                    !intercept
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!pressed) return@handler false
                    track(e)
                    val dx = e.rawX - downX
                    val dy = e.rawY - downY
                    if (!dragging) {
                        if (hypot(dx, dy) < dp(8f) || abs(dy) <= abs(dx)) return@handler false
                        dragging = true
                        dragTarget = if (dy > 0) islandSwipeDown(mode) else islandSwipeUp(mode)
                        dragFrom = IslandGeom(sx.value, sy.value, sw.value, sh.value)
                        dragTo = geomFor(dragTarget!!)
                        target = dragTo!!
                        downY = e.rawY
                        restJob?.cancel()
                        return@handler true
                    }
                    val d = if (dragTarget == IslandMode.Rest) downY - e.rawY else e.rawY - downY
                    follow(d)
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    // a tap inside the pill is consumed by its children and
                    // never reaches the root, so the intercept lifts it here
                    // unless it landed on a real control
                    if (intercept && !dragging) {
                        val loc = IntArray(2)
                        val onControl = controls.any { c ->
                            if (!c.isShown) return@any false
                            c.getLocationOnScreen(loc)
                            e.rawX >= loc[0] && e.rawX <= loc[0] + c.width &&
                                e.rawY >= loc[1] && e.rawY <= loc[1] + c.height
                        }
                        if (e.actionMasked == MotionEvent.ACTION_UP && pressed && !onControl &&
                            hypot(e.rawX - downX, e.rawY - downY) < dp(10f)
                        ) {
                            pressed = false
                            tracker?.recycle(); tracker = null
                            press.to(1f, 300f, 29f); kick()
                            goTo(islandTap(mode))
                            return@handler true
                        }
                        return@handler false
                    }
                    val done = e.actionMasked == MotionEvent.ACTION_UP
                    track(e)
                    val v = tracker
                    v?.computeCurrentVelocity(1000, dp(4000f))
                    val vy = v?.yVelocity ?: 0f
                    v?.recycle(); tracker = null
                    press.to(1f, 300f, 29f); kick()
                    if (!pressed) return@handler false
                    pressed = false
                    if (dragging) {
                        dragging = false
                        val toMode = dragTarget ?: mode
                        val fling = if (toMode == IslandMode.Rest) -vy else vy
                        val commit = done && (pull > 0.35f || fling > dp(600f)) && fling > -dp(600f)
                        dragTarget = null
                        if (commit && toMode != mode) {
                            shownMode = mode
                            contentA.snap(((pull - 0.35f) / 0.45f).coerceIn(0f, 1f))
                            mode = toMode
                            target = geomFor(mode)
                            val rate = ((1f - pull) / dp(140f) * fling).coerceIn(-14f, 14f)
                            sx.to(target.x, 340f, 29f); sw.to(target.w, 340f, 29f)
                            sy.to(target.y, 300f, 29f); sh.to(target.h, 300f, 29f)
                            sx.push((target.x - (dragFrom?.x ?: target.x)) * rate)
                            sw.push((target.w - (dragFrom?.w ?: target.w)) * rate)
                            sh.push((target.h - (dragFrom?.h ?: target.h)) * rate)
                            if (contentA.value > 0f) contentA.to(1f, 420f, 41f)
                            kick(); scheduleRest()
                        } else {
                            target = geomFor(mode)
                            contentA.to(1f, 420f, 41f)
                            sx.to(target.x, 420f, 41f); sw.to(target.w, 420f, 41f)
                            sy.to(target.y, 420f, 41f); sh.to(target.h, 420f, 41f)
                            kick(); scheduleRest()
                        }
                        true
                    } else if (done && !intercept) {
                        // a tap that no control consumed steps the island
                        goTo(islandTap(mode))
                        true
                    } else {
                        false
                    }
                }
                else -> false
            }
        }

        runCatching { wm.addView(box, params) }.onFailure { stopSelf(); return }
        goTo(mode, animate = false)
        watching = scope.launch {
            Island.ui.collect { ui ->
                val songChanged = ui.title != lastTitle
                if (songChanged) {
                    keptLine = null; keptNext = null
                }
                // keep the last sung line for this song: a pause or a gap
                // between lines must not blank the island
                if (!ui.line.isNullOrBlank()) {
                    keptLine = ui.line; keptNext = ui.nextLine
                } else if (!ui.nextLine.isNullOrBlank() && keptLine == null) {
                    keptLine = ui.nextLine
                }
                val shownLine = ui.line?.takeIf { it.isNotBlank() } ?: keptLine
                val shownNext = ui.nextLine?.takeIf { it.isNotBlank() } ?: keptNext
                val lineChanged = shownLine != lastLine
                lastTitle = ui.title; lastLine = shownLine
                val pillLine = islandPillLyric(shownLine ?: ui.title.orEmpty())
                pillText.text = pillLine
                // shrink-to-fit on one line, measured with the real paint
                val availPx = dp(ISLAND_PILL_WIDTH_DP.toFloat() - 24f)
                val basePx = ISLAND_PILL_TEXT_SP * resources.displayMetrics.scaledDensity
                val measured = android.graphics.Paint(pillText.paint).apply {
                    textSize = basePx
                }.measureText(pillLine)
                pillText.textSize = islandPillTextSizeSp(measured, availPx, ISLAND_PILL_TEXT_SP)
                title.text = ui.title.orEmpty()
                artist.text = ui.artist
                line.text = shownLine.orEmpty()
                line.visibility = if (shownLine.isNullOrBlank()) View.INVISIBLE else View.VISIBLE
                nextLine.text = shownNext.orEmpty()
                nextLine.visibility = if (shownNext.isNullOrBlank()) View.INVISIBLE else View.VISIBLE
                playPause.playingIcon = ui.playing
                mic.tint = if (ui.micOn) Color.argb(255, 198, 255, 61) else Color.WHITE
                if (!seeking && ui.durationMs > 0) {
                    seek.progress = (ui.positionMs * 1000 / ui.durationMs).toInt().coerceIn(0, 1000)
                }
                seekPos.text = clock(ui.positionMs); seekDur.text = clock(ui.durationMs)
                restDot.visibility = if (ui.playing) View.VISIBLE else View.INVISIBLE
                pillDot.visibility = restDot.visibility
                if (ui.coverUrl != coverFor) {
                    coverFor = ui.coverUrl
                    val url = ui.coverUrl
                    if (url == null) {
                        restCover.setImageDrawable(null)
                        pillCover.setImageDrawable(null); bigCover.setImageDrawable(null)
                    } else launch {
                        val bitmap = withContext(Dispatchers.IO) {
                            runCatching { URL(url).openStream().use { BitmapFactory.decodeStream(it) } }.getOrNull()
                        }
                        if (coverFor == url && bitmap != null) {
                            restCover.setImageBitmap(bitmap)
                            pillCover.setImageBitmap(bitmap); bigCover.setImageBitmap(bitmap)
                        }
                    }
                }
                box.visibility = if (ui.title == null || Island.foreground.value) View.GONE else View.VISIBLE
                if (ui.title == null) return@collect
                when {
                    songChanged -> goTo(islandSongChanged(mode))
                    lineChanged && ui.playing -> goTo(islandLineChanged(mode))
                    mode == IslandMode.Pill -> scheduleRest() // playing cancels, pause arms 20s
                    mode == IslandMode.Pill -> placeWindow() // fixed size: lyric fits, island stays
                    else -> placeWindow()
                }
            }
        }
        scope.launch {
            Island.foreground.collect { front ->
                box.visibility =
                    if (front || Island.ui.value.title == null) View.GONE else View.VISIBLE
                if (!front && Island.ui.value.title != null) goTo(IslandMode.Pill)
            }
        }
        // Hey MUVYN while minimized: pulse the ring once per heard call and
        // keep it breathing through the command window; it stops when the
        // command runs or the window closes (awaiting falls), exactly like
        // the in-app edge glow. The Penanda panggilan switch gates it.
        scope.launch {
            Island.wakePulse.collect { count ->
                if (count != wakeSeen) {
                    wakeSeen = count
                    if (Island.wakeGlow.value) {
                        wakeFlashAt = android.os.SystemClock.uptimeMillis()
                        kick()
                    }
                }
            }
        }
        scope.launch {
            Island.wakeAwaiting.collect { awaiting ->
                if (awaiting && Island.wakeGlow.value) kick()
                else if (!awaiting) {
                    // window closed / command ran: ring off at once
                    wakeFlashAt = 0L
                    card.wakeRing = 0f
                }
            }
        }
        scope.launch {
            Island.wakeGlow.collect { enabled ->
                if (!enabled) { wakeFlashAt = 0L; card.wakeRing = 0f }
            }
        }
    }

    override fun onDestroy() {
        watching?.cancel(); scope.cancel()
        root?.let { runCatching { window?.removeView(it) } }
        root = null
        super.onDestroy()
    }
}
