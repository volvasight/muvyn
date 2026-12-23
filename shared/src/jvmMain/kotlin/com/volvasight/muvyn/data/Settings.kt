package com.volvasight.muvyn.data

import com.volvasight.muvyn.player.EQ_BANDS
import com.volvasight.muvyn.player.EqShape
import com.volvasight.muvyn.player.EQ_PRESETS
import com.volvasight.muvyn.player.AUTOEQ_PREFIX
import com.volvasight.muvyn.player.eqFromOldBands
import com.volvasight.muvyn.player.SoundStyle
import com.volvasight.muvyn.data.source.AddOn
import com.volvasight.muvyn.data.source.validated
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn

enum class ThemeMode { PHONE, LIGHT, DARK }

/** What fills Now playing's cover area: the plain cover, the big spinning vinyl, or the poster hero. */
enum class NowPlayingArt { Cover, Vinyl, Poster }

/** The layout after this one when the art (or its switch) is tapped: Cover → Vinyl → Poster → Cover. */
fun NowPlayingArt.next(): NowPlayingArt = when (this) {
    NowPlayingArt.Cover -> NowPlayingArt.Vinyl
    NowPlayingArt.Vinyl -> NowPlayingArt.Poster
    NowPlayingArt.Poster -> NowPlayingArt.Cover
}

/** How the sung words are drawn, in the Poster and on the full lyrics page alike; one button changes both. */
enum class LyricsStyle(val label: String) {
    Classic("Classic"), Impact("Impact"), NightGlass("Night Glass"),
    Pop("Pop"), Kinetic("Kinetic"), Drift("Drift"), Wave("Wave"), Glitch("Glitch");

    /** Kyra's alignment, portrait, landscape and Poster alike: Classic and Night Glass
     *  read from the left; every other style centres its words and translation. */
    val centered: Boolean get() = this != Classic && this != NightGlass
}

/** How voice control is called: one tap of the mic per command (the default), or Full voice,
 *  which keeps listening and runs each command as it is heard. Full voice is opt-in only. */
enum class VoiceMode { Tap, Full }

/** The voice actions a listener can give their own phrases, in Settings order. "wake" is the
 *  Full voice call ("hey muvyn"); the rest name player commands. Values are comma-separated
 *  phrases in any language, so a driver can speak the way they actually talk. */
val VOICE_PHRASE_KEYS = listOf(
    "wake", "play", "search", "pause", "resume", "next", "previous",
    "volume_up", "volume_down", "shuffle", "repeat",
)
const val DEFAULT_WAKE_PHRASE = "hey muvyn"
const val VOICE_PHRASE_MAX_COUNT = 8
const val VOICE_PHRASE_MAX_LENGTH = 48

/** [raw] made safe to store and match: known actions only, at most [VOICE_PHRASE_MAX_COUNT]
 *  phrases each, each cut to [VOICE_PHRASE_MAX_LENGTH] characters, no line breaks. A blank
 *  wake phrase falls back to the default — Full voice always needs its call. */
fun cleanVoicePhrases(raw: Map<String, String>): Map<String, String> {
    val cleaned = VOICE_PHRASE_KEYS.mapNotNull { key ->
        val phrases = raw[key].orEmpty().split(',').map { it.replace(Regex("[\t\n\r]"), " ").trim().take(VOICE_PHRASE_MAX_LENGTH).trim() }
            .filter { it.isNotEmpty() }.distinctBy { it.lowercase() }.take(VOICE_PHRASE_MAX_COUNT)
        if (phrases.isEmpty()) null else key to phrases.joinToString(", ")
    }.toMap()
    return if ("wake" in cleaned) cleaned else cleaned + ("wake" to DEFAULT_WAKE_PHRASE)
}

fun encodeVoicePhrases(phrases: Map<String, String>): String =
    cleanVoicePhrases(phrases).entries.joinToString("\n") { (k, v) -> "$k=$v" }

fun decodeVoicePhrases(raw: String?): Map<String, String> = cleanVoicePhrases(
    raw.orEmpty().lines().mapNotNull { line ->
        val i = line.indexOf('=')
        if (i <= 0) null else line.substring(0, i).trim() to line.substring(i + 1)
    }.toMap(),
)

const val FIRST_LAUNCH_SEEN = "first_launch_seen"

/**
 * The few choices on the Settings page, kept on the phone. Each change is saved at once.
 * [secrets] holds the one credential among them (the listener's fanart.tv key) apart from [prefs], so the
 * phone's own backup can carry the settings without carrying the key; left out, it is [prefs] itself.
 */
class Settings(private val prefs: Prefs, private val secrets: Prefs = prefs) {
    private val _dataSaver = MutableStateFlow(prefs.getBoolean(DATA_SAVER, false))
    private val _saveLow = MutableStateFlow(prefs.getBoolean(SAVE_LOW, false))
    private val _theme = MutableStateFlow(runCatching { ThemeMode.valueOf(prefs.getString(THEME, null)!!) }.getOrDefault(ThemeMode.PHONE))

    /** Lowest quality while on mobile data; Wi-Fi always plays high. */
    val dataSaver: StateFlow<Boolean> = _dataSaver
    /** Songs saved to the phone in low quality instead of high. */
    val saveLow: StateFlow<Boolean> = _saveLow
    val theme: StateFlow<ThemeMode> = _theme
    private val _keepScreenOn = MutableStateFlow(prefs.getBoolean(KEEP_SCREEN_ON, false))
    /** The screen stays on while Now playing is open and a song plays. Off until chosen in the song menu. */
    val keepScreenOn: StateFlow<Boolean> = _keepScreenOn
    private val _sameLoudness = MutableStateFlow(prefs.getBoolean(SAME_LOUDNESS, true))
    /** Quiet songs turned up, loud ones down. On unless turned off. */
    val sameLoudness: StateFlow<Boolean> = _sameLoudness
    private val _skipSilence = MutableStateFlow(prefs.getBoolean(SKIP_SILENCE, false))
    /** Silence inside songs is jumped over. */
    val skipSilence: StateFlow<Boolean> = _skipSilence
    fun setSkipSilence(on: Boolean) { _skipSilence.value = on; prefs.edit().putBoolean(SKIP_SILENCE, on).apply() }

