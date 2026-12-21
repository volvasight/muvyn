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
 * In Full voice the microphone hears the music too — Kyra's phone proved a sung line can
 * flip it on and off — so nothing runs until the wake call is heard ("hey muvyn", or the
 * listener's own phrase). After the call, only a sentence that plainly asks for something
 * runs; plain words after the call are a song request, because the call already said intent.
 */
fun fullVoiceRuns(command: VoiceCommand): Boolean = when (command) {
    is VoiceCommand.Unknown -> false
    is VoiceCommand.SearchQuery -> command.explicit
    else -> true
}

/** What one Full voice sentence did: ignored (no wake call), the call alone opening the
 *  command window, or a command to run. */
sealed interface FullVoiceResult {
    data object Ignored : FullVoiceResult
    data object WakeOnly : FullVoiceResult
    data class Run(val command: VoiceCommand) : FullVoiceResult
}

/** How long the command window stays open after the wake call alone. */
const val WAKE_WINDOW_MS = 6_000L

/**
 * How long an exact control command in a partial must stay unchanged before it runs.
 * Short on purpose (Kyra, v0.1.57: the call answered far too late with the mic
 * close): 600 ms of settle on top of the recognizer's own lag felt like being
 * ignored. 250 ms still lets a growing sentence ("volume naik" on its way to
 * "volume naik 3") change its mind, because any new partial restarts the wait.
 */
const val FULL_VOICE_PARTIAL_SETTLE_MS = 250L

/**
 * Silence hints for one Full voice listening session, in milliseconds: how long
 * the recognizer is asked to wait after speech before ending the sentence.
 * v0.1.56 asked for 4 s so restarts (and their beeps) stayed rare, but song
 * requests and anything the partial path cannot run then waited those 4 s —
 * Kyra's "telat banget". These shorter hints end a sentence about 1–1.5 s after
 * the voice stops; restarts come a little more often, and the audio-focus
 * shield (see [playerHandlesAudioFocus]) is what keeps them from pausing the
 * music now, not the long silence. Hints only: each phone honours them its way.
 */
const val FULL_VOICE_MIN_LENGTH_MS = 1_000L
const val FULL_VOICE_COMPLETE_SILENCE_MS = 1_500L
const val FULL_VOICE_POSSIBLY_COMPLETE_SILENCE_MS = 1_000L

/**
 * One Full voice sentence. Without the wake call at its start — and outside the window a
 * lone call opened ([awaiting]) — everything is ignored, lyrics and conversation alike,
 * even when they contain command words. "hey muvyn, next" runs at once; "hey muvyn" alone
 * opens the window for the next sentence. The default call is heard in its natural
 * variants (hai/hei/hey/halo + muvyn/muvin); a custom call matches as written.
 */
fun parseFullVoice(raw: String, custom: Map<String, String> = emptyMap(), awaiting: Boolean = false): FullVoiceResult {
    val heard = raw.trim()
    if (heard.isEmpty()) return FullVoiceResult.Ignored
    val tokens = voiceTokens(heard)
    if (tokens.isEmpty()) return FullVoiceResult.Ignored
    val wake = wakePhrases(custom).maxByOrNull { phrase ->
        val n = phrase.size
        if (tokens.size >= n && tokens.take(n).map { it.word } == phrase) n else 0
    }
    val wakeWords = wake?.size ?: 0
    val called = wakeWords > 0 && tokens.take(wakeWords).map { it.word } == wake
    if (!called && !awaiting) return FullVoiceResult.Ignored
    val rest = if (called) heard.substring(tokens[wakeWords - 1].end).trim().trim('.', ',', '!', '?', ':', ';').trim() else heard
    if (rest.isEmpty()) return FullVoiceResult.WakeOnly
    val command = parseVoiceCommand(rest, custom)
    return when {
        command is VoiceCommand.Unknown -> FullVoiceResult.Ignored
        // the call already said intent: plain words after it are the song they want
        command is VoiceCommand.SearchQuery && !command.explicit -> FullVoiceResult.Run(VoiceCommand.PlayQuery(command.query))
        else -> FullVoiceResult.Run(command)
    }
}

/**
 * Whether a still-being-spoken partial already begins with the wake call, so the
 * glow can light the moment the call is heard instead of after the sentence
 * settles or ends (Kyra, v0.1.57: the marker existed but answered far too late).
 * The call must lead the sentence, exactly as in [parseFullVoice]: a lyric that
 * merely contains the words mid-line lights nothing and runs nothing.
 */
fun fullVoiceWakeHeard(raw: String, custom: Map<String, String> = emptyMap()): Boolean {
    val tokens = voiceTokens(raw.trim()).map { it.word }
    if (tokens.isEmpty()) return false
    return wakePhrases(custom).any { phrase -> tokens.size >= phrase.size && tokens.take(phrase.size) == phrase }
}

/** The wake call as word lists: the listener's own phrases, or the default in its variants. */
private fun wakePhrases(custom: Map<String, String>): List<List<String>> {
    val own = customPhrases(custom, "wake")
    if (own.isNotEmpty() && own != listOf(listOf("hey", "muvyn"))) return own
    return listOf("hai", "hei", "hey", "halo").flatMap { greeting ->
        listOf("muvyn", "muvin").map { name -> listOf(greeting, name) }
    }
}

/**
 * How long Full voice waits before listening again after [error] (a SpeechRecognizer
 * error code), given [failures] errors in a row; null means stop for good (permission
 * gone). The wait grows so a dead network or a silent car never becomes a tight loop
 * burning battery: no-match and timeout are the normal quiet case and stay short.
 */
fun fullVoiceRetryMs(error: Int, failures: Int): Long? = when (error) {
    9 -> null // ERROR_INSUFFICIENT_PERMISSIONS: the mic permission was taken away
    // ERROR_NO_MATCH / ERROR_SPEECH_TIMEOUT: nobody said a command. The wait is
    // a balance: every recognizer restart can beep, but while it waits MUVYN is
    // deaf, and at 1.8 s a call spoken into that gap answered seconds late
    // (Kyra, v0.1.57). The focus shield keeps restarts from pausing the music,
    // so the gap can be shorter than v0.1.56 dared; it is still not zero, so a
    // silent car never becomes a tight restart loop.
    7, 6 -> 900L
    else -> minOf(1_000L shl failures.coerceIn(0, 3), 8_000L)
}

/**
 * Whether the player should let Android's audio focus pause or duck it. While a
 * Full voice session is listening it must not: the phone's speech service asks
 * for focus at every recognizer restart, and the music kept pausing as if
 * someone was calling. Outside the session focus behaves as always, so calls
 * and other apps still take over normally. Tap mode never shields.
 */
fun playerHandlesAudioFocus(fullVoiceListening: Boolean): Boolean = !fullVoiceListening

/**
 * What a partial (still-being-spoken) Full voice sentence may do before the
 * recognizer ends it. A longer listening session keeps restarts — and their
 * beeps and focus requests — rare, but a plain command must not wait for the
 * session to time out: an exact control command after the wake call (or inside
 * its window) may run from the partial once it has settled. Song requests
 * never run early, because the query may still grow ("putar Payung" on its way
 * to "putar Payung Teduh"); the wake call alone only opens the window early.
 */
fun fullVoicePartialAction(raw: String, custom: Map<String, String> = emptyMap(), awaiting: Boolean = false): FullVoiceResult? =
    when (val result = parseFullVoice(raw, custom, awaiting)) {
        FullVoiceResult.WakeOnly -> result
        is FullVoiceResult.Run -> when (result.command) {
            is VoiceCommand.PlayQuery, is VoiceCommand.SearchQuery -> null
            else -> result
        }
        FullVoiceResult.Ignored -> null
    }

/** Example commands shown when one is not understood, and under the listening sheet. */
val VOICE_EXAMPLES = listOf(
    "“Hey MUVYN, berikutnya” (Full voice)",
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
fun parseVoiceCommand(raw: String, custom: Map<String, String> = emptyMap()): VoiceCommand {
    val heard = raw.trim()
    if (heard.isEmpty()) return VoiceCommand.Unknown(heard)
    // words for matching; the query is cut from the original text so its spelling survives
    val words = heard.lowercase().replace(Regex("[^\\p{L}\\p{N}% ]"), " ").split(Regex("\\s+")).filter { it.isNotEmpty() }
    if (words.isEmpty()) return VoiceCommand.Unknown(heard)
    val plain = words.joinToString(" ")

    // the listener's own phrases first, in their own language: they win over the built-ins,
    // so "jeda" can mean next if that is what they set. Longest phrase first, so a two-word
    // phrase is not shadowed by a one-word one. Tap mode needs no wake call — the tap is it —
    // and a title containing the wake words stays a title ("putar Hey Muvyn").
    customCommand(heard, words, custom)?.let { return it }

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

private data class VoiceToken(val word: String, val end: Int)

/** Matching words with where each ends in the original text, so a query keeps its spelling. */
private fun voiceTokens(heard: String): List<VoiceToken> =
    Regex("[\\p{L}\\p{N}%]+").findAll(heard).map { VoiceToken(it.value.lowercase(), it.range.last + 1) }.toList()

private fun phraseWords(phrase: String): List<String> =
    phrase.lowercase().replace(Regex("[^\\p{L}\\p{N}% ]"), " ").split(Regex("\\s+")).filter { it.isNotEmpty() }

/** The listener's phrases for one action, as word lists; comma-separated in Settings. */
private fun customPhrases(custom: Map<String, String>, action: String): List<List<String>> =
    custom[action].orEmpty().split(',').map(::phraseWords).filter { it.isNotEmpty() }

/**
 * A custom phrase match, or null. Play/search phrases lead a query; the rest are whole
 * commands (volume phrases may carry a step count, shuffle/repeat an on/off tail).
 */
private fun customCommand(heard: String, words: List<String>, custom: Map<String, String>): VoiceCommand? {
    if (custom.isEmpty()) return null
    val tokens = voiceTokens(heard)
    val core = words.filter { it !in FILLER }
    data class Candidate(val action: String, val phrase: List<String>)
    val candidates = listOf("play", "search", "pause", "resume", "next", "previous", "volume_up", "volume_down", "shuffle", "repeat")
        .flatMap { action -> customPhrases(custom, action).map { Candidate(action, it) } }
        .sortedByDescending { it.phrase.size }
    for ((action, phrase) in candidates) {
        val n = phrase.size
        when (action) {
            "play", "search" -> if (words.size >= n && words.take(n) == phrase) {
                val query = heard.substring(tokens[n - 1].end).trim().trim('.', ',', '!', '?')
                return when {
                    query.isEmpty() && action == "play" -> VoiceCommand.Resume
                    query.isEmpty() || query.lowercase() in GENERIC -> VoiceCommand.Unknown(heard)
                    action == "play" -> VoiceCommand.PlayQuery(query)
                    else -> VoiceCommand.SearchQuery(query, explicit = true)
                }
            }
            "pause", "resume", "next", "previous" -> if (core == phrase) return when (action) {
                "pause" -> VoiceCommand.Pause
                "resume" -> VoiceCommand.Resume
                "next" -> VoiceCommand.Next
                else -> VoiceCommand.Previous
            }
            "volume_up", "volume_down" -> {
                val rest = when {
                    words.take(n) == phrase -> words.drop(n)
                    words.takeLast(n) == phrase -> words.dropLast(n)
                    else -> null
                }
                if (rest != null) {
                    val steps = rest.firstOrNull { it.removeSuffix("%").toIntOrNull() != null }
                        ?.removeSuffix("%")?.toInt()?.coerceIn(1, 10) ?: 1
                    if (rest.all { it.removeSuffix("%").toIntOrNull() != null || it in FILLER })
                        return VoiceCommand.VolumeSteps(if (action == "volume_up") steps else -steps)
                }
            }
            "shuffle", "repeat" -> if (words.take(n) == phrase) {
                val rest = words.drop(n).filter { it !in FILLER }
                val command = when {
                    rest.isEmpty() -> if (action == "shuffle") VoiceCommand.Shuffle(null) else VoiceCommand.Repeat(null)
                    rest.all { it in ON_WORDS } ->
                        if (action == "shuffle") VoiceCommand.Shuffle(true) else VoiceCommand.Repeat(VoiceCommand.Repeat.Mode.ALL)
                    rest.all { it in OFF_WORDS } ->
                        if (action == "shuffle") VoiceCommand.Shuffle(false) else VoiceCommand.Repeat(VoiceCommand.Repeat.Mode.OFF)
                    action == "repeat" && rest.all { it == "satu" || it == "one" || it == "1" } ->
                        VoiceCommand.Repeat(VoiceCommand.Repeat.Mode.ONE)
                    action == "repeat" && rest.all { it == "semua" || it == "all" } ->
                        VoiceCommand.Repeat(VoiceCommand.Repeat.Mode.ALL)
                    else -> null
                }
                if (command != null) return command
            }
        }
    }
    return null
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
