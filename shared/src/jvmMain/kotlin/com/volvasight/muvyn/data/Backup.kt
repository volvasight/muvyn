package com.volvasight.muvyn.data

import com.volvasight.muvyn.data.db.BackupDao
import com.volvasight.muvyn.data.db.HistoryEntity
import com.volvasight.muvyn.data.db.ListenEntity
import com.volvasight.muvyn.data.db.PlayCountEntity
import com.volvasight.muvyn.data.db.SongDao
import com.volvasight.muvyn.data.db.SongEntity
import com.volvasight.muvyn.data.db.SongNoteEntity
import com.volvasight.muvyn.data.source.AddOn
import com.volvasight.muvyn.data.source.validated
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import okio.ByteString
import okio.ByteString.Companion.toByteString
import java.io.File
import java.io.InputStream

/** Settings only the desktop app has (folders, window) start with this, and stay out of every backup. */
const val DESKTOP_KEY_PREFIX = "desktop_"

/** The update changelog this install fetched (Updates.LOG in the app): about this install, so it never travels. */
private const val CHANGE_LOG = "change_log"

/** Keys in the `app` prefs that describe this phone or this install, not the listener's choices. */
private fun aboutThisPhone(key: String) = key.startsWith(DESKTOP_KEY_PREFIX) || key == FIRST_LAUNCH_SEEN || key == UPDATE_LAST_CHECK || key == UPDATE_LATER || key == CHANGE_LOG || key.startsWith(PlaylistOrders.KEY_PREFIX) || key == Settings.FOR_YOU || key == Settings.FANART_KEY

/**
 * Every setting a restore may write, and what the app reads it as: the allowlist. Reading a pref as another type throws,
 * and Settings reads them all as the app starts, so one wrong value would stop the app opening until its data was
 * cleared. A key that isn't here (or a per-song lyrics key, or a sound set's copy) is dropped on restore; add new
 * settings here, with their range in [INT_RANGES] when they have one.
 */
val SETTING_TYPES: Map<String, String> = plainSettingTypes().let { plain ->
    // each sound set keeps its own copy of the sound settings, read back as the same types
    plain + Settings.SET_PREFIX.values.flatMap { p -> Settings.SOUND_KEYS.mapNotNull { k -> plain[k]?.let { p + k to it } } }
}

private fun plainSettingTypes(): Map<String, String> =
    listOf(Settings.JIOSAAVN, Settings.HIFI, Settings.MONOCHROME, Settings.LOSSLESS_HEAD_START, Settings.UPGRADE_ON_MOBILE_DATA, Settings.DATA_SAVER, Settings.SAVE_LOW, Settings.KEEP_SCREEN_ON, Settings.SAME_LOUDNESS, Settings.SKIP_SILENCE, Settings.SMART_TRIM, Settings.EQ_ON, Settings.MONO, Settings.SPATIAL_ON, Settings.PURE_BLACK, Settings.SOUND_PER_DEVICE, Settings.LYRICS_TRANSLATE, Settings.LYRICS_WORD_SYNC, Settings.FLOATING_LYRICS, Settings.VOICE_GLOW, Settings.TUNE_LIMITER, Settings.HIDE_NON_MUSIC).associateWith { "boolean" } +
        listOf(Settings.PITCH, Settings.FADE, Settings.TRANSITION, Settings.SILENCE_DB, Settings.SILENCE_CUT, Settings.ACCENT_COLOR, Settings.SPATIAL_HZ, Settings.SPATIAL_DB, Settings.SPATIAL_AMOUNT,
            Settings.TUNE_BALANCE, Settings.TUNE_WIDTH, Settings.TUNE_GAIN, Settings.TUNE_HIGH_PASS, Settings.TUNE_LOW_PASS, Settings.TUNE_NIGHT, Settings.CACHE_MB, Settings.RECAP_YEAR).associateWith { "int" } +
        (Settings.SPEED to "float") +
        listOf(Settings.ARTISTS, Settings.NAME, Settings.THEME, Settings.EQ_PRESET, Settings.EQ_LEVELS, Settings.EQ_BANDS_KEY, Settings.EQ_BEFORE, Settings.EQ_SHAPE, Settings.EQ_BASE, Settings.SOUND_SET, Settings.SOUND_STYLE, Settings.NOW_PLAYING_ART, Settings.ACCENT, Settings.ARTIST_NAMES, Settings.ADD_ONS, Settings.ADD_ON_NAMES, Settings.LOSSLESS_ORDER, Settings.LYRICS_OFF, Settings.LYRICS_STYLE, Settings.VOICE_MODE, Settings.VOICE_PHRASES, Settings.CHORD_PROVIDER, Settings.RADIO_FAVOURITES, "recent_searches").associateWith { "string" } +
        ("not_suggested" to "set")