    private val _smartTrim = MutableStateFlow(prefs.getBoolean(SMART_TRIM, true))
    /** Talking at the start and end of music videos is skipped, from SponsorBlock's shared list. On unless turned off. */
    val smartTrim: StateFlow<Boolean> = _smartTrim
    fun setSmartTrim(on: Boolean) { _smartTrim.value = on; prefs.edit().putBoolean(SMART_TRIM, on).apply() }

    private val _speed = MutableStateFlow(prefs.getFloat(SPEED, 1f))
    /** Playback speed, 0.5 to 2. Kept for every song until set back. */
    val speed: StateFlow<Float> = _speed
    fun setSpeed(x: Float) { _speed.value = x; prefs.edit().putFloat(SPEED, x).apply() }

    private val _pitch = MutableStateFlow(prefs.getInt(PITCH, 0))
    /** Pitch in semitones, -6 to +6, separate from speed. */
    val pitch: StateFlow<Int> = _pitch
    fun setPitch(steps: Int) { _pitch.value = steps; prefs.edit().putInt(PITCH, steps).apply() }

    private val _soundStyle = MutableStateFlow(runCatching { SoundStyle.valueOf(prefs.getString(SOUND_STYLE, null)!!) }.getOrDefault(SoundStyle.Normal))
    /** The one-tap sound style, a layer over speed, pitch and tuning. Kept until set back to Normal. */
    val soundStyle: StateFlow<SoundStyle> = _soundStyle
    fun setSoundStyle(s: SoundStyle) { _soundStyle.value = s; prefs.edit().putString(SOUND_STYLE, s.name).apply() }

    private val _fadeSeconds = MutableStateFlow(prefs.getInt(FADE, 0))
    /** Seconds the end of a song fades out and the next fades in, when one runs into the next. 0 is off. */
    val fadeSeconds: StateFlow<Int> = _fadeSeconds
    fun setFadeSeconds(s: Int) { _fadeSeconds.value = s; prefs.edit().putInt(FADE, s).apply() }


    private val _silenceDb = MutableStateFlow(prefs.getInt(SILENCE_DB, com.volvasight.muvyn.player.SilenceRules.DEFAULT_DB))
    /** How quiet counts as silence for Skip silence, in dB (-70 to -30). */
    val silenceDb: StateFlow<Int> = _silenceDb
    private val _silenceCut = MutableStateFlow(prefs.getInt(SILENCE_CUT, com.volvasight.muvyn.player.SilenceRules.DEFAULT_CUT_PERCENT))
    /** How much of a silence is cut, in percent (10 to 100). */
    val silenceCut: StateFlow<Int> = _silenceCut
    fun setSilence(db: Int, cut: Int, save: Boolean = true) {
        _silenceDb.value = db; _silenceCut.value = cut
        if (save) prefs.edit().putInt(SILENCE_DB, db).putInt(SILENCE_CUT, cut).apply()
    }
    fun resetSilence() = setSilence(com.volvasight.muvyn.player.SilenceRules.DEFAULT_DB, com.volvasight.muvyn.player.SilenceRules.DEFAULT_CUT_PERCENT)

    private val _transition = MutableStateFlow(prefs.getInt(TRANSITION, 0))
    /** [com.volvasight.muvyn.player.TransitionStyle] by position: how a song runs into the next when Crossfade is on. */
    val transition: StateFlow<Int> = _transition
    fun setTransition(i: Int) { _transition.value = i; prefs.edit().putInt(TRANSITION, i).apply() }

    private val _mono = MutableStateFlow(readMono())
    /** Left and right mixed into one. */
    val mono: StateFlow<Boolean> = _mono
    fun setMono(on: Boolean) { _mono.value = on; prefs.edit().putBoolean(MONO, on).apply() }
    private fun readMono() = prefs.getBoolean(MONO, false)

    private val _tune = MutableStateFlow(readTune())
    private fun readTune() = com.volvasight.muvyn.player.FineTuneSetting(
        prefs.getInt(TUNE_BALANCE, 0), prefs.getInt(TUNE_WIDTH, 100), prefs.getInt(TUNE_GAIN, 0), prefs.getBoolean(TUNE_LIMITER, false),
        prefs.getInt(TUNE_HIGH_PASS, 0), prefs.getInt(TUNE_LOW_PASS, 0), prefs.getInt(TUNE_NIGHT, 0),
    )
    /** Balance, width, bass/mid/treble, plain gain and the limiter; all neutral until moved. */
    val tune: StateFlow<com.volvasight.muvyn.player.FineTuneSetting> = _tune
    /** [save] false while a slider is still being dragged. */
    fun setTune(t: com.volvasight.muvyn.player.FineTuneSetting, save: Boolean = true) {
        _tune.value = t
        if (save) prefs.edit().putInt(TUNE_BALANCE, t.balance).putInt(TUNE_WIDTH, t.width).putInt(TUNE_GAIN, t.gainDb).putBoolean(TUNE_LIMITER, t.limiter)
            .putInt(TUNE_HIGH_PASS, t.highPassHz).putInt(TUNE_LOW_PASS, t.lowPassHz).putInt(TUNE_NIGHT, t.night).apply()
    }

    private val _compare = MutableStateFlow(false)
    /** Hears the music without the equalizer and the tuning. Not kept: it starts off every time the app does. */
    val compare: StateFlow<Boolean> = _compare
    fun setCompare(on: Boolean) { _compare.value = on }

