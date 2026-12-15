package com.volvasight.muvyn.player

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.util.SizeF
import android.util.TypedValue
import android.view.View
import android.view.KeyEvent
import android.widget.RemoteViews
import androidx.compose.ui.graphics.toArgb
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaButtonReceiver
import com.volvasight.muvyn.MainActivity
import com.volvasight.muvyn.MusicApp
import com.volvasight.muvyn.R
import com.volvasight.muvyn.ui.theme.AccentChoice
import com.volvasight.muvyn.ui.theme.accentFor
import com.volvasight.muvyn.ui.theme.darkColors
import java.io.File

/** The home screen widget. Android asks it to draw when placed or resized; the player redraws it on every change. */
class MusicWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = Widget.draw(context)
    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: android.os.Bundle) = Widget.draw(context)
}

/**
 * What the widget shows, kept on the phone so it still shows the last song after the app was closed or the phone restarted.
 * The cover is saved as a small picture next to it.
 */
@androidx.annotation.OptIn(UnstableApi::class)
object Widget {
    private fun prefs(c: Context) = c.getSharedPreferences("widget", Context.MODE_PRIVATE)
    private fun coverFile(c: Context) = File(c.filesDir, "widget_cover.png")
    private fun blurFile(c: Context) = File(c.filesDir, "widget_blur.png")

    /** One widget size: the launcher shows the biggest entry that fits ([w] x [h] dp). */
    data class Size(
        val w: Float, val h: Float, val layout: Int, val prev: Boolean = true, val cover: Boolean = false,
        val titleSp: Float = 16f, val lines: Int = 2, val artistSp: Float = 13f, val playDp: Float = 52f,
    )

    // under 150 dp tall the stacked card (text over a button row) doesn't fit, so it uses the side layout
    val sizes = listOf(
        Size(200f, 50f, R.layout.widget_row, prev = false, titleSp = 15f, lines = 1, artistSp = 12f, playDp = 44f),
        Size(300f, 50f, R.layout.widget_row, cover = true, titleSp = 15f, lines = 1, artistSp = 12f, playDp = 44f),
        Size(200f, 110f, R.layout.widget_card_side, prev = false),
        Size(300f, 110f, R.layout.widget_card_side, titleSp = 18f),
        Size(200f, 150f, R.layout.widget_card, lines = 1),
        Size(200f, 200f, R.layout.widget_card),
        Size(360f, 200f, R.layout.widget_card_side, titleSp = 18f),
        Size(200f, 300f, R.layout.widget_card, titleSp = 24f, artistSp = 15f, playDp = 60f),
    )

    /** The player is gone (service destroyed): keep the song, but never a stale pause button. */
    fun setPlaying(c: Context, playing: Boolean) {
        val p = prefs(c)
        if (p.getBoolean("playing", false) == playing) return
        p.edit().putBoolean("playing", playing).apply()
        draw(c)
    }

    /** Called by the player: new song, play or pause. [cover] null keeps the saved one when the song is the same. */
    fun show(c: Context, id: String?, title: String, artist: String, playing: Boolean, cover: Bitmap? = null) {
        val p = prefs(c)
        // player events fire for more than the widget shows; an unchanged state redraws nothing
        if (cover == null && !widgetChanged(p.getString("id", null), p.getString("title", null), p.getString("artist", null), p.getBoolean("playing", false), id, title, artist, playing)) return
        if (id != p.getString("id", null)) { coverFile(c).delete(); blurFile(c).delete() }
        p.edit().putString("id", id).putString("title", title).putString("artist", artist).putBoolean("playing", playing).apply()
        // song pictures are 16:9 video thumbnails with the square cover in the middle; keep only that square
        val cover = cover?.let { b -> minOf(b.width, b.height).let { s -> Bitmap.createBitmap(b, (b.width - s) / 2, (b.height - s) / 2, s, s) } }
        // small enough for the widget's memory limit across all its sizes
        cover?.let { b -> runCatching { coverFile(c).outputStream().use { Bitmap.createScaledBitmap(b, 300, 300 * b.height / b.width, true).compress(Bitmap.CompressFormat.PNG, 100, it) } } }
        // shrinking to 24 px and stretching back with filtering is blur enough for the 1-row background
        cover?.let { b -> runCatching { blurFile(c).outputStream().use {
            val small = Bitmap.createScaledBitmap(b, 24, maxOf(1, 24 * b.height / b.width), true)
            Bitmap.createScaledBitmap(small, 96, maxOf(1, 96 * b.height / b.width), true).compress(Bitmap.CompressFormat.PNG, 100, it)
        } } }
        draw(c)
    }

