package com.volvasight.muvyn.ui.voice

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.volvasight.muvyn.ui.Icons
import java.util.Locale

/** Where the mic was tapped: plain words fill Search, but from Now playing they play the top result. */
enum class VoiceOrigin { Search, NowPlaying }

/**
 * The big mic a driver can hit without looking: 56 dp, accent-filled on Search,
 * [plain] (no fill, like its neighbours) on Now playing.
 */
@Composable
fun MicButton(onClick: () -> Unit, modifier: Modifier = Modifier, plain: Boolean = false, listening: Boolean = false, awaiting: Boolean = false) {
    val scheme = MaterialTheme.colorScheme
    // Full voice on: the mic fills with the accent and wears a ring, on Search and Now
    // playing alike, so it is plain to see that MUVYN is listening; a tap stops the session.
    // In the wake window ([awaiting]) the ring turns thick and pale: MUVYN heard its name
    // and is waiting for the command itself, a state no one should have to guess at.
    val filled = listening || !plain
    // the wake window breathes: the whole mic swells gently, so "I heard you" reads
    // from the corner of an eye without a sound touching the music
    // only while awaiting: an always-running transition would recompose forever
    val swell = if (awaiting) {
        val pulse = rememberInfiniteTransition(label = "micPulse")
        pulse.animateFloat(
            initialValue = 1f, targetValue = 1.12f,
            animationSpec = infiniteRepeatable(tween(650), RepeatMode.Reverse), label = "micSwell",
        ).value
    } else 1f
    Box(
        modifier.size(56.dp).graphicsLayer { scaleX = swell; scaleY = swell }.clip(CircleShape)
            .let { if (filled) it.background(scheme.primary) else it }
            .let { if (awaiting) it.border(6.dp, scheme.onPrimary, CircleShape) else if (listening) it.border(3.dp, scheme.onPrimary.copy(alpha = .55f), CircleShape) else it }
            .clickable(role = Role.Button, onClickLabel = "Voice search and control", onClick = onClick)
            .semantics { contentDescription = when { awaiting -> "MUVYN heard its name, waiting for your command"; listening -> "Full voice listening, tap to stop"; else -> "Voice search and control" } },
        Alignment.Center,
    ) {
        Icon(Icons.Mic, null, Modifier.size(28.dp), tint = if (filled) scheme.onPrimary else scheme.onSurfaceVariant)
    }
}

/**
 * The wake marker Kyra picked: a lime glow around the screen edge that pulses once
 * (~600 ms) when the call is heard, then breathes softly while the command window
 * is open, and is gone the moment the command runs or the window closes. Purely
 * visual — no sound, no audio focus, nothing that pauses or ducks the music — and
 * it never takes touches or screen-reader focus, so it can sit over every screen,
 * portrait and landscape alike. [pulse] counts heard calls; each new count pulses.
 */
@Composable
fun WakeGlow(pulse: Int, awaiting: Boolean, enabled: Boolean) {
    if (!enabled) return
    val accent = MaterialTheme.colorScheme.primary
    val flash = remember { Animatable(0f) }
    LaunchedEffect(pulse) {
        if (pulse > 0) {
            flash.snapTo(0f)
            flash.animateTo(1f, tween(180))
            flash.animateTo(0f, tween(420))
        }
    }
    val breathing = if (awaiting) {
        val breath = rememberInfiniteTransition(label = "wakeGlow")
        breath.animateFloat(
            initialValue = .30f, targetValue = .60f,
            animationSpec = infiniteRepeatable(tween(1_100), RepeatMode.Reverse), label = "wakeBreath",
        ).value
    } else 0f
    val strength = maxOf(flash.value, breathing)
    if (strength <= 0f) return
    Canvas(Modifier.fillMaxSize().clearAndSetSemantics {}) {
        // layered strokes: a soft halo melting inward, brightest at the very edge
        listOf(36.dp to .10f, 20.dp to .16f, 10.dp to .26f, 4.dp to .55f).forEach { (width, alpha) ->
            val w = width.toPx()
            drawRect(
                color = accent.copy(alpha = alpha * strength),
                topLeft = Offset(w / 2, w / 2),
                size = Size(size.width - w, size.height - w),
                style = Stroke(w),
            )
        }
    }
}

