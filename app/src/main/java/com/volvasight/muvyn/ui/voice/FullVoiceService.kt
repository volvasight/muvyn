package com.volvasight.muvyn.ui.voice

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.volvasight.muvyn.MainActivity
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.Locale

/**
 * Full voice's session state, shared between the app screen (mic lit, wake glow,
 * running commands) and [FullVoiceService] (the recognizer itself). The session
 * lives in a foreground service of type microphone, started from the visible app
 * when the listener turns Full voice on, so it keeps listening with MUVYN
 * minimized or the screen off as far as Android allows. The standing indicators
 * are the service notification (with a Stop action) and the system's own mic
 * indicator; the wake glow still pulses inside the app. No accessibility, no
 * notification access — the only new permission is the microphone foreground
 * service type, and the mic permission itself was already asked for.
 */
object FullVoiceSession {
    val on = MutableStateFlow(false)
    val awaiting = MutableStateFlow(false)
    /** Counts heard wake calls; each new count pulses the edge glow once. */
    val wakePulse = MutableStateFlow(0)
    val commands = MutableSharedFlow<VoiceCommand>(extraBufferCapacity = 64)
    val fatal = MutableSharedFlow<String>(extraBufferCapacity = 8)
    @Volatile var phrases: Map<String, String> = emptyMap()

    fun start(context: Context) {
        if (on.value) return
        runCatching {
            ContextCompat.startForegroundService(context, Intent(context, FullVoiceService::class.java))
        }.onFailure { fatal.tryEmit("Full voice tidak bisa dimulai di HP ini.") }
    }

    fun stop(context: Context) {
        runCatching { context.stopService(Intent(context, FullVoiceService::class.java)) }
        on.value = false; awaiting.value = false
    }
}