    fun draw(c: Context) {
        // the widget draws with Android 12 features; older phones never show it (see bool/widget_enabled)
        if (Build.VERSION.SDK_INT < 31) return
        val manager = AppWidgetManager.getInstance(c)
        val ids = manager.getAppWidgetIds(ComponentName(c, MusicWidget::class.java))
        if (ids.isEmpty()) return
        val p = prefs(c)
        val settings = (c.applicationContext as MusicApp).container.settings
        // always the dark look; only the accent follows the settings
        val scheme = darkColors(accentFor(AccentChoice.of(settings.accent.value), settings.accentColor.value, c))
        val cover = coverFile(c).takeIf { it.exists() }?.let { BitmapFactory.decodeFile(it.path) }
        val blur = blurFile(c).takeIf { it.exists() }?.let { BitmapFactory.decodeFile(it.path) }
        val playing = p.getBoolean("playing", false)
        val accent = ColorStateList.valueOf(scheme.primary.toArgb())

        fun RemoteViews.image(id: Int, b: Bitmap?) =
            if (b != null) { setImageViewBitmap(id, b); setColorStateList(id, "setImageTintList", null) }
            else { setImageViewResource(id, R.drawable.widget_nocover); setColorStateList(id, "setImageTintList", accent) }

        fun views(s: Size) = RemoteViews(c.packageName, s.layout).apply {
            setTextViewText(R.id.widget_title, widgetTitle(p.getString("title", null)))
            setTextViewText(R.id.widget_artist, widgetArtist(p.getString("artist", null)))
            setTextViewTextSize(R.id.widget_title, TypedValue.COMPLEX_UNIT_SP, s.titleSp)
            setTextViewTextSize(R.id.widget_artist, TypedValue.COMPLEX_UNIT_SP, s.artistSp)
            setInt(R.id.widget_title, "setMaxLines", s.lines)
            if (s.layout == R.layout.widget_row) {
                image(R.id.widget_blur, blur)
                val small = s.cover && cover != null
                setViewVisibility(R.id.widget_cover, if (small) View.VISIBLE else View.GONE)
                if (small) setImageViewBitmap(R.id.widget_cover, cover)
            } else image(R.id.widget_cover, cover)
            setViewVisibility(R.id.widget_prev, if (s.prev) View.VISIBLE else View.GONE)
            setViewLayoutWidth(R.id.widget_play, s.playDp, TypedValue.COMPLEX_UNIT_DIP)
            setViewLayoutHeight(R.id.widget_play, s.playDp, TypedValue.COMPLEX_UNIT_DIP)
            setImageViewResource(R.id.widget_play, if (playing) R.drawable.widget_pause else R.drawable.widget_play)
            setContentDescription(R.id.widget_play, if (playing) "Pause" else "Play")
            setColorStateList(R.id.widget_play, "setBackgroundTintList", accent)
            setColorStateList(R.id.widget_play, "setImageTintList", ColorStateList.valueOf(scheme.onPrimary.toArgb()))
            setOnClickPendingIntent(R.id.widget_root, PendingIntent.getActivity(
                c, 0, Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE,
            ))
            setOnClickPendingIntent(R.id.widget_play, key(c, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE))
            setOnClickPendingIntent(R.id.widget_next, key(c, KeyEvent.KEYCODE_MEDIA_NEXT))
            setOnClickPendingIntent(R.id.widget_prev, key(c, KeyEvent.KEYCODE_MEDIA_PREVIOUS))
        }
        manager.updateAppWidget(ids, RemoteViews(sizes.associate { SizeF(it.w, it.h) to views(it) }))
    }

    /**
     * A press of a media key, the same as a headset button. Play goes through the media button receiver, which can
     * start the player when the app was closed; it drops every other key, so back and next go straight to the player
     * (they only mean something while it runs), the way the media notification sends them.
     */
    private fun key(c: Context, code: Int): PendingIntent {
        val intent = Intent(Intent.ACTION_MEDIA_BUTTON).putExtra(Intent.EXTRA_KEY_EVENT, KeyEvent(KeyEvent.ACTION_DOWN, code))
        return if (code == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
            PendingIntent.getBroadcast(c, code, intent.setComponent(ComponentName(c, MediaButtonReceiver::class.java)), PendingIntent.FLAG_IMMUTABLE)
        else PendingIntent.getService(c, code, intent.setComponent(ComponentName(c, PlaybackService::class.java)), PendingIntent.FLAG_IMMUTABLE)
    }
}

/** True when what the widget shows would actually change; the player reports far more events than that. */
internal fun widgetChanged(
    oldId: String?, oldTitle: String?, oldArtist: String?, oldPlaying: Boolean,
    id: String?, title: String, artist: String, playing: Boolean,
): Boolean = oldId != id || oldTitle != title || oldArtist != artist || oldPlaying != playing

/** Nothing playing (or a blank title): the widget says so instead of showing an empty line. */
internal fun widgetTitle(title: String?): String = title?.takeIf { it.isNotBlank() } ?: "MUVYN"
internal fun widgetArtist(artist: String?): String = artist?.takeIf { it.isNotBlank() } ?: "Tap to open"
