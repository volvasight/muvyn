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
