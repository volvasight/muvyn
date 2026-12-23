package com.volvasight.muvyn.ui.settings

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.volvasight.muvyn.BuildConfig
import com.volvasight.muvyn.R
import com.volvasight.muvyn.data.Lyrics
import com.volvasight.muvyn.data.NowPlayingArt
import com.volvasight.muvyn.data.ThemeMode
import com.volvasight.muvyn.data.UpdateState
import com.volvasight.muvyn.ui.Icons
import com.volvasight.muvyn.ui.components.ScreenHeader
import com.volvasight.muvyn.ui.theme.AccentChoice
import kotlinx.coroutines.launch

/** The frame every settings sub-page shares: a header with Back, then the cards. */
@Composable
internal fun Page(title: String, onBack: () -> Unit, bottomInset: Dp, content: @Composable () -> Unit) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = bottomInset + 24.dp)) {
        item { ScreenHeader(title, onBack = onBack) }
        item { content() }
    }
}

@Composable
internal fun Chevron() = Icon(Icons.Chevron, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
internal fun SwitchItem(title: String, subtitle: String, on: Boolean, set: (Boolean) -> Unit) =
    Item(title, subtitle, onClick = { set(!on) }, role = Role.Switch) { Switch(on, null, colors = switchColors()) }

@Composable
fun SoundSettings(vm: SettingsViewModel, onBack: () -> Unit, bottomInset: Dp, onOpenEqualizer: () -> Unit, onOpenLossless: () -> Unit) {
    val s = vm.settings
    val dataSaver by s.dataSaver.collectAsStateWithLifecycle()
    val saveLow by s.saveLow.collectAsStateWithLifecycle()
    val sameLoudness by s.sameLoudness.collectAsStateWithLifecycle()
    val skipSilence by s.skipSilence.collectAsStateWithLifecycle()
    val smartTrim by s.smartTrim.collectAsStateWithLifecycle()
    val jioSaavn by s.jioSaavn.collectAsStateWithLifecycle()
    val hifi by s.hifi.collectAsStateWithLifecycle()
    val monochrome by s.monochrome.collectAsStateWithLifecycle()
    val addOns by s.addOns.collectAsStateWithLifecycle()
    val fade by s.fadeSeconds.collectAsStateWithLifecycle()
    val transition by s.transition.collectAsStateWithLifecycle()
    val mono by s.mono.collectAsStateWithLifecycle()
    val spatialOn by s.spatialOn.collectAsStateWithLifecycle()
    val eqOn by s.eqOn.collectAsStateWithLifecycle()
    val eqPreset by s.eqPreset.collectAsStateWithLifecycle()
    val tune by s.tune.collectAsStateWithLifecycle()
    val voiceMode by s.voiceMode.collectAsStateWithLifecycle()
    val voicePhrases by s.voicePhrases.collectAsStateWithLifecycle()
    val voiceGlow by s.voiceGlow.collectAsStateWithLifecycle()
    var editVoice by remember { mutableStateOf<Map<String, String>?>(null) }
    val context = androidx.compose.ui.platform.LocalContext.current
    var voiceNote by remember { mutableStateOf<String?>(null) }
    // Full voice asks for the microphone the moment it is picked; refused, the choice stays Tap
    val askVoiceMic = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) { s.setVoiceMode(com.volvasight.muvyn.data.VoiceMode.Full); voiceNote = null }
        else voiceNote = "Izin mikrofon ditolak, jadi tetap Tap mic. Izin bisa diberikan lagi lewat pilihan ini atau pengaturan HP."
    }
    Page("Sound & playback", onBack, bottomInset) {
        Group("Quality") {
            SwitchItem("Data saver", "Lower quality on mobile data. Wi-Fi stays high.", dataSaver, s::setDataSaver)
            Item("Lossless", com.volvasight.muvyn.data.source.losslessSummary(hifi, monochrome, addOns), onClick = onOpenLossless) { Chevron() }
            SwitchItem("JioSaavn 320 kbps", "Unofficial, may not work outside India.", jioSaavn, vm::setJioSaavn)
            Item("Save quality", "Songs you save to the phone", below = true) {
                Segments(listOf("High", "Low"), if (saveLow) 1 else 0, Modifier.fillMaxWidth(), fill = true) { s.setSaveLow(it == 1) }
            }
        }
        Group("Volume") {
            SwitchItem("Same loudness for every song", "Quiet songs up, loud ones down.", sameLoudness, s::setSameLoudness)
            SwitchItem("Skip silence", "Jumps over long silences.", skipSilence, s::setSkipSilence)
            if (skipSilence) SilenceControls(s)
            SwitchItem("Smart trim", "Skips talking at the start and end of music videos.", smartTrim, s::setSmartTrim)
        }
        Group("Between songs") {
            Item("Crossfade", "Songs overlap, on the beat when they can.", below = true) {
                Segments(FADES.map { if (it == 0) "Off" else "$it s" }, FADES.indexOf(fade).coerceAtLeast(0), Modifier.fillMaxWidth(), fill = true) { s.setFadeSeconds(FADES[it]) }
            }
            if (fade > 0) Item("Transition", "How one song runs into the next. Auto picks for each pair.", below = true) {
                Segments(com.volvasight.muvyn.player.TransitionStyle.entries.map { it.label.substringBefore(' ') }, transition, Modifier.fillMaxWidth(), fill = true) { s.setTransition(it) }
            }
        }
        Group("Voice control") {
            Item(
                "Voice control",
                when (voiceMode) {
                    com.volvasight.muvyn.data.VoiceMode.Tap -> "Tap mic: ketuk tombol mic, lalu bilang perintahnya. Mikrofon hanya menyala saat itu."
                    com.volvasight.muvyn.data.VoiceMode.Full -> "Full voice: panggil dulu \"hey muvyn\" (atau panggilanmu sendiri), baru perintahnya jalan — musik dan obrolan tanpa panggilan diabaikan. Ketuk tombol mic yang menyala untuk berhenti."
                },
                below = true,
            ) {
                Segments(listOf("Tap mic", "Full voice"), voiceMode.ordinal, Modifier.fillMaxWidth(), fill = true) { pick ->
                    if (pick == 0) { s.setVoiceMode(com.volvasight.muvyn.data.VoiceMode.Tap); voiceNote = null }
                    else if (androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED) {
                        s.setVoiceMode(com.volvasight.muvyn.data.VoiceMode.Full); voiceNote = null
                    } else askVoiceMic.launch(android.Manifest.permission.RECORD_AUDIO)
                }
            }
            Item(
                "Perintah saya",
                "Panggilan \"${voicePhrases["wake"] ?: "hey muvyn"}\" dan frasa perintah versimu sendiri, bahasa apa pun. Perintah bawaan tetap jalan.",
                onClick = { editVoice = voicePhrases },
            ) { Chevron() }
            SwitchItem(
                "Penanda panggilan",
                "Glow lime di tepi layar + tombol mic berdenyut saat panggilanmu terdengar dan selama menunggu perintah. Murni visual, musik tidak terganggu.",
                voiceGlow, s::setVoiceGlow,
            )
            Item(
                "Tentang Full voice",
                "Full voice memakai mikrofon terus-menerus, jadi baterai lebih boros. Suaramu diubah jadi teks oleh layanan pengenalan suara HP-mu, dan musik yang sedang main bisa ikut terdengar olehnya — karena itu perintah hanya jalan sesudah panggilanmu (\"hey muvyn, berikutnya\" dalam satu kalimat, atau panggilan saja lalu perintahnya dalam 6 detik; tepi layar menyala lime dan cincin mic menebal saat menunggu). Tanpa panggilan, lirik dan obrolan diabaikan. Selama sesi jalan, musik tidak lagi dijeda atau dikecilkan oleh layanan suara HP; perilaku bunyi bip dan dengarnya bisa beda-beda tiap HP. Sesi tetap jalan saat MUVYN diminimize atau layar mati, sebagai layanan latar dengan notifikasi (ada tombol Berhenti) dan indikator mic dari sistem; berhenti total lewat tombol mic, notifikasi itu, atau ganti ke Tap mic. HP yang galak soal baterai bisa membunuh layanannya — kalau indikatornya hilang, nyalakan lagi. Default-nya tetap Tap mic.",
            )
            voiceNote?.let { Item("Izin mikrofon", it) }
        }
        Group("Headphones") {
            SwitchItem("Mono audio", "Left and right mixed into one. For one earbud or hearing in one ear.", mono, s::setMono)
            SwitchItem("Spatial audio", "For headphones: a little of each side reaches the other ear, like speakers.", spatialOn, s::setSpatialOn)
            if (spatialOn) SpatialControls(s)
            Item("Equalizer & tuning", onClick = onOpenEqualizer) {
                androidx.compose.foundation.layout.Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically, horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(6.dp)) {
                    Text(if (eqOn) eqPreset ?: "Custom" else if (!tune.neutral) "Tuning" else "Off", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Chevron()
                }
            }
        }
    }
    editVoice?.let { draft ->
        val labels = listOf(
            "wake" to "Panggilan (wake word)", "play" to "Putar lagu", "search" to "Cari lagu",
            "pause" to "Jeda", "resume" to "Lanjut", "next" to "Berikutnya", "previous" to "Sebelumnya",
            "volume_up" to "Volume naik", "volume_down" to "Volume turun", "shuffle" to "Acak", "repeat" to "Ulangi",
        )
        AlertDialog(
            onDismissRequest = { editVoice = null },
            title = { Text("Perintah saya") },
            text = {
                Column(
                    Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        "Isi frasa versimu sendiri, bahasa apa pun; beberapa frasa dipisah koma. Kosongkan untuk memakai bawaan Indonesia/Inggris, yang tetap jalan di samping frasamu. Frasamu menang kalau bentrok.",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    labels.forEach { (key, label) ->
                        androidx.compose.material3.OutlinedTextField(
                            value = draft[key].orEmpty(),
                            onValueChange = { editVoice = draft + (key to it.replace('\n', ' ')) },
                            label = { Text(label) },
                            placeholder = { Text(if (key == "wake") "hey muvyn" else "mis. sabanjure, gas") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    TextButton(onClick = { s.resetVoicePhrases(); editVoice = null }) { Text("Reset ke bawaan") }
                }
            },
            confirmButton = { TextButton(onClick = { s.setVoicePhrases(draft); editVoice = null }) { Text("Simpan") } },
            dismissButton = { TextButton(onClick = { editVoice = null }) { Text("Batal") } },
        )
    }
}

@Composable
fun LookSettings(vm: SettingsViewModel, onBack: () -> Unit, bottomInset: Dp) {
    val s = vm.settings
    val theme by s.theme.collectAsStateWithLifecycle()
    val nowPlayingArt by s.nowPlayingArt.collectAsStateWithLifecycle()
    val pureBlack by s.pureBlack.collectAsStateWithLifecycle()
    val accent by s.accent.collectAsStateWithLifecycle()
    val accentColor by s.accentColor.collectAsStateWithLifecycle()
    val userName by s.name.collectAsStateWithLifecycle()
    var pickAccent by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    var editName by remember { mutableStateOf<String?>(null) }
    val fanartKey by s.fanartKey.collectAsStateWithLifecycle()
    var editKey by remember { mutableStateOf<String?>(null) }
    Page("Look", onBack, bottomInset) {
        Group("") { Item("Name", userName.ifEmpty { "Not set" }, onClick = { editName = userName }) { Chevron() } }
        Group("Colours") {
            Item("Theme", below = true) {
                Segments(listOf("Phone", "Light", "Dark"), theme.ordinal, Modifier.fillMaxWidth(), fill = true) { s.setTheme(ThemeMode.entries[it]) }
            }
            SwitchItem("Pure black", "Black instead of dark grey. Saves battery on OLED.", pureBlack, s::setPureBlack)
            Item("Accent colour", AccentChoice.of(accent).label, onClick = { pickAccent = true }) {
                androidx.compose.foundation.layout.Box(
                    Modifier.border(1.dp, MaterialTheme.colorScheme.outline, CircleShape).padding(3.dp).size(26.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary),
                )
            }
        }
        Group("Now playing") {
            Item("Cover, vinyl or poster", below = true) {
                Segments(listOf("Cover", "Vinyl", "Poster"), nowPlayingArt.ordinal, Modifier.fillMaxWidth(), fill = true) { s.setNowPlayingArt(NowPlayingArt.entries[it]) }
            }
        }
        Group("Artist pages") {
            Item(
                "Artist logos",
                when { BUILT_IN_LOGOS && fanartKey.isNotEmpty() -> "On · with your own fanart.tv key"; BUILT_IN_LOGOS || fanartKey.isNotEmpty() -> "On"; else -> "Add a free fanart.tv key to show official artist logos" },
                onClick = { editKey = fanartKey },
            ) { Chevron() }
        }
    }
    if (pickAccent) AccentPicker(accent, accentColor, { c, color -> s.setAccent(c, color); pickAccent = false }, { pickAccent = false })
    editKey?.let { text ->
        val links = androidx.compose.ui.platform.LocalUriHandler.current
        AlertDialog(
            onDismissRequest = { editKey = null },
            title = { Text("Artist logos") },
            text = {
                androidx.compose.foundation.layout.Column(verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) {
                    Text(
                        if (BUILT_IN_LOGOS) "Artist pages show the artist's official logo from fanart.tv when there is one. Your own fanart.tv key is optional: with it, new logos show up sooner."
                        else "With your own fanart.tv key, artist pages show the artist's official logo when there is one. Leave it empty to turn this off.",
                    )
                    androidx.compose.material3.OutlinedTextField(
                        text, { editKey = it.trim() }, singleLine = true, label = { Text("fanart.tv key") },
                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(autoCorrectEnabled = false),
                    )
                    TextButton({ links.openUri("https://fanart.tv/get-an-api-key/") }) { Text("Get a free key") }
                }
            },
            confirmButton = { TextButton({ vm.setFanartKey(text); editKey = null }) { Text("Save") } },
            dismissButton = { TextButton({ editKey = null }) { Text("Cancel") } },
        )
    }
    editName?.let { text ->
        AlertDialog(
            onDismissRequest = { editName = null },
            title = { Text("Your name") },
            text = {
                androidx.compose.material3.OutlinedTextField(
                    text, { editName = com.volvasight.muvyn.data.cutName(it.replace('\n', ' ')) }, singleLine = true,
                    placeholder = { Text("Name or nickname") },
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(capitalization = androidx.compose.ui.text.input.KeyboardCapitalization.Words, autoCorrectEnabled = false),
                )
            },
            confirmButton = { TextButton({ s.setName(text); editName = null }) { Text("Save") } },
            dismissButton = { TextButton({ editName = null }) { Text("Cancel") } },
        )
    }
}

@Composable
fun PhoneSettings(vm: SettingsViewModel, onBack: () -> Unit, bottomInset: Dp) {
    val hideNonMusic by vm.settings.hideNonMusic.collectAsStateWithLifecycle()
    Page("Music on your phone", onBack, bottomInset) {
        Group("") { SwitchItem("Hide non-music audio", "Clips under 30 seconds, voice notes, recordings, system sounds.", hideNonMusic, vm.settings::setHideNonMusic) }
    }
}

@Composable
fun LyricsSettings(vm: SettingsViewModel, onBack: () -> Unit, bottomInset: Dp) {
    val lyricsOff by vm.settings.lyricsOff.collectAsStateWithLifecycle()
    val translate by vm.settings.lyricsTranslate.collectAsStateWithLifecycle()
    val wordSync by vm.settings.lyricsWordSync.collectAsStateWithLifecycle()
    val floating by vm.settings.floatingLyrics.collectAsStateWithLifecycle()
    val lockLyrics by vm.settings.lockLyrics.collectAsStateWithLifecycle()
    val context = androidx.compose.ui.platform.LocalContext.current
    var islandCanDraw by remember(context) {
        mutableStateOf(com.volvasight.muvyn.player.Island.canDraw(context))
    }
    // Overlay permission is granted in Android Settings, outside this page.
    // Refresh it on return and start at once if the switch was left on.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        islandCanDraw = com.volvasight.muvyn.player.Island.canDraw(context)
        if (floating) com.volvasight.muvyn.player.Island.startIfAllowed(context, enabled = true)
    }
    Page("Lyrics", onBack, bottomInset) {
        Group("Translation") {
            SwitchItem(
                "Translate lyrics automatically",
                "Each line translated into your phone's language, italic under it. Uses Google Translate; lines already in your language stay as they are.",
                translate, vm.settings::setLyricsTranslate,
            )
        }
        Group("Timing") {
            SwitchItem(
                "Prioritise word sync",
                "Lyrics timed word by word win over line-by-line ones, so the sung word lights up. Sources keep being asked until one answers word by word.",
                wordSync, vm.settings::setLyricsWordSync,
            )
        }
        Group("Island") {
            SwitchItem(
                "Island mini player",
                if (floating && !islandCanDraw)
                    "The switch is on, but Android has not granted permission to draw over other apps yet, so the island cannot appear. Grant that one permission and come back to MUVYN; the island starts by itself."
                else
                    "A black pill at the top of the screen over other apps: small cover plus the line being sung. Tap it for a mini player (prev, play/pause, next), swipe up to hide it a while, ✕ turns it off. Android will ask once for permission to draw over other apps; nothing else is needed. If that permission is still missing, the switch stays on and the island starts when you return after granting it.",
                floating, { on ->
                    vm.settings.setFloatingLyrics(on)
                    islandCanDraw = com.volvasight.muvyn.player.Island.canDraw(context)
                    if (!on) {
                        com.volvasight.muvyn.player.Island.stop(context)
                    } else if (islandCanDraw) {
                        // Permission already exists: appear now, without waiting
                        // for another lifecycle or player-state change.
                        com.volvasight.muvyn.player.Island.start(context)
                    } else {
                        runCatching {
                            context.startActivity(
                                android.content.Intent(
                                    android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                    android.net.Uri.parse("package:" + context.packageName),
                                )
                            )
                        }
                    }
                },
            )
        }
        Group("Layar kunci") {
            SwitchItem(
                "Lirik di layar kunci",
                "Baris yang sedang dinyanyikan tampil sebagai notifikasi senyap di samping pemutar, jadi kelihatan di layar kunci. Tanpa izin tambahan — izin notifikasi pemutar yang sudah ada cukup, dan tidak ada gambar melayang di layar kunci. Liriknya dicari otomatis selagi lagu main. Matikan kalau tidak mau lirik kelihatan orang lain.",
                lockLyrics, vm.settings::setLockLyrics,
            )
        }
        Group("Sources") {
            Lyrics.SOURCES.forEach { name ->
                val on = name !in lyricsOff
                SwitchItem(
                    name, when (name) {
                        Lyrics.YOUTUBE_MUSIC -> "Line by line, from LyricFind. Made for that exact upload, so covers and DJ versions get theirs."
                        Lyrics.BETTER_LYRICS -> "Word by word."
                        Lyrics.LRC_RED -> "Word by word."
                        Lyrics.PORTATO -> "Word by word, a big catalogue."
                        Lyrics.SIMPMUSIC -> "Word by word, written by listeners. From SimpMusic Lyrics."
                        Lyrics.NETEASE -> "Word by word, from NetEase Cloud Music. Unofficial, may stop working."
                        Lyrics.DEEZER -> "Word by word, from Deezer. Unofficial, may stop working."
                        Lyrics.UNISON -> "Written by listeners."
                        Lyrics.LASTWAVE -> "Word or line by line, from Lastwave Lyrics (clashgram.org)."
                        Lyrics.KUGOU -> "Word by word, from KuGou. Unofficial, may stop working."
                        Lyrics.LYRICS_PLUS -> "Word by word, gathered by LyricsPlus."
                        else -> "Line by line, the last choice."
                    }, on,
                ) { vm.settings.setLyricsSource(name, it) }
            }
        }
    }
}

@Composable
fun HistorySettings(vm: SettingsViewModel, onBack: () -> Unit, bottomInset: Dp) {
    val searches by vm.recentSearches.list.collectAsStateWithLifecycle()
    var confirm by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    Page("History", onBack, bottomInset) {
        Group("") {
            Item("Clear recent searches", if (searches.isEmpty()) "Nothing to clear" else "${searches.size} saved", onClick = vm::clearSearches)
            Item("Clear listening history", "Empties Recently played, Most played and Taste", danger = true, onClick = { confirm = true })
        }
    }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text("Clear listening history?") },
        text = { Text("Recently played, Most played and Taste start empty. Saved songs and playlists stay.") },
        confirmButton = { TextButton({ vm.clearHistory(); confirm = false }, colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) { Text("Clear") } },
        dismissButton = { TextButton({ confirm = false }) { Text("Keep it") } },
    )
}

