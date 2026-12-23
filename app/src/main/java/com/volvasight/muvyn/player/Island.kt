package com.volvasight.muvyn.player

import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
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

/**
 * The island: one black pill at the top centre, around the front camera, over other
 * apps — small cover plus the line being sung (or the title). A tap grows it into a
 * mini player (cover, title/artist, prev/play-pause/next, lyric line), a tap again
 * shrinks it, a swipe up hides it for a while, ✕ turns the setting off. It replaces
 * the old floating lyrics pill: one surface, one switch ("Island" in Settings >
 * Lyrics), one permission — Android's "draw over other apps", asked only when the
 * switch is turned on. No accessibility, no notification access, nothing on the lock
 * screen. Inspired by Tepi (odlaver, MIT); the code here is MUVYN's own and reads the
 * player directly instead of other apps' notifications.
 */
data class IslandUi(
    val title: String? = null,
    val artist: String = "",
    val line: String? = null,
    val playing: Boolean = false,
    val coverUrl: String? = null,
)

enum class IslandMode { Pill, Expanded, Hidden }

/** Tap toggles pill <-> mini player; a hidden island stays hidden until it returns. */
fun islandTap(mode: IslandMode): IslandMode = when (mode) {
    IslandMode.Pill -> IslandMode.Expanded
    IslandMode.Expanded -> IslandMode.Pill
    IslandMode.Hidden -> IslandMode.Hidden
}

/** Swipe up hides for a while, from either size. */
fun islandSwipeUp(mode: IslandMode): IslandMode = IslandMode.Hidden

/** A new song brings a hidden island back as a pill; an open one keeps its size. */
fun islandSongChanged(mode: IslandMode): IslandMode =
    if (mode == IslandMode.Hidden) IslandMode.Pill else mode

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

/** How long a swiped-away island stays away before returning as a pill. */
const val ISLAND_HIDE_MS = 30_000L

object Island {
    val ui = MutableStateFlow(IslandUi())
    // wired by the player screen, which owns the player and the setting
    var onToggle: () -> Unit = {}
    var onNext: () -> Unit = {}
    var onPrevious: () -> Unit = {}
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
    private var coverFor: String? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (root == null) show()
        return START_STICKY
    }

    private fun show() {
        val wm = getSystemService(WindowManager::class.java) ?: return
        window = wm
        val density = resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()
        fun label(size: Float, alpha: Int = 255) = TextView(this).apply {
            setTextColor(Color.argb(alpha, 255, 255, 255)); textSize = size; maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        fun cover(sizeDp: Int) = ImageView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = GradientDrawable().apply {
                cornerRadius = dp(8).toFloat(); setColor(Color.argb(255, 42, 42, 50))
            }
            clipToOutline = true
        }
        fun control(glyph: String, action: () -> Unit) = TextView(this).apply {
            text = glyph; setTextColor(Color.WHITE); textSize = 22f
            gravity = Gravity.CENTER
            setPadding(dp(18), dp(8), dp(18), dp(8))
            setOnClickListener { action() }
        }

        val pillCover = cover(30)
        val pillText = label(14f).apply { setPadding(dp(10), 0, dp(14), 0) }
        val pill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(6), dp(6), dp(2), dp(6))
            addView(pillCover)
            addView(pillText, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        }

        val bigCover = cover(56)
        val title = label(16f)
        val artist = label(13f, 180)
        val line = label(14f).apply { setTextColor(Color.argb(255, 198, 255, 61)) }
        val playPause = control("▶") { Island.onToggle() }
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
            addView(line.apply { setPadding(0, dp(8), 0, 0) })
            addView(LinearLayout(this@IslandService).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
                addView(control("⏮") { Island.onPrevious() })
                addView(playPause)
                addView(control("⏭") { Island.onNext() })
            })
        }

        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                cornerRadius = dp(26).toFloat()
                setColor(Color.argb(235, 10, 10, 13))
                setStroke(dp(1), Color.argb(90, 198, 255, 61))
            }
            addView(pill); addView(expanded)
        }
        root = box
        val type = if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE
        val params = WindowManager.LayoutParams(
            (resources.displayMetrics.widthPixels * .72f).toInt(),
            WindowManager.LayoutParams.WRAP_CONTENT, type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL; y = dp(10) }

        fun render() {
            pill.visibility = if (mode == IslandMode.Pill) View.VISIBLE else View.GONE
            expanded.visibility = if (mode == IslandMode.Expanded) View.VISIBLE else View.GONE
            box.visibility = if (mode == IslandMode.Hidden || Island.ui.value.title == null) View.GONE else View.VISIBLE
            params.width = (resources.displayMetrics.widthPixels * if (mode == IslandMode.Expanded) .88f else .72f).toInt()
            runCatching { wm.updateViewLayout(box, params) }
        }
        var hideJob: Job? = null
        var downY = 0f
        box.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> { downY = event.rawY; true }
                MotionEvent.ACTION_UP -> {
                    if (downY - event.rawY > dp(36)) {
                        mode = islandSwipeUp(mode); render()
                        hideJob?.cancel()
                        hideJob = scope.launch { delay(ISLAND_HIDE_MS); mode = islandSongChanged(mode); render() }
                    } else if (kotlin.math.abs(event.rawY - downY) < dp(10)) {
                        mode = islandTap(mode); render()
                    }
                    true
                }
                else -> false
            }
        }
        runCatching { wm.addView(box, params) }.onFailure { stopSelf(); return }
        render()
        watching = scope.launch {
            Island.ui.collect { ui ->
                if (ui.title != lastTitle) { lastTitle = ui.title; mode = islandSongChanged(mode) }
                pillText.text = ui.line?.takeIf { it.isNotBlank() } ?: ui.title.orEmpty()
                title.text = ui.title.orEmpty()
                artist.text = ui.artist
                line.text = ui.line.orEmpty()
                line.visibility = if (ui.line.isNullOrBlank()) View.GONE else View.VISIBLE
                playPause.text = if (ui.playing) "⏸" else "▶"
                if (ui.coverUrl != coverFor) {
                    coverFor = ui.coverUrl
                    val url = ui.coverUrl
                    if (url == null) { pillCover.setImageDrawable(null); bigCover.setImageDrawable(null) }
                    else launch {
                        val bitmap = withContext(Dispatchers.IO) {
                            runCatching { URL(url).openStream().use { BitmapFactory.decodeStream(it) } }.getOrNull()
                        }
                        if (coverFor == url && bitmap != null) {
                            pillCover.setImageBitmap(bitmap); bigCover.setImageBitmap(bitmap)
                        }
                    }
                }
                render()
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