class FullVoiceService : Service() {
    private var recognizer: SpeechRecognizer? = null
    private val handler = Handler(Looper.getMainLooper())
    private var stopped = false
    private var failures = 0
    private var wakeUntil = 0L
    private var wakePulseShown = false
    private var usePhoneLanguage = false
    private var restartQueued = false
    private var swallowCallback = false
    private var lastPartial = ""
    private var confirmPartial: Runnable? = null
    private val closeWindow = Runnable {
        if (!stopped) { wakePulseShown = false; FullVoiceSession.awaiting.value = false }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            FullVoiceSession.on.value = false; FullVoiceSession.awaiting.value = false
            stopSelf()
            return START_NOT_STICKY
        }
        startForegroundWithNotification()
        if (recognizer == null) begin()
        // not sticky: if the phone kills us, Full voice is off and says so by its
        // indicators going away, instead of resurrecting a mic nobody asked for
        return START_NOT_STICKY
    }

    private fun startForegroundWithNotification() {
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26 && manager.getNotificationChannel(CHANNEL) == null) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL, "Full voice", NotificationManager.IMPORTANCE_LOW),
            )
        }
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stop = PendingIntent.getService(
            this, 1,
            Intent(this, FullVoiceService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification: Notification = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("Full voice nyala")
            .setContentText("MUVYN mendengarkan panggilanmu. Ketuk untuk membuka, atau berhenti.")
            .setContentIntent(open)
            .addAction(0, "Berhenti", stop)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
        if (Build.VERSION.SDK_INT >= 30) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun begin() {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            FullVoiceSession.fatal.tryEmit("Pengenalan suara tidak tersedia di HP ini, jadi Full voice dimatikan.")
            stopSelf(); return
        }
        val r = SpeechRecognizer.createSpeechRecognizer(this)
        recognizer = r
        stopped = false
        FullVoiceSession.on.value = true
        r.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onPartialResults(partialResults: Bundle?) {
                if (stopped || swallowCallback) return
                val alternatives = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    .orEmpty().map { it.trim() }.filter { it.isNotEmpty() }
                if (alternatives.isEmpty() || alternatives.joinToString("|") == lastPartial) return
                lastPartial = alternatives.joinToString("|")
                if (alternatives.any { fullVoiceWakeHeard(it, FullVoiceSession.phrases) }) pulseWake()
                confirmPartial?.let { handler.removeCallbacks(it) }
                val action = bestFullVoicePartial(
                    alternatives, FullVoiceSession.phrases,
                    awaiting = System.currentTimeMillis() < wakeUntil,
                ) ?: return
                if (action == FullVoiceResult.WakeOnly) { openWindow(); return }
                val confirm = Runnable {
                    if (stopped || swallowCallback || lastPartial != alternatives.joinToString("|")) return@Runnable
                    swallowCallback = true
                    failures = 0
                    runResult(action)
                    runCatching { r.stopListening() }
                    listen(350)
                }
                confirmPartial = confirm
                handler.postDelayed(confirm, FULL_VOICE_PARTIAL_SETTLE_MS)
            }
            override fun onResults(results: Bundle?) {
                confirmPartial?.let { handler.removeCallbacks(it) }
                lastPartial = ""
                if (swallowCallback) { swallowCallback = false; return }
                failures = 0
                val heard = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
                runResult(bestFullVoice(heard, FullVoiceSession.phrases, awaiting = System.currentTimeMillis() < wakeUntil))
                listen(350)
            }
            override fun onError(error: Int) {
                confirmPartial?.let { handler.removeCallbacks(it) }
                lastPartial = ""
                if (swallowCallback) { swallowCallback = false; return }
                if (stopped) return
                if ((error == 12 || error == 13) && !usePhoneLanguage) {
                    usePhoneLanguage = true; failures = 0; listen(350); return
                }
                val wait = fullVoiceRetryMs(error, failures)
                if (wait == null) {
                    FullVoiceSession.fatal.tryEmit(
                        "Izin mikrofon dicabut, jadi Full voice dimatikan. Nyalakan lagi lewat tombol mic atau Settings.",
                    )
                    stopSelf(); return
                }
                if (error != SpeechRecognizer.ERROR_NO_MATCH && error != SpeechRecognizer.ERROR_SPEECH_TIMEOUT) failures++
                listen(wait)
            }
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })
        listen(0)
    }

    private fun pulseWake() {
        if (!wakePulseShown) { wakePulseShown = true; FullVoiceSession.wakePulse.value++ }
    }

    private fun openWindow() {
        pulseWake()
        wakeUntil = System.currentTimeMillis() + WAKE_WINDOW_MS
        FullVoiceSession.awaiting.value = true
        handler.removeCallbacks(closeWindow)
        handler.postDelayed(closeWindow, WAKE_WINDOW_MS)
    }

    private fun runResult(result: FullVoiceResult) {
        when (result) {
            FullVoiceResult.WakeOnly -> openWindow()
            is FullVoiceResult.Run -> {
                if (System.currentTimeMillis() >= wakeUntil) pulseWake()
                wakeUntil = 0L
                handler.removeCallbacks(closeWindow)
                FullVoiceSession.awaiting.value = false
                FullVoiceSession.commands.tryEmit(result.command)
            }
            FullVoiceResult.Ignored -> Unit
        }
    }

    private fun intent() = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        putExtra(RecognizerIntent.EXTRA_LANGUAGE, if (usePhoneLanguage) Locale.getDefault().toLanguageTag() else "id-ID")
        putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "id-ID")
        putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
        putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        if (Build.VERSION.SDK_INT >= 33)
            putStringArrayListExtra(RecognizerIntent.EXTRA_BIASING_STRINGS, ArrayList(voiceBiasingPhrases(FullVoiceSession.phrases)))
        putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, FULL_VOICE_MIN_LENGTH_MS)
        putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, FULL_VOICE_COMPLETE_SILENCE_MS)
        putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, FULL_VOICE_POSSIBLY_COMPLETE_SILENCE_MS)
    }

    private fun listen(delayMs: Long) {
        if (stopped || restartQueued) return
        restartQueued = true
        handler.postDelayed({
            restartQueued = false
            swallowCallback = false
            if (System.currentTimeMillis() >= wakeUntil) wakePulseShown = false
            if (!stopped) runCatching { recognizer?.startListening(intent()) }
                .onFailure {
                    if (!stopped) {
                        FullVoiceSession.fatal.tryEmit("Pengenalan suara tidak bisa dimulai di HP ini, jadi Full voice dimatikan.")
                        stopSelf()
                    }
                }
        }, delayMs)
    }

    override fun onDestroy() {
        stopped = true
        handler.removeCallbacksAndMessages(null)
        runCatching { recognizer?.cancel() }
        recognizer?.destroy(); recognizer = null
        FullVoiceSession.on.value = false
        FullVoiceSession.awaiting.value = false
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "full_voice"
        private const val NOTIFICATION_ID = 4711
        private const val ACTION_STOP = "com.volvasight.muvyn.FULL_VOICE_STOP"
    }
}