/** The range each number setting can be picked in; a restored value outside it is pulled back to the nearest end. */
private val INT_RANGES: Map<String, IntRange> = mapOf(
    Settings.PITCH to -6..6, Settings.FADE to 0..12,
    Settings.SILENCE_DB to -70..-30, Settings.SILENCE_CUT to 10..100,
    Settings.SPATIAL_HZ to 300..1500, Settings.SPATIAL_DB to 3..12, Settings.SPATIAL_AMOUNT to 0..100,
    Settings.TUNE_BALANCE to -100..100, Settings.TUNE_WIDTH to 0..200, Settings.TUNE_GAIN to -15..15,
    Settings.TUNE_HIGH_PASS to 0..500, Settings.TUNE_LOW_PASS to 0..20_000, Settings.TUNE_NIGHT to 0..2,
    Settings.RECAP_YEAR to 0..2100,
)

/** The plain key behind a sound set's copy of it, or [key] itself. */
private fun baseKey(key: String): String =
    Settings.SET_PREFIX.values.firstOrNull { key.startsWith(it) }?.let { key.removePrefix(it) }?.takeIf { it in Settings.SOUND_KEYS } ?: key

/** What [key] is read as when a restore may write it, or null when the key isn't one of ours. */
private fun settingType(key: String): String? = SETTING_TYPES[key] ?: when {
    // per-song lyrics choices, followed by the song id
    key.startsWith(Settings.LYRICS_SHIFT) && key.length > Settings.LYRICS_SHIFT.length -> "int"
    key.startsWith(Settings.LYRICS_PICK) && key.length > Settings.LYRICS_PICK.length -> "string"
    else -> null
}

/**
 * [value] as it may be written for [key], or null when it can't be used: an unknown key, the wrong type, or a value
 * no screen could have picked (a speed that isn't a number, a negative cache). Numbers outside their range are
 * clamped to its range instead. Add-ons are checked again against the add-by-hand rules, the ones that break them
 * dropped; with [addOnsOff] the rest come back switched off, whatever the backup says.
 */
private fun cleanSetting(key: String, value: Any, addOnsOff: Boolean): Any? {
    val type = settingType(key) ?: return null
    val actual = when (value) {
        is Boolean -> "boolean"; is Int -> "int"; is Long -> "long"; is Float -> "float"; is String -> "string"; is Set<*> -> "set"
        else -> return null
    }
    if (actual != type) return null
    return when (val base = baseKey(key)) {
        Settings.ADD_ONS -> parseAddOns(value as String)?.let { encodeAddOns(if (addOnsOff) it.map { a -> a.copy(on = false) } else it) }
        // half to double, as the speed slider picks; 0 or less would stall playback
        Settings.SPEED -> (value as Float).takeIf { it.isFinite() }?.coerceIn(.5f, 2f)
        // 0 is "no limit" and the largest pick is 5120; a negative size is not a choice anyone made
        Settings.CACHE_MB -> (value as Int).takeIf { it >= 0 }?.coerceAtMost(5120)
        // a position in TransitionStyle, which the reader already falls back from; a position past the end is dropped
        Settings.TRANSITION -> (value as Int).takeIf { it in 0..3 }
        Settings.THEME -> (value as String).takeIf { v -> ThemeMode.entries.any { it.name == v } }
        Settings.SOUND_STYLE -> (value as String).takeIf { v -> com.volvasight.muvyn.player.SoundStyle.entries.any { it.name == v } }
        Settings.NOW_PLAYING_ART -> (value as String).takeIf { v -> NowPlayingArt.entries.any { it.name == v } }
        Settings.LYRICS_STYLE -> (value as String).takeIf { v -> LyricsStyle.entries.any { it.name == v } }
        Settings.VOICE_MODE -> (value as String).takeIf { v -> VoiceMode.entries.any { it.name == v } }
        // the listener's own voice phrases, cleaned to the same limits the Settings page keeps
        Settings.VOICE_PHRASES -> encodeVoicePhrases(decodeVoicePhrases(value as String))
        Settings.CHORD_PROVIDER -> (value as String).takeIf { v -> ChordProvider.entries.any { it.name == v } }
        Settings.SOUND_SET -> (value as String).takeIf { it == Settings.HEADPHONES || it == Settings.SPEAKER }
        Settings.NAME -> cleanName(value as String)
        else -> when {
            key.startsWith(Settings.LYRICS_SHIFT) -> (value as Int).coerceIn(-Settings.LYRICS_SHIFT_MAX, Settings.LYRICS_SHIFT_MAX)
            value is Int -> INT_RANGES[base]?.let { value.coerceIn(it) } ?: value
            value is Set<*> -> value.filterIsInstance<String>().toSet().takeIf { it.size == value.size }
            else -> value
        }
    }
}

