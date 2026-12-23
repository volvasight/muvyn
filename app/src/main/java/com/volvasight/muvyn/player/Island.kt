package com.volvasight.muvyn.player

import android.animation.ValueAnimator
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.ImageView
import android.widget.LinearLayout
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
import kotlin.math.max
import kotlin.math.min

/**
 * The island, sized like Tepi's (odlaver, MIT — geometry studied, code MUVYN's own):
 * a small black pill hugging the front camera. At rest it is barely wider than the
 * lens (~66dp, cover dot on one wing, lime dot on the other); when the song or the
 * sung line changes it wakes into a compact pill — small cover plus the line — then
 * shrinks back behind the camera after a few seconds. A tap opens the mini player
 * (cover, title/artist, two lyric lines, prev/play-pause/next/mic), a tap again or a
 * swipe up puts it back to rest, ✕ turns the setting off. One switch ("Island" in
 * Settings > Lyrics), one permission — Android's "draw over other apps". No
 * accessibility, no notification access, nothing drawn on the lock screen. It reads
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
)

/** Rest = shrunk behind the camera; Pill = awake compact; Expanded = mini player. */
enum class IslandMode { Rest, Pill, Expanded }

/** Tap: rest wakes, pill opens the mini player, mini player shrinks back to rest. */
fun islandTap(mode: IslandMode): IslandMode = when (mode) {
    IslandMode.Rest -> IslandMode.Pill
    IslandMode.Pill -> IslandMode.Expanded
    IslandMode.Expanded -> IslandMode.Rest
}

/** Swipe up always puts it back behind the camera. */
fun islandSwipeUp(mode: IslandMode): IslandMode = IslandMode.Rest

/** A new song wakes the island; an open mini player keeps its size. */
fun islandSongChanged(mode: IslandMode): IslandMode =
    if (mode == IslandMode.Expanded) IslandMode.Expanded else IslandMode.Pill

/** A new sung line wakes a resting island, but never shrinks an open one. */
fun islandLineChanged(mode: IslandMode): IslandMode = islandSongChanged(mode)

/** Idle time before the awake pill shrinks back behind the camera. */
const val ISLAND_REST_MS = 4_000L

/** Resting pill size, Tepi's proportions: ~30dp tall, ~2.2x as wide. */
const val ISLAND_REST_HEIGHT_DP = 30
const val ISLAND_REST_WIDTH_DP = 66

/** Awake pill: as wide as its line needs, never a fixed slice of the screen. */
const val ISLAND_PILL_MAX_WIDTH_DP = 300

/** What to do when the switch and Android's overlay permission are checked. */
enum class IslandStartDecision { Start, Stop, WaitForPermission }

/**
 * The island may start only when its switch is on and Android has granted the
 * overlay permission. A missing permission is not "off": the switch stays on,
 * and returning to MUVYN after granting it must try again.
 */
fun islandStartDecision(enabled: Boolean, canDraw: Boolean): IslandStartDecision = when {
    !enabled -> IslandStartDecision.Stop
    canDraw -> IslandStartDecision.Start
    else -> IslandStartDecision.WaitForPermission
}

object Island {
    val ui = MutableStateFlow(IslandUi())
    // wired by the player screen, which owns the player and the setting
    var onToggle: () -> Unit = {}
    var onNext: () -> Unit = {}
    var onPrevious: () -> Unit = {}
    var onMic: () -> Unit = {}
    var onClose: () -> Unit = {}

    fun canDraw(context: Context): Boolean = Settings.canDrawOverlays(context)

    /**
     * Safe to call repeatedly: Android delivers repeat starts to the same
     * service, and [IslandService.onStartCommand] only builds its window once.
     */
    fun start(context: Context) {
        if (!canDraw(context)) return
        runCatching { context.startService(Intent(context, IslandService::class.java)) }
    }

    /** Checks the switch and permission together; returns the decision taken. */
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

class IslandService : Service() {
    private var window: WindowManager? = null
    private var root: LinearLayout? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var watching: Job? = null
    private var mode = IslandMode.Pill
    private var lastTitle: String? = null
    private var lastLine: String? = null
    private var coverFor: String? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (root == null) show()
        return START_STICKY
    }

