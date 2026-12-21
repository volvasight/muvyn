package com.volvasight.muvyn.ui.voice

/**
 * What one spoken sentence asks MUVYN to do. Pure: no Android, no player, so every
 * command in Indonesian and English is unit-tested (see VoiceCommandTest).
 *
 * The drivers who asked for this say short things with their hands on the wheel:
 * "putar Payung Teduh", "berikutnya", "volume naik". Anything that is not a known
 * control command is treated as words to search for, never guessed into a control.
 */
sealed interface VoiceCommand {
    /** "putar <query>" / "play <query>": search, then play the top result at once. */
    data class PlayQuery(val query: String) : VoiceCommand
    /** "cari <query>" / "search <query>", or plain words: fill the search box, show results. */
    data class SearchQuery(val query: String, val explicit: Boolean = false) : VoiceCommand
    data object Pause : VoiceCommand
    data object Resume : VoiceCommand
    data object Next : VoiceCommand
    data object Previous : VoiceCommand
    /** [steps] system volume steps up (positive) or down (negative). */
    data class VolumeSteps(val steps: Int) : VoiceCommand
    /** "volume 50" / "volume 50 persen": set the music volume to [percent] of full. */
    data class VolumePercent(val percent: Int) : VoiceCommand
    /** Shuffle on, off, or (null) flipped, like tapping its button. */
    data class Shuffle(val on: Boolean?) : VoiceCommand
    /** Repeat all, one song, off, or (null) cycled, like tapping its button. */
    data class Repeat(val mode: Mode?) : VoiceCommand {
        enum class Mode { ALL, ONE, OFF }
    }
    /** Heard, but not understood: the screen shows [heard] back with examples, and does nothing. */
    data class Unknown(val heard: String) : VoiceCommand
}

/**
 * In Full voice the microphone hears the music too, so only a sentence that plainly asks
 * for something runs: a control word, "putar …" or "cari …". Plain words — sung lyrics,
 * conversation — are let go, never turned into a search nobody asked for.
 */
fun fullVoiceRuns(command: VoiceCommand): Boolean = when (command) {
    is VoiceCommand.Unknown -> false
    is VoiceCommand.SearchQuery -> command.explicit
    else -> true
}

/**
 * How long Full voice waits before listening again after [error] (a SpeechRecognizer
 * error code), given [failures] errors in a row; null means stop for good (permission
 * gone). The wait grows so a dead network or a silent car never becomes a tight loop
 * burning battery: no-match and timeout are the normal quiet case and stay short.
 */
fun fullVoiceRetryMs(error: Int, failures: Int): Long? = when (error) {
    9 -> null // ERROR_INSUFFICIENT_PERMISSIONS: the mic permission was taken away
    7, 6 -> 600L // ERROR_NO_MATCH / ERROR_SPEECH_TIMEOUT: nobody said a command
    else -> minOf(1_000L shl failures.coerceIn(0, 3), 8_000L)
}

/** Example commands shown when one is not understood, and under the listening sheet. */
val VOICE_EXAMPLES = listOf(
    "“Putar Payung Teduh”",
    "“Berikutnya” · “Jeda” · “Lanjut”",
    "“Volume naik” · “Volume 50”",
    "“Acak nyala” · “Ulangi”",
)

/**
 * Reads one recognised sentence. Matching ignores case and punctuation; the query
 * inside "putar …" keeps the speaker's own words (only trimmed), so a title that
 * itself contains a command word — "putar Berhenti di Sini", "play Next to You" —
 * still searches for the title, because the leading verb wins.
 */
fun parseVoiceCommand(raw: String): VoiceCommand {
    val heard = raw.trim()
    if (heard.isEmpty()) return VoiceCommand.Unknown(heard)
    // words for matching; the query is cut from the original text so its spelling survives
    val words = heard.lowercase().replace(Regex("[^\\p{L}\\p{N}% ]"), " ").split(Regex("\\s+")).filter { it.isNotEmpty() }
    if (words.isEmpty()) return VoiceCommand.Unknown(heard)
    val plain = words.joinToString(" ")

    // "putar …" / "play …" with something after it is always a song request
    if (words[0] in PLAY_VERBS) {
        val query = heard.substringAfter(" ", "").trim().trim('.', ',', '!', '?')
        // "putar lagu" names no song; "putar" alone means carry on
        if (query.isEmpty()) return VoiceCommand.Resume
        if (query.lowercase() in GENERIC) return VoiceCommand.Unknown(heard)
        return VoiceCommand.PlayQuery(query)
    }
    if (words[0] in SEARCH_VERBS) {
        val query = heard.substringAfter(" ", "").trim().trim('.', ',', '!', '?')
        if (query.isEmpty() || query.lowercase() in GENERIC) return VoiceCommand.Unknown(heard)
        return VoiceCommand.SearchQuery(query, explicit = true)
    }

    // control commands: polite filler and "lagu ini"-style tails do not change the meaning
    val core = words.filter { it !in FILLER }.joinToString(" ")
    when (core) {
        in PAUSE_WORDS -> return VoiceCommand.Pause
        in RESUME_WORDS -> return VoiceCommand.Resume
        in NEXT_WORDS -> return VoiceCommand.Next
        in PREVIOUS_WORDS -> return VoiceCommand.Previous
    }

    // volume: "volume naik", "naikkan volume", "volume up 3", "volume 50 persen", "keraskan"
    volumeCommand(words)?.let { return it }
    if (words[0] == "volume" || core == "volume") return VoiceCommand.Unknown(heard)

    // shuffle: "acak", "acak nyala", "matikan acak", "shuffle on", "shuffle off"
    shuffleCommand(words)?.let { return it }
    // repeat: "ulangi", "ulangi satu", "matikan ulangi", "repeat one", "repeat off"
    repeatCommand(words)?.let { return it }

    // a lone command-ish verb with nothing to act on is not a song title worth searching
    if (core in LONE_VERBS) return VoiceCommand.Unknown(heard)

    // plain words: search for them, exactly as heard
    return VoiceCommand.SearchQuery(heard.trim('.', ',', '!', '?'))
}