private sealed interface VoiceUi {
    data object Listening : VoiceUi
    data class Heard(val text: String) : VoiceUi
    data class Problem(val message: String, val canRetry: Boolean = true) : VoiceUi
    data class Unknown(val heard: String) : VoiceUi
}

/**
 * The listening sheet, shown while [origin] is set. The microphone runs only between
 * the tap and the end of one sentence: no wake word, nothing listening in the
 * background, and the sheet says so. [onCommand] receives every understood command;
 * an unknown one stays on the sheet with examples instead of being guessed.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VoiceHost(origin: VoiceOrigin?, phrases: Map<String, String> = emptyMap(), onDismiss: () -> Unit, onCommand: (VoiceCommand, VoiceOrigin) -> Unit) {
    if (origin == null) return
    val context = LocalContext.current
    var ui by remember(origin) { mutableStateOf<VoiceUi>(VoiceUi.Listening) }
    var attempt by remember(origin) { mutableStateOf(0) }
    var usePhoneLanguage by remember(origin) { mutableStateOf(false) }

    val recognizer = remember(origin) {
        if (SpeechRecognizer.isRecognitionAvailable(context)) SpeechRecognizer.createSpeechRecognizer(context) else null
    }
    DisposableEffect(recognizer) { onDispose { recognizer?.destroy() } }

    fun start() {
        val r = recognizer ?: run {
            ui = VoiceUi.Problem("Pengenalan suara tidak tersedia di HP ini.", canRetry = false)
            return
        }
        ui = VoiceUi.Listening
        r.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) { ui = VoiceUi.Listening }
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onPartialResults(partialResults: Bundle?) {
                partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()?.takeIf { it.isNotBlank() }?.let { ui = VoiceUi.Heard(it) }
            }
            override fun onResults(results: Bundle?) {
                // a few alternatives, first understood wins: the recognizer's
                // first guess is not always the command that was said
                val heard = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
                when (val command = bestVoiceCommand(heard, phrases)) {
                    is VoiceCommand.Unknown -> ui = VoiceUi.Unknown(command.heard)
                    else -> { onCommand(command, origin); onDismiss() }
                }
            }
            override fun onError(error: Int) {
                // 12/13: Indonesian not supported on this phone — once more in the phone's own language
                if ((error == 12 || error == 13) && !usePhoneLanguage) {
                    usePhoneLanguage = true
                    attempt++
                    return
                }
                ui = VoiceUi.Problem(
                    when (error) {
                        SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT ->
                            "Tidak terdengar. Coba bicara lebih dekat ke HP."
                        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ->
                            "Izin mikrofon belum diberikan, jadi MUVYN tidak bisa mendengarkan."
                        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT ->
                            "Pengenalan suara butuh internet dan jaringan sedang bermasalah."
                        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Pengenalan suara sedang sibuk. Coba lagi sebentar."
                        SpeechRecognizer.ERROR_AUDIO -> "Mikrofon tidak bisa dipakai sekarang."
                        else -> "Pengenalan suara gagal. Coba lagi."
                    },
                )
            }
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            // Indonesian first (the drivers who asked speak it); the phone's language is the fallback above
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, if (usePhoneLanguage) Locale.getDefault().toLanguageTag() else "id-ID")
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "id-ID")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
            // bias the recognizer toward the call and the commands (Android 13+)
            if (Build.VERSION.SDK_INT >= 33)
                putStringArrayListExtra(RecognizerIntent.EXTRA_BIASING_STRINGS, ArrayList(voiceBiasingPhrases(phrases)))
        }
        runCatching { r.startListening(intent) }.onFailure {
            ui = VoiceUi.Problem("Pengenalan suara tidak bisa dimulai di HP ini.", canRetry = false)
        }
    }

    val askMic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) start()
        else ui = VoiceUi.Problem(
            "Izin mikrofon ditolak, jadi pencarian suara tidak bisa jalan. Izin bisa diberikan lagi lewat tombol di bawah atau pengaturan HP.",
        )
    }
    fun begin() {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) start()
        else askMic.launch(Manifest.permission.RECORD_AUDIO)
    }
    LaunchedEffect(origin, attempt) { begin() }

    val scheme = MaterialTheme.colorScheme
    val state = ui
    ModalBottomSheet(onDismiss, containerColor = scheme.surface) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // Tap mode's marker is this mic swelling gently while it listens; the
            // edge glow is Full voice's, so the two never double up
            val sheetSwell = if (state is VoiceUi.Listening || state is VoiceUi.Heard) {
                val sheetPulse = rememberInfiniteTransition(label = "sheetMic")
                sheetPulse.animateFloat(
                    initialValue = 1f, targetValue = 1.10f,
                    animationSpec = infiniteRepeatable(tween(650), RepeatMode.Reverse), label = "sheetMicSwell",
                ).value
            } else 1f
            Box(
                Modifier.size(88.dp).graphicsLayer { scaleX = sheetSwell; scaleY = sheetSwell }
                    .clip(CircleShape).background(scheme.primary),
                Alignment.Center,
            ) {
                Icon(Icons.Mic, null, Modifier.size(44.dp), tint = scheme.onPrimary)
            }
            when (state) {
                VoiceUi.Listening -> Text("Mendengarkan…", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                is VoiceUi.Heard -> {
                    Text("Mendengarkan…", style = MaterialTheme.typography.titleMedium, color = scheme.onSurfaceVariant)
                    Text("“${state.text}”", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                }
                is VoiceUi.Unknown -> {
                    Text(
                        if (state.heard.isBlank()) "Tidak terdengar." else "“${state.heard}” belum kupahami.",
                        style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center,
                    )
                    Text("Coba salah satu contoh ini:", color = scheme.onSurfaceVariant)
                }
                is VoiceUi.Problem -> Text(state.message, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
            }
            if (state is VoiceUi.Listening || state is VoiceUi.Unknown) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    VOICE_EXAMPLES.forEach { Text(it, color = scheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium) }
                }
            }
            Text(
                "Mikrofon hanya menyala saat kamu mengetuk tombol mic. MUVYN tidak mendengarkan terus-menerus.",
                color = scheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                if (state is VoiceUi.Unknown || (state is VoiceUi.Problem && state.canRetry)) {
                    Button(onClick = { attempt++ }) { Text("Coba lagi") }
                }
                TextButton(onDismiss) { Text(if (state is VoiceUi.Listening || state is VoiceUi.Heard) "Batal" else "Tutup") }
            }
        }
    }
}

/**
 * Full voice: while [active], listen, run each understood command, listen again — no tap
 * per command, for hands that stay on the wheel. It lives only inside the open app: the
 * composition going away (app closed or swiped from recents) destroys the recognizer, and
 * the accent-lit mic on Search/Now playing is the standing indicator. Nothing runs
 * without the wake call ("hey muvyn" or the listener's own phrase, [parseFullVoice]):
 * the music itself is audible to the recognizer, and a sung command word must not flip
 * the player. The call alone opens a [WAKE_WINDOW_MS] window for the next sentence, shown
 * by the mic's thick pale ring via [onAwaiting]. Errors retry after a growing pause ([fullVoiceRetryMs]);
 * a fatal one — permission taken away, no recognizer on this phone — calls [onFatal]
 * once with an honest message and stops.
 *
 * Restarts can beep and ask the phone for audio focus, which paused Kyra's music
 * over and over in v0.1.55 — the player shields the music from focus loss while
 * the session runs (see playerHandlesAudioFocus), and that shield, not a long
 * silence, is what keeps the song playing now. So the session answers fast: the
 * glow lights on the first partial that begins with the call, an exact control
 * command runs from a briefly settled partial, and the silence hints end a
 * sentence about a second after the voice stops instead of four (v0.1.57 felt
 * ignored with the mic close). The call itself is matched fuzzily and the
 * recognizer is biased toward it and asked for a few alternatives, because on
 * Kyra's phone it kept writing the call down as other words ("hejo") and the
 * glow rarely lit (v0.1.58). How much of this a phone honours is up to its
 * speech service.
 */