    /** The front camera's rect on the top edge, or null when there is no cutout. */
    private fun cameraRect(wm: WindowManager): Rect? {
        // Display.getCutout() is API 29; below that (minSdk 24) there is no
        // camera rect to hug, so the island falls back to top-centre.
        if (Build.VERSION.SDK_INT < 29) return null
        val cut = if (Build.VERSION.SDK_INT >= 30) {
            runCatching { wm.maximumWindowMetrics.windowInsets.displayCutout }.getOrNull()
        } else {
            @Suppress("DEPRECATION")
            runCatching { wm.defaultDisplay.cutout }.getOrNull()
        } ?: return null
        val top = cut.boundingRectTop
        return if (top.isEmpty) null else top
    }

    private fun show() {
        val wm = getSystemService(WindowManager::class.java) ?: return
        window = wm
        val density = resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()
        val screenW = resources.displayMetrics.widthPixels
        val camera = cameraRect(wm)
        // centre the island on the lens; without a cutout, top-centre of the bar
        val centreX = camera?.centerX() ?: (screenW / 2)
        val centreY = camera?.centerY() ?: dp(18)
        fun label(size: Float, alpha: Int = 255) = TextView(this).apply {
            setTextColor(Color.argb(alpha, 255, 255, 255)); textSize = size; maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        fun cover(sizeDp: Int, radiusDp: Int = 8) = ImageView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = GradientDrawable().apply {
                cornerRadius = dp(radiusDp).toFloat(); setColor(Color.argb(255, 42, 42, 50))
            }
            clipToOutline = true
        }
        fun control(glyph: String, action: () -> Unit) = TextView(this).apply {
            text = glyph; setTextColor(Color.WHITE); textSize = 20f
            gravity = Gravity.CENTER
            setPadding(dp(16), dp(8), dp(16), dp(8))
            setOnClickListener { action() }
        }

        // rest: cover dot left of the lens, lime dot right — barely there
        val restCover = cover(20, 10)
        val restDot = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(7), dp(7))
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL; setColor(Color.argb(255, 198, 255, 61))
            }
        }
        val rest = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(5), 0, dp(9), 0)
            addView(restCover)
            addView(View(this@IslandService), LinearLayout.LayoutParams(0, 1, 1f))
            addView(restDot)
        }

        // awake pill: small cover + the sung line (title until lyrics arrive)
        val pillCover = cover(22, 11)
        val pillText = label(13f).apply {
            setPadding(dp(8), 0, dp(4), 0)
            maxWidth = dp(ISLAND_PILL_MAX_WIDTH_DP - 48)
        }
        val pill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(5), dp(4), dp(10), dp(4))
            addView(pillCover)
            addView(pillText)
        }

        val bigCover = cover(52)
        val title = label(16f)
        val artist = label(13f, 180)
        val line = label(14f).apply { setTextColor(Color.argb(255, 198, 255, 61)) }
        val nextLine = label(13f, 160)
        val playPause = control("▶") { Island.onToggle() }
        val mic = control("🎙") { Island.onMic() }
        val expanded = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(8))
            addView(LinearLayout(this@IslandService).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                addView(bigCover)
                addView(LinearLayout(this@IslandService).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(12), 0, 0, 0)
                    addView(title); addView(artist)
                }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                addView(control("✕") { Island.onClose(); stopSelf() }.apply { textSize = 16f })
            })
            addView(line.apply { setPadding(0, dp(10), 0, 0) })
            addView(nextLine.apply { setPadding(0, dp(2), 0, 0) })
            addView(LinearLayout(this@IslandService).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
                addView(control("⏮") { Island.onPrevious() })
                addView(playPause)
                addView(control("⏭") { Island.onNext() })
                addView(mic)
            })
        }

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                cornerRadius = dp(24).toFloat()
                setColor(Color.argb(255, 5, 5, 8))
            }
            addView(rest); addView(pill); addView(expanded)
        }
        // transparent touch strip below the pill: the part of the island inside
        // the status bar can have its taps eaten by System UI (seen on the
        // emulator), so the window reaches a little below it, invisibly.
        val touchStrip = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(14),
            )
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(card); addView(touchStrip)
        }
        root = box
        val type = if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE
        val params = WindowManager.LayoutParams(
            dp(ISLAND_REST_WIDTH_DP), dp(ISLAND_REST_HEIGHT_DP), type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.LEFT
            if (Build.VERSION.SDK_INT >= 30) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            } else if (Build.VERSION.SDK_INT >= 28) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }

        var animator: ValueAnimator? = null
        fun place(width: Int, height: Int, animate: Boolean) {
            val targetX = (centreX - width / 2).coerceIn(dp(4), max(dp(4), screenW - width - dp(4)))
            // rest/pill sit centred on the lens; the panel hangs below it
            val cardHeight = if (mode == IslandMode.Expanded) height else height - dp(14)
            val targetY = if (mode == IslandMode.Expanded) {
                max(dp(6), centreY - dp(ISLAND_REST_HEIGHT_DP) / 2)
            } else {
                max(0, centreY - cardHeight / 2)
            }
            animator?.cancel()
            if (!animate || params.width == width && params.height == height) {
                params.width = width; params.height = height
                params.x = targetX; params.y = targetY
                runCatching { wm.updateViewLayout(box, params) }
                return
            }
            val fromW = params.width; val fromH = params.height
            val fromX = params.x; val fromY = params.y
            animator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 240
                interpolator = DecelerateInterpolator()
                addUpdateListener { a ->
                    val t = a.animatedValue as Float
                    params.width = (fromW + (width - fromW) * t).toInt()
                    params.height = (fromH + (height - fromH) * t).toInt()
                    params.x = (fromX + (targetX - fromX) * t).toInt()
                    params.y = (fromY + (targetY - fromY) * t).toInt()
                    runCatching { wm.updateViewLayout(box, params) }
                }
                start()
            }
        }

        fun render(animate: Boolean = true) {
            rest.visibility = if (mode == IslandMode.Rest) View.VISIBLE else View.GONE
            pill.visibility = if (mode == IslandMode.Pill) View.VISIBLE else View.GONE
            expanded.visibility = if (mode == IslandMode.Expanded) View.VISIBLE else View.GONE
            box.visibility = if (Island.ui.value.title == null) View.GONE else View.VISIBLE
            if (box.visibility == View.GONE) return
            // measure the awake pill / panel at their natural size, capped
            val cap = min(screenW - dp(16), dp(if (mode == IslandMode.Expanded) 380 else ISLAND_PILL_MAX_WIDTH_DP))
            box.measure(
                View.MeasureSpec.makeMeasureSpec(cap, View.MeasureSpec.AT_MOST),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
            )
            val width = when (mode) {
                IslandMode.Rest -> dp(ISLAND_REST_WIDTH_DP)
                else -> box.measuredWidth.coerceIn(dp(96), cap)
            }
            touchStrip.visibility = if (mode == IslandMode.Expanded) View.GONE else View.VISIBLE
            val height = when (mode) {
                IslandMode.Rest -> dp(ISLAND_REST_HEIGHT_DP + 14)
                IslandMode.Pill -> dp(32 + 14)
                IslandMode.Expanded -> box.measuredHeight
            }
            place(width, height, animate)
        }

        var restJob: Job? = null
        fun scheduleRest() {
            restJob?.cancel()
            if (mode != IslandMode.Pill) return
            restJob = scope.launch {
                delay(ISLAND_REST_MS)
                if (mode == IslandMode.Pill) { mode = IslandMode.Rest; render() }
            }
        }
        fun wake(newMode: IslandMode) {
            val changed = newMode != mode
            mode = newMode
            render(animate = changed)
            scheduleRest()
        }

        var downY = 0f
        box.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> { downY = event.rawY; true }
                MotionEvent.ACTION_UP -> {
                    if (downY - event.rawY > dp(36)) wake(islandSwipeUp(mode))
                    else if (abs(event.rawY - downY) < dp(10)) wake(islandTap(mode))
                    true
                }
                else -> false
            }
        }
        runCatching { wm.addView(box, params) }.onFailure { stopSelf(); return }
        render(animate = false)
        scheduleRest()
        watching = scope.launch {
            Island.ui.collect { ui ->
                val songChanged = ui.title != lastTitle
                val lineChanged = ui.line != lastLine
                lastTitle = ui.title; lastLine = ui.line
                pillText.text = ui.line?.takeIf { it.isNotBlank() } ?: ui.title.orEmpty()
                title.text = ui.title.orEmpty()
                artist.text = ui.artist
                line.text = ui.line.orEmpty()
                line.visibility = if (ui.line.isNullOrBlank()) View.GONE else View.VISIBLE
                nextLine.text = ui.nextLine.orEmpty()
                nextLine.visibility = if (ui.nextLine.isNullOrBlank()) View.GONE else View.VISIBLE
                playPause.text = if (ui.playing) "⏸" else "▶"
                mic.setTextColor(
                    if (ui.micOn) Color.argb(255, 198, 255, 61) else Color.WHITE
                )
                restDot.visibility = if (ui.playing) View.VISIBLE else View.INVISIBLE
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
                when {
                    songChanged && ui.title != null -> wake(islandSongChanged(mode))
                    lineChanged && ui.line != null && ui.playing -> wake(islandLineChanged(mode))
                    else -> render(animate = false)
                }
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