    private val _spatialOn = MutableStateFlow(prefs.getBoolean(SPATIAL_ON, false))
    val spatialOn: StateFlow<Boolean> = _spatialOn
    private val _spatialTune = MutableStateFlow(readSpatial())
    private fun readSpatial() = com.volvasight.muvyn.player.SpatialSetting(prefs.getInt(SPATIAL_HZ, 700), prefs.getInt(SPATIAL_DB, 6), prefs.getInt(SPATIAL_AMOUNT, 100))
    /** The three sliders, kept while the switch is off. */
    val spatialTune: StateFlow<com.volvasight.muvyn.player.SpatialSetting> = _spatialTune
    /** What the sound chain uses: the sliders when the switch is on, else null. */
    val spatial: StateFlow<com.volvasight.muvyn.player.SpatialSetting?> = kotlinx.coroutines.flow.combine(_spatialOn, _spatialTune) { on, t -> if (on) t else null }
        .stateIn(kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default), kotlinx.coroutines.flow.SharingStarted.Eagerly, null)
    fun setSpatialOn(on: Boolean) { _spatialOn.value = on; prefs.edit().putBoolean(SPATIAL_ON, on).apply() }
    fun setSpatialTune(t: com.volvasight.muvyn.player.SpatialSetting, save: Boolean = true) {
        _spatialTune.value = t
        if (save) prefs.edit().putInt(SPATIAL_HZ, t.shadowHz).putInt(SPATIAL_DB, t.crossDb).putInt(SPATIAL_AMOUNT, t.amount).apply()
    }

    private val _eqOn = MutableStateFlow(prefs.getBoolean(EQ_ON, false))
    val eqOn: StateFlow<Boolean> = _eqOn
    // until something is set on the ten bands, what the phone's own equalizer left behind counts, converted
    private fun eqSavedOld() = !prefs.contains(EQ_BANDS_KEY)
    private fun readPreset() = prefs.getString(EQ_PRESET, null).takeIf { name -> !eqSavedOld() || EQ_PRESETS.any { it.first == name } }
    private fun readLevels() = if (eqSavedOld()) eqFromOldBands(eqNumbers(EQ_LEVELS)) else eqNumbers(EQ_BANDS_KEY).takeIf { it.size == EQ_BANDS } ?: List(EQ_BANDS) { 0 }
    private val _eqPreset = MutableStateFlow(readPreset())
    /** Name of the ready-made sound in use, or null for the user's own mix. */
    val eqPreset: StateFlow<String?> = _eqPreset
    private val _eqLevels = MutableStateFlow(readLevels())
    /** Level of each of the [EQ_BANDS] bands in millibels (100 = 1 dB), low to high. */
    val eqLevels: StateFlow<List<Int>> = _eqLevels
    private val _eqShape = MutableStateFlow(EqShape.decode(prefs.getString(EQ_SHAPE, null)))
    /** Where each band sits and how wide it is. Saved presets and older settings have none: the default spacing. */
    val eqShape: StateFlow<EqShape> = _eqShape
    private fun readBase() = prefs.getString(EQ_BASE, null) ?: _eqPreset.value
    private val _eqBase = MutableStateFlow(readBase())
    /** The last ready-made sound picked: what "Back to" returns to once bands were moved or dragged. */
    val eqBase: StateFlow<String?> = _eqBase
    fun setEqOn(on: Boolean) { _eqOn.value = on; prefs.edit().putBoolean(EQ_ON, on).apply() }
    /**
     * The one way to change the sound's shape: a name to show (null for the user's own mix) and all [EQ_BANDS] levels.
     * A finger still dragging passes [save] false, and [saveEq] once it lifts.
     */
    /**
     * A named sound (a preset or a headphone correction) is levels for the default spacing, so it puts the bands back
     * there unless [shape] says otherwise; the user's own mix (null) keeps them where they are.
     */
    fun setEq(preset: String?, levels: List<Int>, save: Boolean = true, shape: EqShape? = null) {
        require(levels.size == EQ_BANDS) { "the equalizer has $EQ_BANDS bands, got ${levels.size}" }
        _eqPreset.value = preset; _eqLevels.value = levels
        _eqShape.value = shape ?: if (preset != null) EqShape.DEFAULT else _eqShape.value
        if (preset != null) _eqBase.value = preset
        if (save) saveEq()
    }
    /** Moves or widens bands: the user's own mix from then on. [save] false while a slider is still being dragged. */
    fun setEqShape(shape: EqShape, save: Boolean = true) = setEq(null, _eqLevels.value, save, shape)
    fun saveEq() {
        prefs.edit().putString(EQ_PRESET, _eqPreset.value).putString(EQ_BANDS_KEY, _eqLevels.value.joinToString(","))
            .putString(EQ_SHAPE, _eqShape.value.takeUnless { it.isDefault }?.encode()).putString(EQ_BASE, _eqBase.value).apply()
    }
    private val _eqBefore = MutableStateFlow(prefs.contains(EQ_BEFORE))
    private val _eqOnRead get() = prefs.getBoolean(EQ_ON, false)
    /** Whether a setting is kept to [restoreEqBefore] to: the user's own, set aside when a headphone correction replaced it. */
    val eqBeforeSaved: StateFlow<Boolean> = _eqBefore
    /** Keeps the name, the levels and whether the equalizer is on. */
    fun saveEqBefore() {
        prefs.edit().putString(EQ_BEFORE, "${_eqPreset.value.orEmpty()}\n${_eqLevels.value.joinToString(",")}\n${_eqOn.value}\n${_eqShape.value.encode()}").apply()
        _eqBefore.value = true
    }
    /** Puts back what [saveEqBefore] kept, or a flat curve (on or off as it is) when nothing is kept. */
    fun restoreEqBefore() {
        // a fourth line, the band shape, since bands can move; kept from before that it is missing and means the default
        val lines = prefs.getString(EQ_BEFORE, null)?.split('\n')?.takeIf { it.size == 3 || it.size == 4 }
        val kept = lines?.let { (n, l, on) -> Triple(n.ifEmpty { null }, l.split(',').mapNotNull { it.toIntOrNull() }, on.toBooleanStrictOrNull()) }
            ?.takeIf { it.second.size == EQ_BANDS && it.third != null }
        if (kept == null) setEq("Flat", List(EQ_BANDS) { 0 })
        else { setEq(kept.first, kept.second, shape = EqShape.decode(lines.getOrNull(3))); setEqOn(kept.third == true) }
        prefs.edit().remove(EQ_BEFORE).apply()
        _eqBefore.value = false
    }
    /**
     * A headphone correction found while the equalizer looked like [seenPreset], [seenLevels] and [seenOn]. If anything
     * changed meanwhile (a preset, Reset, a drag, Back to my curve, the switch) the result is stale and nothing is applied.
     * The first correction keeps the user's own setting, so [restoreEqBefore] can bring it back after several tries.
     */
    fun applyEqCorrection(name: String, levels: List<Int>, seenPreset: String?, seenLevels: List<Int>, seenOn: Boolean): Boolean {
        if (_eqPreset.value != seenPreset || _eqLevels.value != seenLevels || _eqOn.value != seenOn) return false
        if (seenPreset?.startsWith(AUTOEQ_PREFIX) != true) saveEqBefore()
        setEq(name, levels)
        setEqOn(true)
        return true
    }
    private fun eqNumbers(key: String) = prefs.getString(key, "").orEmpty().split(',').mapNotNull { it.toIntOrNull() }

    private val _perDevice = MutableStateFlow(prefs.getBoolean(SOUND_PER_DEVICE, false))
    /** Headphones and the phone speaker each keep their own sound. Off until chosen: one sound for everything. */
    val perDevice: StateFlow<Boolean> = _perDevice
    private val _soundSet = MutableStateFlow(if (prefs.getString(SOUND_SET, null) == SPEAKER) SPEAKER else HEADPHONES)
    /** [HEADPHONES] or [SPEAKER]: whose sound the page and the player use now. Only means something while [perDevice] is on. */
    val soundSet: StateFlow<String> = _soundSet

    /** Turning it on gives both sets the sound in use now, so nothing changes until one of them is changed. */
    fun setPerDevice(on: Boolean, now: String) {
        saveEq()
        val e = prefs.edit()
        if (on) { keep(e, HEADPHONES); keep(e, SPEAKER); e.putString(SOUND_SET, now); _soundSet.value = now }
        e.putBoolean(SOUND_PER_DEVICE, on).apply()
        _perDevice.value = on
    }

    /** The sound went to [set] (headphones or the speaker): the sound in use is kept for the old one and the new one's comes back. */
    fun useSoundSet(set: String) {
        if (!_perDevice.value || set == _soundSet.value) return
        saveEq()
        val e = prefs.edit()
        keep(e, _soundSet.value)
        SOUND_KEYS.forEach { k -> copyPref(e, SET_PREFIX.getValue(set) + k, k) }
        e.putString(SOUND_SET, set).apply()
        _soundSet.value = set
        _eqOn.value = _eqOnRead; _eqPreset.value = readPreset(); _eqLevels.value = readLevels()
        _eqShape.value = EqShape.decode(prefs.getString(EQ_SHAPE, null)); _eqBase.value = readBase(); _eqBefore.value = prefs.contains(EQ_BEFORE)
        _sameLoudness.value = prefs.getBoolean(SAME_LOUDNESS, true); _mono.value = readMono()
        _spatialOn.value = prefs.getBoolean(SPATIAL_ON, false); _spatialTune.value = readSpatial(); _tune.value = readTune()
    }

    /** Copies the sound in use into [set]'s own keys. */
    private fun keep(e: Prefs.Editor, set: String) = SOUND_KEYS.forEach { k -> copyPref(e, k, SET_PREFIX.getValue(set) + k) }

    /** [to] gets [from]'s value, or goes when [from] has none. */
    @Suppress("UNCHECKED_CAST")
    private fun copyPref(e: Prefs.Editor, from: String, to: String) {
        when (val v = prefs.all[from]) {
            null -> e.remove(to)
            is Boolean -> e.putBoolean(to, v); is Int -> e.putInt(to, v); is Long -> e.putLong(to, v); is Float -> e.putFloat(to, v)
            is String -> e.putString(to, v); is Set<*> -> e.putStringSet(to, v as Set<String>)
        }
    }

    private val _accent = MutableStateFlow(prefs.getString(ACCENT, null) ?: "LIME")
    /** Name of the accent choice: a ready colour, PHONE (from the wallpaper) or CUSTOM ([accentColor]). */
    val accent: StateFlow<String> = _accent
    private val _accentColor = MutableStateFlow(prefs.getInt(ACCENT_COLOR, 0xFFC6FF3D.toInt()))
    /** The colour picked by hand (ARGB), used when [accent] is CUSTOM. */
    val accentColor: StateFlow<Int> = _accentColor
    fun setAccent(choice: String, color: Int) {
        _accent.value = choice; _accentColor.value = color
        prefs.edit().putString(ACCENT, choice).putInt(ACCENT_COLOR, color).apply()
    }

    private val _nowPlayingArt = MutableStateFlow(runCatching { NowPlayingArt.valueOf(prefs.getString(NOW_PLAYING_ART, null)!!) }.getOrDefault(NowPlayingArt.Cover))
    /** Cover or vinyl in Now playing's cover area. The plain cover until vinyl is chosen there or in Settings > Look. */
    val nowPlayingArt: StateFlow<NowPlayingArt> = _nowPlayingArt
    fun setNowPlayingArt(art: NowPlayingArt) { _nowPlayingArt.value = art; prefs.edit().putString(NOW_PLAYING_ART, art.name).apply() }

    private val _pureBlack = MutableStateFlow(prefs.getBoolean(PURE_BLACK, false))
    /** The dark theme in true black instead of dark grey. */
    val pureBlack: StateFlow<Boolean> = _pureBlack
    fun setPureBlack(on: Boolean) { _pureBlack.value = on; prefs.edit().putBoolean(PURE_BLACK, on).apply() }

    private val _recapShownYear = MutableStateFlow(prefs.getInt(RECAP_YEAR, 0))
    /** The last year whose "your Muvyn Wrapped is ready" card was shown; 0 for none. */
    val recapShownYear: StateFlow<Int> = _recapShownYear
    fun setRecapShownYear(year: Int) { _recapShownYear.value = year; prefs.edit().putInt(RECAP_YEAR, year).apply() }

    fun setSameLoudness(on: Boolean) { _sameLoudness.value = on; prefs.edit().putBoolean(SAME_LOUDNESS, on).apply() }

    fun setDataSaver(on: Boolean) { _dataSaver.value = on; prefs.edit().putBoolean(DATA_SAVER, on).apply() }
    fun setSaveLow(on: Boolean) { _saveLow.value = on; prefs.edit().putBoolean(SAVE_LOW, on).apply() }
    fun setKeepScreenOn(on: Boolean) { _keepScreenOn.value = on; prefs.edit().putBoolean(KEEP_SCREEN_ON, on).apply() }
    fun setTheme(mode: ThemeMode) { _theme.value = mode; prefs.edit().putString(THEME, mode.name).apply() }

    // lossless is on until chosen otherwise: a fresh install starts with it, and a stored "off" (someone who
    // turned it off) is always respected — only the absence of a choice means on
    private val _hifi = MutableStateFlow(prefs.getBoolean(HIFI, true))
    /** Songs play as lossless FLAC from a public hifi-api instance when one surely has the same one. On until turned off. */
    val hifi: StateFlow<Boolean> = _hifi
    fun setHifi(on: Boolean) { _hifi.value = on; prefs.edit().putBoolean(HIFI, on).apply() }

    private val _monochrome = MutableStateFlow(prefs.getBoolean(MONOCHROME, true))
    /** Songs play as lossless FLAC from Monochrome when it surely has the same one. On until turned off. */
    val monochrome: StateFlow<Boolean> = _monochrome
    fun setMonochrome(on: Boolean) { _monochrome.value = on; prefs.edit().putBoolean(MONOCHROME, on).apply() }

    private val _losslessHeadStart = MutableStateFlow(prefs.getBoolean(LOSSLESS_HEAD_START, true))
    /** A tapped song gives lossless about two seconds before YouTube may start it, so the first play is FLAC more often. On until turned off. */
    val losslessHeadStart: StateFlow<Boolean> = _losslessHeadStart
    fun setLosslessHeadStart(on: Boolean) { _losslessHeadStart.value = on; prefs.edit().putBoolean(LOSSLESS_HEAD_START, on).apply() }

    private val _upgradeOnMobileData = MutableStateFlow(prefs.getBoolean(UPGRADE_ON_MOBILE_DATA, true))
    /** A better copy found after a song started may be downloaded on mobile data too, not only on Wi-Fi. On until turned off; the Lossless page says so plainly. */
    val upgradeOnMobileData: StateFlow<Boolean> = _upgradeOnMobileData
    fun setUpgradeOnMobileData(on: Boolean) { _upgradeOnMobileData.value = on; prefs.edit().putBoolean(UPGRADE_ON_MOBILE_DATA, on).apply() }

    private val _jioSaavn = MutableStateFlow(prefs.getBoolean(JIOSAAVN, false))
    /** Songs play from JioSaavn at 320 kbps when it surely has the same one. Off until chosen. */
    val jioSaavn: StateFlow<Boolean> = _jioSaavn
    fun setJioSaavn(on: Boolean) { _jioSaavn.value = on; prefs.edit().putBoolean(JIOSAAVN, on).apply() }

    private val _addOns = MutableStateFlow(readAddOns())
    /** The add-ons the listener added, in the order added. */
    val addOns: StateFlow<List<AddOn>> = _addOns
    private val _addOnNames = MutableStateFlow(readAddOnNames())
    /** Each add-on's name by key, kept after it is removed so songs saved from it can still say where they came from. */
    val addOnNames: StateFlow<Map<String, String>> = _addOnNames
    private val _losslessOrder = MutableStateFlow(fullOrder(readOrder()))
    /** HiFi's, Monochrome's and the add-ons' origins, in the order they win; HiFi first on a fresh install, and a kept order keeps its places with anything new at the end. */
    val losslessOrder: StateFlow<List<String>> = _losslessOrder

    /** HiFi or Monochrome on, or any add-on on: lossless may be asked for. */
    fun losslessOn(): Boolean = _hifi.value || _monochrome.value || _addOns.value.any { it.on }

    /** A new add-on goes to the bottom of the list. */
    fun addAddOn(a: AddOn) = saveAddOns(_addOns.value.filter { it.key != a.key } + a)
    fun removeAddOn(key: String) = saveAddOns(_addOns.value.filter { it.key != key })
    /** Its switch and "Only on Wi-Fi". */
    fun setAddOn(a: AddOn) = saveAddOns(_addOns.value.map { if (it.key == a.key) a else it })
    fun moveLossless(origin: String, to: Int) {
        val rest = _losslessOrder.value - origin
        if (rest.size == _losslessOrder.value.size) return
        saveOrder(rest.toMutableList().apply { add(to.coerceIn(0, rest.size), origin) })
    }

    private fun saveAddOns(list: List<AddOn>) {
        _addOns.value = list
        _addOnNames.value = _addOnNames.value + list.associate { it.key to it.name }
        val json = org.json.JSONArray(list.map { a ->
            org.json.JSONObject().put("key", a.key).put("base", a.base).put("name", a.name).put("version", a.version).put("on", a.on).put("wifiOnly", a.wifiOnly)
                .put("qualities", org.json.JSONArray(a.qualities))
        })
        prefs.edit().putString(ADD_ONS, json.toString()).putString(ADD_ON_NAMES, org.json.JSONObject(_addOnNames.value).toString()).apply()
        saveOrder(_losslessOrder.value)
    }
    private fun saveOrder(order: List<String>) {
        _losslessOrder.value = fullOrder(order)
        prefs.edit().putString(LOSSLESS_ORDER, org.json.JSONArray(_losslessOrder.value).toString()).apply()
    }
    /** [order] without removed add-ons, with anything missing at the end. */
    private fun fullOrder(order: List<String>): List<String> {
        val all = listOf(HIFI, MONOCHROME) + _addOns.value.map { it.origin }
        return (order.filter { it in all } + all).distinct()
    }
    // a value that doesn't read is treated as none, so a bad backup can't stop the app opening; each entry is
    // checked again against the add-by-hand rules (https, or http only at home), and one bad entry drops only itself
    private fun readAddOns(): List<AddOn> = runCatching {
        val a = org.json.JSONArray(prefs.getString(ADD_ONS, null) ?: return emptyList())
        List(a.length()) { a.optJSONObject(it) }.mapNotNull { o ->
            o?.let {
                runCatching {
                    AddOn(it.getString("key"), it.getString("base"), it.getString("name"), it.optString("version"), it.optBoolean("on", true), it.optBoolean("wifiOnly"),
                        it.optJSONArray("qualities")?.let { q -> List(q.length()) { i -> q.optString(i) } }.orEmpty()).validated()
                }.getOrNull()
            }
        }.distinctBy { it.key }
    }.getOrDefault(emptyList())
    private fun readAddOnNames(): Map<String, String> = runCatching {
        val o = org.json.JSONObject(prefs.getString(ADD_ON_NAMES, null) ?: return emptyMap())
        o.keys().asSequence().associateWith { o.getString(it) }
    }.getOrDefault(emptyMap())
    private fun readOrder(): List<String> = runCatching {
        val a = org.json.JSONArray(prefs.getString(LOSSLESS_ORDER, null) ?: return emptyList())
        List(a.length()) { a.getString(it) }
    }.getOrDefault(emptyList())

    private val _cacheMb = MutableStateFlow(prefs.getInt(CACHE_MB, 1024))
    /** Most megabytes of played songs kept for replay. Read when the app starts, so a change counts from the next start. */
    val cacheMb: StateFlow<Int> = _cacheMb
    fun setCacheMb(mb: Int) { _cacheMb.value = mb; prefs.edit().putInt(CACHE_MB, mb).apply() }

    private val _hideNonMusic = MutableStateFlow(prefs.getBoolean(HIDE_NON_MUSIC, true))
    /** Short clips, WAV files, recordings and system sounds are left out of the music on the phone. On unless turned off. */
    val hideNonMusic: StateFlow<Boolean> = _hideNonMusic
    fun setHideNonMusic(on: Boolean) { _hideNonMusic.value = on; prefs.edit().putBoolean(HIDE_NON_MUSIC, on).apply() }

    private val _lyricsOff = MutableStateFlow(prefs.getString(LYRICS_OFF, "").orEmpty().split(',').filter { it.isNotEmpty() }.toSet())
    /** Lyrics sources the listener turned off (names from [Lyrics.SOURCES]). All on unless turned off. */
    val lyricsOff: StateFlow<Set<String>> = _lyricsOff
    fun setLyricsSource(name: String, on: Boolean) {
        _lyricsOff.value = if (on) _lyricsOff.value - name else _lyricsOff.value + name
        prefs.edit().putString(LYRICS_OFF, _lyricsOff.value.joinToString(",")).apply()
    }

    private val _lyricsTranslate = MutableStateFlow(prefs.getBoolean(LYRICS_TRANSLATE, true))
    /** Lyrics translated into the phone's language under each line. On unless turned off in Settings > Lyrics. */
    val lyricsTranslate: StateFlow<Boolean> = _lyricsTranslate
    fun setLyricsTranslate(on: Boolean) { _lyricsTranslate.value = on; prefs.edit().putBoolean(LYRICS_TRANSLATE, on).apply() }

    private val _lyricsWordSync = MutableStateFlow(prefs.getBoolean(LYRICS_WORD_SYNC, true))
    /** Word-timed lyrics win over line-timed ones, even when a line-timed source answers first. On unless turned off. */
    val lyricsWordSync: StateFlow<Boolean> = _lyricsWordSync
    fun setLyricsWordSync(on: Boolean) { _lyricsWordSync.value = on; prefs.edit().putBoolean(LYRICS_WORD_SYNC, on).apply() }

    // a stored style that no longer exists (Railway/Subtitle, removed at Kyra's word) reads back as Classic
    private val _lyricsStyle = MutableStateFlow(runCatching { LyricsStyle.valueOf(prefs.getString(LYRICS_STYLE, null)!!) }.getOrDefault(LyricsStyle.Classic))
    /** The lyrics style (ten of them), shared by the Poster and the full lyrics page. */
    val lyricsStyle: StateFlow<LyricsStyle> = _lyricsStyle
    fun setLyricsStyle(style: LyricsStyle) { _lyricsStyle.value = style; prefs.edit().putString(LYRICS_STYLE, style.name).apply() }

    private val _voiceMode = MutableStateFlow(runCatching { VoiceMode.valueOf(prefs.getString(VOICE_MODE, null)!!) }.getOrDefault(VoiceMode.Tap))
    /** Tap mic per command (default) or Full voice, always listening while the app is open. Chosen in Settings > Sound & playback. */
    val voiceMode: StateFlow<VoiceMode> = _voiceMode
    fun setVoiceMode(mode: VoiceMode) { _voiceMode.value = mode; prefs.edit().putString(VOICE_MODE, mode.name).apply() }

    private val _voiceGlow = MutableStateFlow(prefs.getBoolean(VOICE_GLOW, true))
    /** The lime edge glow + mic pulse when the wake call is heard. On unless turned off in Settings > Voice control. Purely visual: it never touches the music. */
    val voiceGlow: StateFlow<Boolean> = _voiceGlow
    fun setVoiceGlow(on: Boolean) { _voiceGlow.value = on; prefs.edit().putBoolean(VOICE_GLOW, on).apply() }

    private val _voicePhrases = MutableStateFlow(decodeVoicePhrases(prefs.getString(VOICE_PHRASES, null)))
    /** The listener's own voice phrases by action (see [VOICE_PHRASE_KEYS]); the wake call is
     *  always present, defaulting to "hey muvyn". Chosen in Settings > Voice control. */
    val voicePhrases: StateFlow<Map<String, String>> = _voicePhrases
    fun setVoicePhrases(phrases: Map<String, String>) {
        val cleaned = cleanVoicePhrases(phrases)
        _voicePhrases.value = cleaned
        prefs.edit().putString(VOICE_PHRASES, encodeVoicePhrases(cleaned)).apply()
    }
    /** Back to the built-in Indonesian/English commands and the "hey muvyn" call. */
    fun resetVoicePhrases() {
        _voicePhrases.value = cleanVoicePhrases(emptyMap())
        prefs.edit().remove(VOICE_PHRASES).apply()
    }

    private val _floatingLyrics = MutableStateFlow(prefs.getBoolean(FLOATING_LYRICS, false))
    /** The sung line in a pill over other apps. Off unless turned on in Settings > Lyrics (and Android allows drawing over apps). */
    val floatingLyrics: StateFlow<Boolean> = _floatingLyrics
    fun setFloatingLyrics(on: Boolean) { _floatingLyrics.value = on; prefs.edit().putBoolean(FLOATING_LYRICS, on).apply() }

    private val _lockLyrics = MutableStateFlow(prefs.getBoolean(LOCK_LYRICS, true))
    /** The sung line on the lock screen, as a quiet notification beside the player's.
     *  On by default (no extra permission: the player's notification permission covers
     *  it), off in Settings > Lyrics for anyone who would rather keep lyrics private. */
    val lockLyrics: StateFlow<Boolean> = _lockLyrics
    fun setLockLyrics(on: Boolean) { _lockLyrics.value = on; prefs.edit().putBoolean(LOCK_LYRICS, on).apply() }

    private val _lyricsShift = MutableStateFlow(
        prefs.all.mapNotNull { (k, v) -> if (k.startsWith(LYRICS_SHIFT) && v is Int) k.removePrefix(LYRICS_SHIFT) to v else null }.toMap(),
    )
    /** By song id: milliseconds its lyrics run earlier (negative: later) to meet the singing. Songs on time aren't kept. */
    val lyricsShift: StateFlow<Map<String, Int>> = _lyricsShift
    /** Kept within [LYRICS_SHIFT_MAX] either way; 0 forgets the song. */
    fun setLyricsShift(songId: String, ms: Int) {
        val v = ms.coerceIn(-LYRICS_SHIFT_MAX, LYRICS_SHIFT_MAX)
        _lyricsShift.value = if (v == 0) _lyricsShift.value - songId else _lyricsShift.value + (songId to v)
        prefs.edit().apply { if (v == 0) remove(LYRICS_SHIFT + songId) else putInt(LYRICS_SHIFT + songId, v) }.apply()
    }

    private val _lyricsPick = MutableStateFlow(
        prefs.all.mapNotNull { (k, v) -> if (k.startsWith(LYRICS_PICK) && v is String) k.removePrefix(LYRICS_PICK) to v else null }.toMap(),
    )
    /** By song id: the lyrics source the listener chose for it in the Lyrics source sheet. Songs left on Automatic aren't kept. */
    val lyricsPick: StateFlow<Map<String, String>> = _lyricsPick
    /** A null [source] puts the song back on Automatic. */
    fun setLyricsPick(songId: String, source: String?) {
        _lyricsPick.value = if (source == null) _lyricsPick.value - songId else _lyricsPick.value + (songId to source)
        prefs.edit().apply { if (source == null) remove(LYRICS_PICK + songId) else putString(LYRICS_PICK + songId, source) }.apply()
    }

    private val _chordProvider = MutableStateFlow(
        prefs.getString(CHORD_PROVIDER, null)?.takeIf { name -> ChordProvider.entries.any { it.name == name } },
    )
    /** The chord site the listener picked in the chord panel (a [ChordProvider] name), or null for the automatic rotation. */
    val chordProvider: StateFlow<String?> = _chordProvider
    /** A null [provider] puts chords back on the automatic rotation; an unknown name is ignored. */
    fun setChordProvider(provider: String?) {
        if (provider != null && ChordProvider.entries.none { it.name == provider }) return
        _chordProvider.value = provider
        prefs.edit().apply { if (provider == null) remove(CHORD_PROVIDER) else putString(CHORD_PROVIDER, provider) }.apply()
    }

    private val _firstLaunchSeen =MutableStateFlow(prefs.getBoolean(FIRST_LAUNCH_SEEN, false))
    /** The first-launch screens were finished, skipped, or never needed (the app was updated, not installed). */
    val firstLaunchSeen: StateFlow<Boolean> = _firstLaunchSeen
    fun markFirstLaunchSeen() { _firstLaunchSeen.value = true; prefs.edit().putBoolean(FIRST_LAUNCH_SEEN, true).apply() }

    private val _name = MutableStateFlow(cleanName(prefs.getString(NAME, "").orEmpty()))
    /** What to call the listener (a name or nickname), as typed on the first-launch name page; empty when none was given. Home's greeting and the Muvyn Wrapped listener card use it. */
    val name: StateFlow<String> = _name
    /** Saves [raw] as the name, cleaned and cut to [NAME_MAX] characters ([cleanName]); empty removes it. */
    fun setName(raw: String) { val n = cleanName(raw); _name.value = n; prefs.edit().putString(NAME, n).apply() }

    private val _artists = MutableStateFlow(readArtists())
    /** Artists picked for Home, in the order picked. */
    val artists: StateFlow<List<PickedArtist>> = _artists
    fun setArtists(list: List<PickedArtist>) {
        _artists.value = list
        prefs.edit().putString(ARTISTS, list.joinToString("\n") { listOf(it.name, it.url, it.thumbnailUrl.orEmpty()).joinToString("\t") { f -> f.replace(Regex("[\\t\\n]"), " ") } }).apply()
    }
    private fun readArtists() = prefs.getString(ARTISTS, "").orEmpty().lines().mapNotNull { line ->
        line.split('\t').takeIf { it.size == 3 && it[0].isNotBlank() }?.let { PickedArtist(it[0], it[1], it[2].ifEmpty { null }) }
    }

    private val _artistNames = MutableStateFlow(decodeArtistNames(prefs.getString(ARTIST_NAMES, null)))
    /** The name look of each favourite artist, by [PickedArtist.key]. Kept when an artist is unpicked, so picking it again brings the look back. */
    val artistNames: StateFlow<Map<String, NameLook>> = _artistNames
    fun setArtistName(key: String, look: NameLook) {
        val m = _artistNames.value + (key to look)
        _artistNames.value = m
        prefs.edit().putString(ARTIST_NAMES, encodeArtistNames(m)).apply()
    }

    // the key used to live in the settings store; moved to [secrets] on first read, and out of the settings
    private val _fanartKey = MutableStateFlow(
        secrets.getString(FANART_KEY, null)?.takeIf { it.isNotEmpty() }
            ?: prefs.getString(FANART_KEY, "").orEmpty().also { old ->
                if (secrets !== prefs && old.isNotEmpty()) {
                    secrets.edit().putString(FANART_KEY, old).apply()
                    prefs.edit().remove(FANART_KEY).apply()
                }
            },
    )
    /** The listener's own fanart.tv key for official artist logos; empty turns them off. */
    val fanartKey: StateFlow<String> = _fanartKey
    fun setFanartKey(k: String) { val v = k.trim(); _fanartKey.value = v; secrets.edit().putString(FANART_KEY, v).apply() }

    companion object {
        const val CACHE_MB = "cache_mb"
        const val JIOSAAVN = "jiosaavn"
        const val LOSSLESS_HEAD_START = "lossless_head_start"
        const val UPGRADE_ON_MOBILE_DATA = "upgrade_on_mobile_data"
        const val MONOCHROME = "monochrome"
        /** The built-in HiFi source; also its origin in the lossless order and the song cache. */
        const val HIFI = "hifi"
        /** The add-ons (a JSON list), their names by key including removed ones (a JSON object), and the lossless order (a JSON list of origins). */
        const val ADD_ONS = "add_ons"
        const val ADD_ON_NAMES = "add_on_names"
        const val LOSSLESS_ORDER = "lossless_order"
        const val HIDE_NON_MUSIC = "hide_non_music"
        const val LYRICS_OFF = "lyrics_off"
        const val LYRICS_TRANSLATE = "lyrics_translate"
        const val LYRICS_WORD_SYNC = "lyrics_word_sync"
        const val LYRICS_STYLE = "lyrics_style"
        const val FLOATING_LYRICS = "floating_lyrics"
        const val LOCK_LYRICS = "lock_lyrics"
        const val VOICE_MODE = "voice_mode"
        const val VOICE_PHRASES = "voice_phrases"
        const val VOICE_GLOW = "voice_glow"
        /** Followed by a song id. */
        const val LYRICS_SHIFT = "lyrics_shift_"
        const val LYRICS_PICK = "lyrics_pick_"
        /** The picked chord site's [ChordProvider] name; absent is the automatic rotation. */
        const val CHORD_PROVIDER = "chord_provider"
        const val LYRICS_SHIFT_MAX = 5_000
        const val ARTISTS = "picked_artists"
        /** The For you list last built on this device; not in backups. */
        const val FOR_YOU = "for_you"
        /** Home's browse shelves (because you listened, new from your artists, trending), one JSON entry. */
        const val HOME_SHELVES = "home_shelves"
        /** The radio stations the listener starred (a JSON list). */
        const val RADIO_FAVOURITES = "radio_favourites"
        const val ARTIST_NAMES = "artist_names"
        /** The listener's fanart.tv account key: never in backups. */
        const val FANART_KEY = "fanart_key"
        const val NAME = "user_name"
        const val DATA_SAVER = "data_saver"
        const val SAVE_LOW = "save_low"
        const val KEEP_SCREEN_ON = "keep_screen_on"
        const val THEME = "theme"
        const val SAME_LOUDNESS = "same_loudness"
        const val SKIP_SILENCE = "skip_silence"
        const val SMART_TRIM = "smart_trim"
        const val SPEED = "speed"
        const val PITCH = "pitch"
        const val SOUND_STYLE = "sound_style"
        const val FADE = "fade_seconds"
        const val EQ_ON = "eq_on"
        const val MONO = "mono"
        const val SILENCE_DB = "silence_db"
        const val SILENCE_CUT = "silence_cut"
        const val TRANSITION = "transition"
        const val TUNE_BALANCE = "tune_balance"
        const val TUNE_WIDTH = "tune_width"
        const val TUNE_HIGH_PASS = "tune_high_pass"
        const val TUNE_LOW_PASS = "tune_low_pass"
        const val TUNE_NIGHT = "tune_night"
        const val TUNE_GAIN = "tune_gain"
        const val TUNE_LIMITER = "tune_limiter"
        const val SPATIAL_ON = "spatial_on"
        const val SPATIAL_HZ = "spatial_hz"
        const val SPATIAL_DB = "spatial_db"
        const val SPATIAL_AMOUNT = "spatial_amount"
        const val EQ_PRESET = "eq_preset"
        /** The bars of the phone's own equalizer, read only to carry them over. */
        const val EQ_LEVELS = "eq_levels"
        const val EQ_BANDS_KEY = "eq_bands"
        const val EQ_BEFORE = "eq_before"
        const val EQ_SHAPE = "eq_shape"
        const val EQ_BASE = "eq_base"
        const val SOUND_PER_DEVICE = "sound_per_device"
        /** Which set's sound the plain keys hold now. */
        const val SOUND_SET = "sound_set"
        const val HEADPHONES = "headphones"
        const val SPEAKER = "speaker"
        /** Each set keeps its own copy of these under its prefix. Speed, pitch and the sound style stay the same everywhere. */
        val SOUND_KEYS = listOf(
            EQ_ON, EQ_PRESET, EQ_BANDS_KEY, EQ_LEVELS, EQ_SHAPE, EQ_BASE, EQ_BEFORE, SAME_LOUDNESS, MONO,
            SPATIAL_ON, SPATIAL_HZ, SPATIAL_DB, SPATIAL_AMOUNT,
            TUNE_BALANCE, TUNE_WIDTH, TUNE_GAIN, TUNE_LIMITER, TUNE_HIGH_PASS, TUNE_LOW_PASS, TUNE_NIGHT,
        )
        val SET_PREFIX = mapOf(HEADPHONES to "set_headphones_", SPEAKER to "set_speaker_")
        const val NOW_PLAYING_ART = "now_playing_art"
        const val ACCENT = "accent"
        const val PURE_BLACK = "pure_black"
        const val RECAP_YEAR = "recap_shown_year"
        const val ACCENT_COLOR = "accent_color"
    }
}

/** What the pill and menu show, or null when speed and pitch are both normal: "1.25×", "+2", "0.75× · −1". */
fun speedPitchLabel(speed: Float, pitch: Int): String? {
    val parts = buildList {
        if (kotlin.math.abs(speed - 1f) > .001f) add("%.2f".format(java.util.Locale.US, speed).trimEnd('0').trimEnd('.') + "×")
        if (pitch != 0) add(if (pitch > 0) "+$pitch" else "−${-pitch}")
    }
    return parts.joinToString(" · ").ifEmpty { null }
}