@Composable
fun FullVoiceHost(active: Boolean, phrases: Map<String, String> = emptyMap(), onAwaiting: (Boolean) -> Unit = {}, onWake: () -> Unit = {}, onCommand: (VoiceCommand) -> Unit, onFatal: (String) -> Unit) {
    if (!active) return
    val context = LocalContext.current
    val command by androidx.compose.runtime.rememberUpdatedState(onCommand)
    val fatal by androidx.compose.runtime.rememberUpdatedState(onFatal)
    val awaiting by androidx.compose.runtime.rememberUpdatedState(onAwaiting)
    val wakeHeard by androidx.compose.runtime.rememberUpdatedState(onWake)
    val ownPhrases by androidx.compose.runtime.rememberUpdatedState(phrases)
    DisposableEffect(Unit) {
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            fatal("Pengenalan suara tidak tersedia di HP ini, jadi Full voice dimatikan.")
            return@DisposableEffect onDispose {}
        }
        val recognizer = SpeechRecognizer.createSpeechRecognizer(context)
        val handler = android.os.Handler(android.os.Looper.getMainLooper())
        var stopped = false
        var failures = 0
        var wakeUntil = 0L
        // the glow already pulsed for the call being spoken: a partial, the window
        // opening and the final result can all report the same call, pulse once.
        // Reset when a fresh session starts or the window closes unused, so the
        // next call pulses again.
        var wakePulseShown = false
        val closeWindow = Runnable { if (!stopped) { wakePulseShown = false; awaiting(false) } }
        var usePhoneLanguage = false
        // one restart at a time: a result, an error and a settled partial can all
        // ask for the next session, and two starts in a row beep and grab focus twice
        var restartQueued = false
        // a command already run from a settled partial: the recognizer's own final
        // callback for that sentence is swallowed, never run twice
        var swallowCallback = false
        var lastPartial = ""
        var confirmPartial: Runnable? = null
        fun pulseWake() { if (!wakePulseShown) { wakePulseShown = true; wakeHeard() } }
        fun intent() = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, if (usePhoneLanguage) Locale.getDefault().toLanguageTag() else "id-ID")
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "id-ID")
            // a few alternatives: the call is often the recognizer's second
            // guess, and bestFullVoice prefers the reading that heard it
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            // bias the recognizer toward the call and the commands, so "hey
            // muvyn" is heard as itself instead of other words (Android 13+;
            // a hint each phone's speech service honours its own way)
            if (Build.VERSION.SDK_INT >= 33)
                putStringArrayListExtra(RecognizerIntent.EXTRA_BIASING_STRINGS, ArrayList(voiceBiasingPhrases(ownPhrases)))
            // short silence hints so a finished sentence ends about a second
            // after the voice stops, not four: at 4 s the call answered far too
            // late (Kyra, v0.1.57). Restarts come a little more often and can
            // beep, but the focus shield keeps them from pausing the music.
            // Hints only — each phone's speech service honours them its own way.
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, FULL_VOICE_MIN_LENGTH_MS)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, FULL_VOICE_COMPLETE_SILENCE_MS)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, FULL_VOICE_POSSIBLY_COMPLETE_SILENCE_MS)
        }
        fun listen(delayMs: Long) {
            if (stopped || restartQueued) return
            restartQueued = true
            handler.postDelayed({
                restartQueued = false
                // the stopped sentence never called back: its swallow must not eat
                // the next session's first result
                swallowCallback = false
                // a fresh session outside the wake window may pulse for its call;
                // inside the window the call already pulsed and must not again
                if (System.currentTimeMillis() >= wakeUntil) wakePulseShown = false
                if (!stopped) runCatching { recognizer.startListening(intent()) }
                    .onFailure { if (!stopped) { stopped = true; fatal("Pengenalan suara tidak bisa dimulai di HP ini, jadi Full voice dimatikan.") } }
            }, delayMs)
        }
        fun openWindow() {
            pulseWake()
            wakeUntil = System.currentTimeMillis() + WAKE_WINDOW_MS
            awaiting(true)
            handler.removeCallbacks(closeWindow)
            handler.postDelayed(closeWindow, WAKE_WINDOW_MS)
        }
        fun runResult(result: FullVoiceResult) {
            when (result) {
                FullVoiceResult.WakeOnly -> openWindow()
                is FullVoiceResult.Run -> {
                    // call and command in one sentence: pulse now unless the
                    // partial already did, or the window's call did
                    if (System.currentTimeMillis() >= wakeUntil) pulseWake()
                    wakeUntil = 0L
                    handler.removeCallbacks(closeWindow)
                    awaiting(false)
                    command(result.command)
                }
                // no wake call: lyrics, conversation, the song itself — let go silently.
                // Inside the window an ununderstood sentence leaves the window open.
                FullVoiceResult.Ignored -> Unit
            }
        }
        recognizer.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onPartialResults(partialResults: Bundle?) {
                if (stopped || swallowCallback) return
                val alternatives = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    .orEmpty().map { it.trim() }.filter { it.isNotEmpty() }
                val heard = alternatives.firstOrNull().orEmpty()
                if (heard.isEmpty() || alternatives.joinToString("|") == lastPartial) return
                lastPartial = alternatives.joinToString("|")
                // the marker answers at once: the first partial that begins with
                // the call lights the glow, no waiting for the sentence to settle
                // or end — that wait is what felt like being ignored (v0.1.57).
                // Any alternative counts: the call may be the second guess.
                if (alternatives.any { fullVoiceWakeHeard(it, ownPhrases) }) pulseWake()
                confirmPartial?.let { handler.removeCallbacks(it) }
                val action = bestFullVoicePartial(alternatives, ownPhrases, awaiting = System.currentTimeMillis() < wakeUntil) ?: return
                if (action == FullVoiceResult.WakeOnly) { openWindow(); return }
                // an exact control command, settled: if the partial is unchanged a
                // moment later it was the whole sentence, so run it now and end the
                // session ourselves instead of waiting out the long silence above
                val confirm = Runnable {
                    if (stopped || swallowCallback || lastPartial != alternatives.joinToString("|")) return@Runnable
                    swallowCallback = true
                    failures = 0
                    runResult(action)
                    runCatching { recognizer.stopListening() }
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
                runResult(bestFullVoice(heard, ownPhrases, awaiting = System.currentTimeMillis() < wakeUntil))
                listen(350)
            }
            override fun onError(error: Int) {
                confirmPartial?.let { handler.removeCallbacks(it) }
                lastPartial = ""
                if (swallowCallback) { swallowCallback = false; return }
                if (stopped) return
                // 12/13: Indonesian not supported on this phone — carry on in the phone's own language
                if ((error == 12 || error == 13) && !usePhoneLanguage) { usePhoneLanguage = true; failures = 0; listen(350); return }
                val wait = fullVoiceRetryMs(error, failures)
                if (wait == null) {
                    stopped = true
                    fatal("Izin mikrofon dicabut, jadi Full voice dimatikan. Nyalakan lagi lewat tombol mic atau Settings.")
                    return
                }
                if (error != SpeechRecognizer.ERROR_NO_MATCH && error != SpeechRecognizer.ERROR_SPEECH_TIMEOUT) failures++
                listen(wait)
            }
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })
        listen(0)
        onDispose {
            stopped = true
            awaiting(false)
            handler.removeCallbacksAndMessages(null)
            runCatching { recognizer.cancel() }
            recognizer.destroy()
        }
    }
}