/** The add-ons in a stored list, each checked again; null when the list itself doesn't read. */
private fun parseAddOns(json: String): List<AddOn>? = runCatching {
    val a = org.json.JSONArray(json)
    List(a.length()) { a.optJSONObject(it) }.mapNotNull { o ->
        o?.let {
            runCatching {
                AddOn(it.getString("key"), it.getString("base"), it.getString("name"), it.optString("version"), it.optBoolean("on", true), it.optBoolean("wifiOnly"),
                    it.optJSONArray("qualities")?.let { q -> List(q.length()) { i -> q.optString(i) } }.orEmpty()).validated()
            }.getOrNull()
        }
    }.distinctBy { it.key }
}.getOrNull()

private fun encodeAddOns(list: List<AddOn>): String = org.json.JSONArray(list.map { a ->
    org.json.JSONObject().put("key", a.key).put("base", a.base).put("name", a.name).put("version", a.version).put("on", a.on).put("wifiOnly", a.wifiOnly)
        .put("qualities", org.json.JSONArray(a.qualities))
}).toString()

/** The add-ons restoring this backup would add: the ones that pass the add-by-hand rules, switched off. */
fun BackupFile.addOnsForRestore(): List<AddOn> =
    (settings[Settings.ADD_ONS] as? String)?.let(::parseAddOns).orEmpty().map { it.copy(on = false) }

/** How many add-ons in this backup restoring would leave out for breaking the add-by-hand rules. */
fun BackupFile.droppedAddOns(): Int {
    val json = settings[Settings.ADD_ONS] as? String ?: return 0
    val kept = parseAddOns(json) ?: return 0 // a list that doesn't read at all is counted with the unusable settings
    return (runCatching { org.json.JSONArray(json).length() }.getOrDefault(kept.size) - kept.size).coerceAtLeast(0)
}

