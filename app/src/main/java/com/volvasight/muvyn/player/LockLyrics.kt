package com.volvasight.muvyn.player

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.volvasight.muvyn.MainActivity

/**
 * Lock-screen lyrics, the minimum-permission way: the line being sung as a quiet
 * ongoing notification beside the player's own, visible on the lock screen. No
 * accessibility, no overlay drawn there, no new permission — the notification
 * permission the player already asks for covers it, and if that was refused this
 * simply never shows. On by default when lyrics exist; Settings > Lyrics turns
 * it off. Updated only when the line actually changes, cancelled when paused,
 * finished, or switched off.
 */
fun lockLyricsVisible(enabled: Boolean, playing: Boolean, line: String?): Boolean =
    enabled && playing && !line.isNullOrBlank()

object LockLyrics {
    private const val CHANNEL = "lock_lyrics_v2"
    private const val OLD_CHANNEL = "lock_lyrics"
    private const val NOTIFICATION_ID = 4712
    private var shown: String? = null

    fun show(context: Context, title: String?, line: String) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        if (shown == line) return
        shown = line
        val manager = context.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26 && manager.getNotificationChannel(CHANNEL) == null) {
            // IMPORTANCE_LOW was buried/minimised off the lock screen on real
            // phones; a channel's importance cannot be raised after creation,
            // hence the v2 channel. DEFAULT importance but fully silent.
            runCatching { manager.deleteNotificationChannel(OLD_CHANNEL) }
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL, "Lirik layar kunci", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = "Baris lirik yang sedang dinyanyikan, di samping notifikasi pemutar."
                    setShowBadge(false)
                    setSound(null, null)
                    enableVibration(false)
                    lockscreenVisibility = android.app.Notification.VISIBILITY_PUBLIC
                },
            )
        }
        val open = PendingIntent.getActivity(
            context, 2,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(line)
            .setContentText(title)
            .setContentIntent(open)
            .setOngoing(true)
            .setSilent(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .build()
        runCatching { NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification) }
    }

    fun clear(context: Context) {
        if (shown == null) return
        shown = null
        runCatching { NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID) }
    }
}