@Composable
fun AboutSettings(updates: com.volvasight.muvyn.data.Updates, onBack: () -> Unit, bottomInset: Dp) {
    var showQris by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    val update by updates.state.collectAsStateWithLifecycle()
    val newer = when (val u = update) {
        is UpdateState.Available -> u.release; is UpdateState.Failed -> u.release; is UpdateState.Ready -> u.release
        is UpdateState.Downloading -> u.release; UpdateState.None -> null
    }
    Page("About", onBack, bottomInset) {
        Group("") {
            Item(
                "MUVYN",
                "Version ${BuildConfig.VERSION_NAME}" + when (update) {
                    is UpdateState.Downloading -> " · downloading ${newer!!.version}…"
                    UpdateState.None -> ""
                    else -> " · ${newer!!.version} is out"
                },
                onClick = if (newer != null && update !is UpdateState.Downloading) updates::update else null,
            ) { if (newer != null && update !is UpdateState.Downloading) Text("Update", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge) }
            Item("Move with Music", "A fork of Alnyz's open-source music player, free software under the GPL-3.0 licence. Not affiliated with Spotify or YouTube.")
            Item("Music from YouTube", "Through NewPipe Extractor ${BuildConfig.NEWPIPE_VERSION}.")
            Item("Island", "Inspired by Tepi by odlaver (MIT). MUVYN\u2019s island is its own code and reads its own player.")
            Item("Lyrics", "Each source gets the song's title, artist and length; YouTube Music gets the song's YouTube id.")
            if (BUILT_IN_LOGOS) Item("Artist logos", "Official logos from fanart.tv.")
        }
        Column(
            Modifier.fillMaxWidth().padding(top = 36.dp, bottom = 8.dp),
            Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally,
        ) {
            androidx.compose.material3.Button(onClick = { showQris = true }) { Text("Buy me a coffee") }
            Text("by", Modifier.padding(top = 20.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Image(
                painterResource(R.drawable.abah_wae_profile), "abah_wae",
                Modifier.size(52.dp).clip(CircleShape), contentScale = ContentScale.Crop,
            )
            Text("abah_wae", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
        }
    }
    if (showQris) QrisDialog { showQris = false }
}

/** The support QRIS on a white card so any banking app can scan it, with a save-to-gallery button. */
@Composable
private fun QrisDialog(onClose: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var saving by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Buy me a coffee") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Scan with any QRIS app to support MUVYN. Thank you!")
                Image(
                    painterResource(R.drawable.qris_support), "QRIS code to support MUVYN",
                    Modifier.fillMaxWidth().clip(androidx.compose.foundation.shape.RoundedCornerShape(16.dp))
                        .background(androidx.compose.ui.graphics.Color.White).padding(16.dp),
                    contentScale = ContentScale.FillWidth,
                )
            }
        },
        confirmButton = {
            TextButton(
                {
                    if (!saving) {
                        saving = true
                        scope.launch {
                            val ok = runCatching { saveQris(context) }.isSuccess
                            saving = false
                            android.widget.Toast.makeText(
                                context,
                                if (ok) "QRIS saved to Pictures/MUVYN" else "Couldn't save the QRIS",
                                android.widget.Toast.LENGTH_SHORT,
                            ).show()
                        }
                    }
                },
                enabled = !saving,
            ) { Text(if (saving) "Saving…" else "Download QRIS") }
        },
        dismissButton = { TextButton(onClose) { Text("Close") } },
    )
}