/** Makes a [BackupFile] from this phone, and merges one into it. */
class Backups(
    private val dao: BackupDao,
    private val app: Prefs,
    private val trims: Prefs,
    private val waiting: RestoreQueue,
    private val appVersion: String,
    private val now: () -> Long = System::currentTimeMillis,
    /** Where the playlist cover pictures are kept; null where there are none (desktop): covers are then neither saved nor restored. */
    private val covers: File? = null,
    /** Where playlist and favourite-artist name logos are kept; null (desktop): logos are neither saved nor restored. */
    private val playlistLogos: File? = null,
    private val artistLogos: File? = null,
) {
    suspend fun build(): BackupFile {
        fun here(id: String) = !id.startsWith(LOCAL_PREFIX)
        val rows = dao.playlistSongs().groupBy { it.playlistId }
        return BackupFile(
            appVersion, now(),
            dao.songs().filter { here(it.id) }.map { it.copy(savedAt = if (it.filePath != null) it.savedAt ?: 0 else null, filePath = null, thumbPath = null) },
            dao.playlists().map { p ->
                BackupPlaylist(
                    p.name, p.createdAt, app.getString(PlaylistOrders.key(p.id), null), rows[p.id].orEmpty().filter { here(it.songId) }.map { BackupPlaylistSong(it.songId, it.addedAt) },
                    coverFile(p.cover)?.let { f -> runCatching { f.readBytes().toByteString() }.getOrNull()?.takeIf(::isJpeg) },
                    p.nameStyle, p.nameShow, p.logoTint, pngIn(playlistLogos, p.nameLogo),
                )
            },
            dao.history().filter { here(it.songId) }, dao.plays().filter { here(it.songId) }, dao.listens(),
            // known settings are cleaned as a restore would clean them (add-ons keep their switch here; off is for
            // importing); a key this version doesn't know still travels, for a version that does
            app.all.filterKeys { !aboutThisPhone(it) }.mapNotNull { (k, v) ->
                v?.let { if (settingType(k) == null) k to it else cleanSetting(k, it, addOnsOff = false)?.let { c -> k to c } }
            }.toMap(),
            trims.all.filterKeys(::here).mapNotNull { (k, v) -> (v as? String)?.let { k to it } }.toMap(),
            dao.notes().filter { here(it.songId) },
            decodeArtistNames(app.getString(Settings.ARTIST_NAMES, null)).values.mapNotNull { it.logoFile }.distinct()
                .mapNotNull { n -> pngIn(artistLogos, n)?.let { n to it } }.toMap(),
        )
    }

    /**
     * The backup's settings a restore would leave out — unknown keys, wrong types, values no screen could have
     * picked: this phone's value stays for each. This phone's own keys (the changelog, update checks) aren't counted.
     */
    fun unusableSettings(b: BackupFile): Set<String> =
        b.settings.filter { (k, v) -> !aboutThisPhone(k) && cleanSetting(k, v, addOnsOff = true) == null }.keys

    /**
     * The database merges in one transaction, first, so a failure there leaves everything as it was; a failure after it is
     * a [BackupPartlyApplied]. Restart the app after a success, and not after a failure: the running app shows the merged
     * library by itself and goes on with its old settings. Returns how many settings were left out.
     */
    suspend fun restore(b: BackupFile): Int {
        val ids = dao.merge(b)
        try { applyTheRest(b, ids) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { throw BackupPartlyApplied(e) }
        return unusableSettings(b).size
    }

    @Suppress("UNCHECKED_CAST")
    private suspend fun applyTheRest(b: BackupFile, ids: List<Pair<Long, Boolean>>) {
        val saved = b.songs.filter { it.savedAt != null }.sortedBy { it.savedAt }.map { it.id }
        // oldest first: each download is stamped with its own time, so the Saved page comes back in its old order
        waiting.add(saved - dao.savedIds().toSet())
        check(trims.edit().apply { b.trims.forEach { (k, v) -> if (!trims.contains(k)) putString(k, v) } }.commit()) { "trims not written" }
        val unusable = unusableSettings(b)
        // only allowlisted settings, cleaned: unknown keys and unusable values never reach the prefs, and
        // add-ons arrive switched off
        val cleaned = b.settings.filterKeys { !aboutThisPhone(it) }
            .mapNotNull { (k, v) -> cleanSetting(k, v, addOnsOff = true)?.let { k to it } }.toMap()
        check(app.edit().apply {
            // known settings the backup doesn't carry are replaced away; a backup without a name leaves this
            // phone's name alone, an unusable value leaves this phone's value, and keys this version doesn't
            // know (a newer version's) are left where they are
            app.all.keys.filter {
                !aboutThisPhone(it) && settingType(it) != null && it !in cleaned && it !in unusable &&
                    !(it == Settings.NAME && Settings.NAME !in b.settings)
            }.forEach { remove(it) }
            cleaned.forEach { (k, v) ->
                when (v) {
                    is Boolean -> putBoolean(k, v); is Int -> putInt(k, v); is Long -> putLong(k, v); is Float -> putFloat(k, v)
                    is String -> putString(k, v); is Set<*> -> putStringSet(k, v as Set<String>)
                }
            }
            // a playlist already on this phone keeps the order picked here
            b.playlists.zip(ids).forEach { (p, id) -> if (id.second) p.order?.let { putString(PlaylistOrders.key(id.first), it) } }
            putBoolean(FIRST_LAUNCH_SEEN, true) // a phone with a restored library has no use for the first-launch screens
        }.commit()) { "settings not written" }
        b.playlists.zip(ids).forEach { (p, id) -> p.cover?.let { restoreCover(id.first, it) } }
        b.playlists.zip(ids).forEach { (p, id) -> p.nameLogo?.let { restoreNameLogo(id.first, it) } }
        artistLogos?.let { dir -> b.artistLogos.forEach { (n, png) -> if (isPlainFileName(n)) writeIfMissing(File(dir, n), png) } }
    }

    private fun pngIn(dir: File?, name: String?): okio.ByteString? =
        dir?.let { d -> name?.takeIf(::isPlainFileName)?.let { File(d, it) } }?.takeIf { it.isFile }?.let { f -> runCatching { f.readBytes().toByteString() }.getOrNull() }?.takeIf(::isPng)

    /** Artist logo names carry a time and a random part, so a file already here under that name is the same logo. */
    private fun writeIfMissing(f: File, png: okio.ByteString) {
        if (f.exists()) return
        try { f.parentFile.mkdirs(); f.writeBytes(png.toByteArray()) } catch (e: java.io.IOException) { f.delete() }
    }

    /** A playlist that already has a name logo here keeps it. */
    private suspend fun restoreNameLogo(id: Long, png: okio.ByteString) {
        val dir = playlistLogos ?: return
        val f = File(dir, "$id-${now()}.png")
        try {
            dir.mkdirs()
            f.writeBytes(png.toByteArray())
            if (dao.setNameLogoIfNone(id, f.name) == 0) f.delete()
        } catch (e: java.io.IOException) { f.delete() }
    }

    private fun coverFile(name: String?): File? = covers?.let { dir -> name?.let { File(dir, it) } }?.takeIf { it.isFile }

    /** A playlist that already has a cover on this phone keeps it. A cover that can't be written leaves the default. */
    private suspend fun restoreCover(id: Long, jpeg: ByteString) {
        val dir = covers ?: return
        if (dao.coverOf(id) != null) return
        val f = File(dir, "$id-${now()}.jpg") // a fresh name: the old phone's name may already be taken here
        try {
            dir.mkdirs()
            f.writeBytes(jpeg.toByteArray())
            if (dao.setCoverIfNone(id, f.name) == 0) f.delete()
        } catch (e: java.io.IOException) { f.delete() }
    }
}

sealed interface RestoreStatus {
    data object Idle : RestoreStatus
    data object Running : RestoreStatus
    data object NeedsWifi : RestoreStatus
    data class Failed(val count: Int) : RestoreStatus
}

/**
 * Songs that were saved on the old phone and have no file here, oldest first, kept in a pref until downloaded or forgotten.
 * ponytail: a plain pref, one id per line, and the queue only runs while the app's process lives; pressing Download again
 * continues. A table and a foreground service if a long restore keeps getting killed.
 */
class RestoreQueue(
    private val prefs: Prefs,
    private val songs: SongDao,
    private val save: suspend (com.volvasight.muvyn.data.source.Song) -> Unit,
    private val metered: () -> Boolean,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {
    private val _ids = MutableStateFlow(prefs.getString(KEY, "").orEmpty().lines().filter { it.isNotEmpty() })
    val ids: StateFlow<List<String>> = _ids
    private val _status = MutableStateFlow<RestoreStatus>(RestoreStatus.Idle)
    val status: StateFlow<RestoreStatus> = _status
    private var job: Job? = null

    private fun store(list: List<String>) {
        _ids.value = list
        prefs.edit().putString(KEY, list.joinToString("\n")).apply()
    }

    /** Written at once: the app exits right after a restore. */
    fun add(new: List<String>) {
        _ids.value = (_ids.value + new).distinct()
        check(prefs.edit().putString(KEY, _ids.value.joinToString("\n")).commit()) { "list not written" }
    }

    fun forget() { stop(); store(emptyList()) }

    fun start(wifiOnly: Boolean) {
        if (job?.isActive == true) return
        _status.value = RestoreStatus.Running
        job = scope.launch { run(wifiOnly) }
    }

    /** The song downloading now still finishes, like one the listener saved by hand. */
    fun stop() { job?.cancel(); _status.value = RestoreStatus.Idle }

    suspend fun run(wifiOnly: Boolean) {
        var failed = 0
        var inARow = 0
        for (id in _ids.value) {
            if (wifiOnly && metered()) { _status.value = RestoreStatus.NeedsWifi; return }
            val row = songs.get(id)
            if (row == null || row.isSaved) { store(_ids.value - id); continue }
            save(row.toSong())
            if (songs.get(id)?.isSaved == true) { store(_ids.value - id); inARow = 0; continue }
            failed++
            // the connection is gone, not the songs: stop before every song in the list reports a failure
            if (++inARow == MAX_FAILS_IN_A_ROW) break
        }
        _status.value = if (failed > 0) RestoreStatus.Failed(failed) else RestoreStatus.Idle
    }

    private companion object {
        const val KEY = "restore_pending"
        const val MAX_FAILS_IN_A_ROW = 3
    }
}

