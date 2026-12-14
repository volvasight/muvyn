package com.volvasight.muvyn.data

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.volvasight.muvyn.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * Keeps the app running while songs save. Without it the phone freezes the app as soon as another app opens,
 * and a save in progress (a lossless one takes minutes) times out and fails.
 */
class SavingService : Service() {
    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val note = note(this, intent?.getIntExtra(COUNT, 1) ?: 1, intent?.getIntExtra(PERCENT, 0) ?: 0, intent?.getStringExtra(SONG))
        ServiceCompat.startForeground(this, ID, note, if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0)
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) { running = false; stopSelf() } // Android 15 caps data transfer at 6 h a day

    companion object {
        private const val ID = 7301
        private const val CHANNEL = "saving"
        private const val COUNT = "count"
        private const val PERCENT = "percent"
        private const val SONG = "song"
        @Volatile private var running = false

        /** Shows the saves of [downloads] while any runs: how many are left, the song on its way, and the whole batch's progress. */
        fun follow(context: Context, downloads: DownloadRepository, scope: CoroutineScope) = scope.launch {
            downloads.pending.collectLatest { list ->
                do {
                    val done = downloads.doneSinceIdle.value
                    val parts = list.map { (downloads.state(it.id).value as? DownloadState.Downloading)?.progress ?: 0f }
                    val percent = if (list.isEmpty()) 0 else ((done + parts.sum()) / (done + list.size) * 100).toInt()
                    val now = list.firstOrNull { downloads.state(it.id).value is DownloadState.Downloading }
                    update(context, list.size, percent, now?.title)
                    delay(1000)
                } while (list.isNotEmpty())
            }
        }

        /** [count] 0 ends it. Saves start from a tap, with the app on screen, where Android allows the start. */
        private fun update(context: Context, count: Int, percent: Int = 0, song: String? = null) {
            val intent = Intent(context, SavingService::class.java)
            when {
                count == 0 -> if (running) { running = false; context.stopService(intent) }
                running -> context.getSystemService(NotificationManager::class.java).notify(ID, note(context, count, percent, song))
                else -> try {
                    ContextCompat.startForegroundService(context, intent.putExtra(COUNT, count).putExtra(PERCENT, percent).putExtra(SONG, song))
                    running = true
                } catch (_: Exception) { } // started from the background (a restore): the saves still run, just without the guard
            }
        }

        private fun note(context: Context, count: Int, percent: Int, song: String?): android.app.Notification {
            val nm = context.getSystemService(NotificationManager::class.java)
            if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(NotificationChannel(CHANNEL, "Saving songs", NotificationManager.IMPORTANCE_LOW))
            val open = PendingIntent.getActivity(context, 0, context.packageManager.getLaunchIntentForPackage(context.packageName), PendingIntent.FLAG_IMMUTABLE)
            return NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_notification)
                .setColor(0xFFC6FF3D.toInt()) // the logo's neon lime; without it some phones fill the icon's circle with their own blue
                .setContentTitle(if (count == 1) "Saving 1 song" else "Saving $count songs")
                .setContentText(listOfNotNull(song, "$percent%").joinToString(" · "))
                .setProgress(100, percent, false)
                .setOnlyAlertOnce(true)
                .setOngoing(true).setSilent(true).setContentIntent(open)
                .build()
        }
    }
}