private val PLAY_VERBS = setOf("putar", "play", "mainkan", "setel")
private val SEARCH_VERBS = setOf("cari", "carikan", "search", "find")
private val GENERIC = setOf("lagu", "musik", "music", "song", "songs")
private val LONE_VERBS = setOf("volume", "acak", "shuffle", "ulangi", "repeat", "cari", "search")
private val FILLER = setOf(
    "tolong", "please", "dong", "ya", "dulu", "sekarang", "now", "lagu", "ini", "itu", "the", "song", "music", "musik",
)
private val PAUSE_WORDS = setOf("jeda", "pause", "stop", "berhenti", "hentikan", "diam")
private val RESUME_WORDS = setOf("lanjut", "lanjutkan", "resume", "teruskan", "main", "jalan")
private val NEXT_WORDS = setOf("berikutnya", "selanjutnya", "next", "skip", "lewati", "ganti")
private val PREVIOUS_WORDS = setOf("sebelumnya", "previous", "back", "kembali", "mundur")

private val UP_WORDS = setOf("naik", "naikkan", "tambah", "keraskan", "up", "louder", "raise")
private val DOWN_WORDS = setOf("turun", "turunkan", "kurang", "kurangi", "pelankan", "down", "quieter", "lower")
private val ON_WORDS = setOf("nyala", "nyalakan", "hidup", "hidupkan", "aktif", "aktifkan", "on", "enable")
private val OFF_WORDS = setOf("mati", "matikan", "nonaktif", "nonaktifkan", "off", "disable")

private fun volumeCommand(words: List<String>): VoiceCommand? {
    val hasVolume = "volume" in words || "suara" in words
    val up = words.any { it in UP_WORDS }
    val down = words.any { it in DOWN_WORDS }
    // "keraskan" / "pelankan" alone already name the volume
    if (!hasVolume && !(words.size == 1 && (up || down))) return null
    // "volume 50" / "volume 50 persen" / "volume 50%"
    val number = words.firstOrNull { it.removeSuffix("%").toIntOrNull() != null }?.removeSuffix("%")?.toInt()
    if (number != null && ("persen" in words || "percent" in words || words.any { it.endsWith("%") } || !up && !down)) {
        return VoiceCommand.VolumePercent(number.coerceIn(0, 100))
    }
    if (up == down) return null
    val steps = (number ?: 1).coerceIn(1, 10)
    return VoiceCommand.VolumeSteps(if (up) steps else -steps)
}

private fun shuffleCommand(words: List<String>): VoiceCommand? {
    if (words.none { it == "acak" || it == "shuffle" }) return null
    val rest = words.filter { it != "acak" && it != "shuffle" && it !in FILLER }
    return when {
        rest.isEmpty() -> VoiceCommand.Shuffle(null)
        rest.all { it in ON_WORDS } -> VoiceCommand.Shuffle(true)
        rest.all { it in OFF_WORDS } -> VoiceCommand.Shuffle(false)
        else -> null
    }
}

private fun repeatCommand(words: List<String>): VoiceCommand? {
    if (words.none { it == "ulangi" || it == "repeat" || it == "ulang" }) return null
    val rest = words.filter { it != "ulangi" && it != "repeat" && it != "ulang" && it !in FILLER }
    return when {
        rest.isEmpty() -> VoiceCommand.Repeat(null)
        rest.all { it in ON_WORDS } -> VoiceCommand.Repeat(VoiceCommand.Repeat.Mode.ALL)
        rest.all { it in OFF_WORDS } -> VoiceCommand.Repeat(VoiceCommand.Repeat.Mode.OFF)
        rest.all { it == "satu" || it == "one" || it == "1" } -> VoiceCommand.Repeat(VoiceCommand.Repeat.Mode.ONE)
        rest.all { it == "semua" || it == "all" } -> VoiceCommand.Repeat(VoiceCommand.Repeat.Mode.ALL)
        else -> null
    }
}
