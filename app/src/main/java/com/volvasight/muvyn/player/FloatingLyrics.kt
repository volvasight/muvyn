package com.volvasight.muvyn.player

import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/**
 * The floating lyrics pill: the sung line in a small pill over other apps, off unless the
 * listener turns it on in Settings > Lyrics and grants Android's "draw over other apps"
 * permission. The line itself is fed by the player screen through [line]; this service only
 * draws it. Tap the pill to come back to MUVYN, drag it anywhere, tap ✕ to hide it.
 */
object FloatingLyrics {
    /** The line being sung now, or null when there is nothing to show. */
    val line = MutableStateFlow<String?>(null)

    fun canDraw(context: Context): Boolean = Settings.canDrawOverlays(context)

    fun start(context: Context) {
        if (!canDraw(context)) return
        runCatching { context.startService(Intent(context, FloatingLyricsService::class.java)) }
    }

    fun stop(context: Context) {
        runCatching { context.stopService(Intent(context, FloatingLyricsService::class.java)) }
    }
}

class FloatingLyricsService : Service() {
    private var window: WindowManager? = null
    private var pill: LinearLayout? = null
    private var text: TextView? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var watching: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (pill == null) show()
        return START_STICKY
    }

    private fun show() {
        val wm = getSystemService(WindowManager::class.java) ?: return
        window = wm
        val density = resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()
        val label = TextView(this).apply {
            setTextColor(Color.WHITE); textSize = 15f; maxLines = 2
            setPadding(dp(16), dp(10), dp(6), dp(10))
        }
        val close = TextView(this).apply {
            text = "✕"; setTextColor(Color.argb(200, 255, 255, 255)); textSize = 14f
            setPadding(dp(6), dp(10), dp(14), dp(10))
            setOnClickListener { stopSelf() }
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = GradientDrawable().apply {
                cornerRadius = dp(24).toFloat()
                setColor(Color.argb(215, 16, 16, 20))
                setStroke(dp(1), Color.argb(120, 198, 255, 61))
            }
            addView(label, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(close)
        }
        text = label; pill = row
        val type = if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE
        val params = WindowManager.LayoutParams(
            (resources.displayMetrics.widthPixels * .86f).toInt(),
            WindowManager.LayoutParams.WRAP_CONTENT, type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL; y = dp(72) }
        // drag to move; a tap (barely moved) comes back to MUVYN
        var downX = 0f; var downY = 0f; var startX = 0; var startY = 0
        row.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> { downX = event.rawX; downY = event.rawY; startX = params.x; startY = params.y; true }
                MotionEvent.ACTION_MOVE -> {
                    params.x = startX + (event.rawX - downX).toInt()
                    params.y = startY + (event.rawY - downY).toInt()
                    runCatching { wm.updateViewLayout(row, params) }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (kotlin.math.abs(event.rawX - downX) < dp(8) && kotlin.math.abs(event.rawY - downY) < dp(8)) {
                        startActivity(Intent(this, com.volvasight.muvyn.MainActivity::class.java)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP))
                    }
                    true
                }
                else -> false
            }
        }
        runCatching { wm.addView(row, params) }.onFailure { stopSelf(); return }
        watching = scope.launch {
            FloatingLyrics.line.collect { current ->
                label.text = current.orEmpty()
                row.visibility = if (current.isNullOrBlank()) android.view.View.GONE else android.view.View.VISIBLE
            }
        }
    }

    override fun onDestroy() {
        watching?.cancel(); scope.cancel()
        pill?.let { runCatching { window?.removeView(it) } }
        pill = null; text = null
        super.onDestroy()
    }
}