/**
 * Saves the bundled QRIS (decoded and re-encoded as PNG, lossless so the code stays exact) to Pictures/MUVYN.
 * Android 10+ goes through MediaStore with no permission; older Android writes to the app's own external
 * Pictures folder (also no permission) and asks the media scanner to index it for the gallery.
 */
private suspend fun saveQris(context: android.content.Context) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
    val bitmap = android.graphics.BitmapFactory.decodeResource(context.resources, R.drawable.qris_support)
        ?: error("Couldn't save the QRIS")
    val bytes = java.io.ByteArrayOutputStream().use { out ->
        bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out); out.toByteArray()
    }
    if (android.os.Build.VERSION.SDK_INT >= 29) {
        val files = context.contentResolver
        val relativePath = "${android.os.Environment.DIRECTORY_PICTURES}/MUVYN"
        // downloading again reuses the QRIS already in Pictures/MUVYN (rewritten, so it stays the
        // current code) instead of MediaStore minting "muvyn-qris (1).png", "(2)", … every time.
        // RELATIVE_PATH is stored with or without a trailing slash depending on the Android version.
        val existing = files.query(
            android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            arrayOf(android.provider.MediaStore.Images.Media._ID),
            "${android.provider.MediaStore.Images.Media.DISPLAY_NAME} = ? AND " +
                "(${android.provider.MediaStore.Images.Media.RELATIVE_PATH} = ? OR ${android.provider.MediaStore.Images.Media.RELATIVE_PATH} = ?)",
            arrayOf("muvyn-qris.png", relativePath, "$relativePath/"),
            null,
        )?.use { cursor ->
            if (cursor.moveToFirst()) android.content.ContentUris.withAppendedId(
                android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                cursor.getLong(0),
            ) else null
        }
        if (existing != null) {
            // "wt" truncates first, so the reused file holds exactly the new PNG
            files.openOutputStream(existing, "wt")?.use { it.write(bytes) } ?: error("Couldn't save the QRIS")
        } else {
            val values = android.content.ContentValues().apply {
                put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, "muvyn-qris.png")
                put(android.provider.MediaStore.Images.Media.MIME_TYPE, "image/png")
                put(android.provider.MediaStore.Images.Media.RELATIVE_PATH, relativePath)
                put(android.provider.MediaStore.Images.Media.IS_PENDING, 1)
            }
            val uri = files.insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: error("Couldn't save the QRIS")
            try {
                files.openOutputStream(uri)?.use { it.write(bytes) } ?: error("Couldn't save the QRIS")
                files.update(uri, android.content.ContentValues().apply {
                    put(android.provider.MediaStore.Images.Media.IS_PENDING, 0)
                }, null, null)
            } catch (e: Exception) {
                files.delete(uri, null, null)
                throw e
            }
        }
    } else {
        val dir = java.io.File(context.getExternalFilesDir(android.os.Environment.DIRECTORY_PICTURES), "MUVYN")
        check(dir.exists() || dir.mkdirs()) { "Couldn't save the QRIS" }
        val file = java.io.File(dir, "muvyn-qris.png")
        file.writeBytes(bytes)
        android.media.MediaScannerConnection.scanFile(context, arrayOf(file.absolutePath), arrayOf("image/png"), null)
    }
    Unit
}

/** A build may carry its own fanart.tv key, so official logos need nothing from the listener. */
private val BUILT_IN_LOGOS = BuildConfig.FANART_PROJECT_KEY.isNotEmpty()

@Composable
fun ChangeLogSettings(updates: com.volvasight.muvyn.data.Updates, onBack: () -> Unit, bottomInset: Dp) {
    val log by updates.log.collectAsStateWithLifecycle()
    val failed by updates.logFailed.collectAsStateWithLifecycle()
    androidx.compose.runtime.LaunchedEffect(Unit) { updates.loadLog() }
    val scheme = MaterialTheme.colorScheme
    val links = androidx.compose.ui.platform.LocalUriHandler.current
    Page("Change log", onBack, bottomInset) {
        if (failed) Text(
            if (log.isEmpty()) "Couldn't load the change log. Try again when you're online." else "Couldn't load, showing the last list.",
            Modifier.padding(horizontal = 20.dp, vertical = 8.dp), style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant,
        ) else if (log.isEmpty()) Text("Loading…", Modifier.padding(horizontal = 20.dp, vertical = 8.dp), style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
        log.forEach { e ->
            val mine = e.version == BuildConfig.VERSION_NAME
            Group("") {
                // the whole card opens that release on GitHub; the notes themselves can still be
                // selected and copied, and a plain address in them opens on its own
                androidx.compose.foundation.layout.Column(
                    Modifier.fillMaxWidth()
                        .clickable(role = Role.Button, onClickLabel = "Open the ${e.version} release page") { links.openUri(e.pageUrl) }
                        .padding(16.dp),
                    verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(6.dp),
                ) {
                    androidx.compose.foundation.layout.Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically, horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) {
                        Text("Version ${e.version}", style = MaterialTheme.typography.titleSmall, color = scheme.onSurface)
                        if (mine) Text("You have this", style = MaterialTheme.typography.labelMedium, color = scheme.primary)
                        androidx.compose.foundation.layout.Spacer(Modifier.weight(1f))
                        Chevron()
                    }
                    logDate(e.date)?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant) }
                    val notes = com.volvasight.muvyn.data.plainNotes(e.notes)
                    if (notes.isNotEmpty()) androidx.compose.foundation.text.selection.SelectionContainer {
                        Text(linkedNotes(notes, scheme.primary), style = MaterialTheme.typography.bodyMedium, color = scheme.onSurface)
                    }
                }
            }
        }
    }
}

/** Release notes with any plain web address in them tappable, in the accent colour. */
private fun linkedNotes(notes: String, linkColor: androidx.compose.ui.graphics.Color) =
    androidx.compose.ui.text.buildAnnotatedString {
        var at = 0
        for (m in Regex("https?://\\S+").findAll(notes)) {
            // a full stop or closing bracket right after an address belongs to the sentence, not the address
            val url = m.value.trimEnd('.', ',', ')', ']', '!')
            append(notes.substring(at, m.range.first))
            withLink(
                androidx.compose.ui.text.LinkAnnotation.Url(
                    url,
                    androidx.compose.ui.text.TextLinkStyles(
                        androidx.compose.ui.text.SpanStyle(color = linkColor, textDecoration = androidx.compose.ui.text.style.TextDecoration.Underline),
                    ),
                ),
            ) { append(url) }
            at = m.range.first + url.length
        }
        append(notes.substring(at))
    }

/** "14 Nov 2026" from GitHub's "2026-11-14T09:12:00Z"; null when there is no date. */
private fun logDate(iso: String): String? = runCatching {
    java.time.LocalDate.parse(iso.take(10)).format(java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy"))
}.getOrNull()
