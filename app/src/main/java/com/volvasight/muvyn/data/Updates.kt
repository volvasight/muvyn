package com.volvasight.muvyn.data

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File

data class Release(val version: String, val notes: String, val apkUrl: String, val sizeBytes: Long) {
    /** The first line of the release notes, for the card on Home. */
    val headline: String get() = notes.lineSequence().map { it.trim().trimStart('#', '-', '*', ' ') }.firstOrNull { it.isNotEmpty() }.orEmpty()
}

/**
 * One line of the change log: a version, its notes as written, the date it came out (GitHub's ISO text, may be
 * empty) and the release page on GitHub (empty in a list kept by an older app, see [pageUrl]).
 */
data class LogEntry(val version: String, val notes: String, val date: String, val url: String = "") {
    /** Where tapping the entry goes; built from the version when GitHub's own link wasn't kept. */
    val pageUrl: String get() = url.ifBlank { "https://github.com/volvasight/muvyn/releases/tag/v$version" }
}

/**
 * Every published phone release, newest first as GitHub sends them. The desktop app has its own releases in the same
 * list; only the ones carrying an APK belong to the phone. Drafts and releases without a tag are left out.
 */
fun parseReleases(json: String): List<LogEntry> {
    val a = org.json.JSONArray(json)
    return (0 until a.length()).map { a.getJSONObject(it) }
        .filter { !it.optBoolean("draft") && it.optString("tag_name").isNotEmpty() && it.hasApk() }
        .map { LogEntry(tagVersion(it.optString("tag_name")), it.optString("body"), it.optString("published_at"), it.optString("html_url")) }
}

private fun JSONObject.hasApk(): Boolean {
    val assets = optJSONArray("assets") ?: return false
    return (0 until assets.length()).any { assets.getJSONObject(it).optString("name").endsWith(".apk") }
}

/** "v1.0.0" and "android-v1.0.1" both give the bare number. */
fun tagVersion(tag: String) = tag.removePrefix("android-").removePrefix("v")

internal fun List<LogEntry>.toJson() =
    org.json.JSONArray(map { org.json.JSONObject().put("v", it.version).put("n", it.notes).put("d", it.date).put("u", it.url) }).toString()

/** The kept list; one saved before the release page was kept has no "u" and falls back in [LogEntry.pageUrl]. */
internal fun logFromJson(json: String): List<LogEntry> = runCatching {
    val a = org.json.JSONArray(json)
    (0 until a.length()).map { a.getJSONObject(it).let { o -> LogEntry(o.getString("v"), o.optString("n"), o.optString("d"), o.optString("u")) } }
}.getOrDefault(emptyList())

/** Release notes as people read them: no #, **, backticks or link addresses; list dashes become bullets. */
fun plainNotes(markdown: String): String =
    markdown.lines().map { raw ->
        raw.trim().replace(Regex("^#{1,6}\\s*"), "").replace(Regex("^[-*]\\s+"), "• ")
            .replace(Regex("\\[([^\\]]*)]\\([^)]*\\)"), "$1").replace("**", "").replace("__", "").replace("`", "")
    }.joinToString("\n").replace(Regex("\n{3,}"), "\n\n").trim()

sealed interface UpdateState {
    data object None : UpdateState
    data class Available(val release: Release) : UpdateState
    data class Downloading(val release: Release, val doneBytes: Long) : UpdateState
    data class Failed(val release: Release) : UpdateState
    /** Downloaded; Android's own install screen is (or was) showing. Tapping Update shows it again. */
    data class Ready(val release: Release, val file: File) : UpdateState
}

/**
 * The newest phone release in GitHub's release list: the first one, not a draft or pre-release, with an APK attached.
 * GitHub's own "latest" can be a desktop release, which has no APK, so it isn't used.
 */
fun newestPhoneRelease(json: String): Release? {
    val a = org.json.JSONArray(json)
    return (0 until a.length()).map { a.getJSONObject(it) }
        .filter { !it.optBoolean("draft") && !it.optBoolean("prerelease") }
        .firstNotNullOfOrNull(::parseRelease)
}

/** Reads one release from GitHub; null if it has no APK attached. */
fun parseRelease(json: String): Release? = parseRelease(JSONObject(json))

private fun parseRelease(o: JSONObject): Release? {
    val assets = o.optJSONArray("assets") ?: return null
    for (i in 0 until assets.length()) {
        val a = assets.getJSONObject(i)
        if (a.optString("name").endsWith(".apk")) {
            return Release(tagVersion(o.optString("tag_name")), o.optString("body"), a.getString("browser_download_url"), a.optLong("size"))
        }
    }
    return null
}

/**
 * Asks GitHub whether a newer MUVYN is out, downloads it and hands it to Android's installer. Android then checks
 * the new file is signed with the same key, so only a real MUVYN release can update the app.
 */
class Updates(
    private val context: Context,
    private val client: OkHttpClient,
    private val prefs: SharedPreferences,
    private val currentVersion: String,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _state = MutableStateFlow<UpdateState>(UpdateState.None)
    val state: StateFlow<UpdateState> = _state.asStateFlow()
    private val _checking = MutableStateFlow(false)
    val checking: StateFlow<Boolean> = _checking.asStateFlow()
    private val _later = MutableStateFlow(prefs.getString(LATER, null))
    /** The version "Later" was tapped for; Home hides the card for it, Settings still offers it. */
    val laterFor: StateFlow<String?> = _later.asStateFlow()
    private val _lastChecked = MutableStateFlow(prefs.getLong(LAST_CHECK, 0))
    /** When GitHub last answered, 0 if never. */
    val lastChecked: StateFlow<Long> = _lastChecked.asStateFlow()
    private var download: Job? = null

    private val _log = MutableStateFlow(logFromJson(prefs.getString(LOG, null).orEmpty()))
    /** The change log kept on the phone, newest first; empty until it has loaded once. */
    val log: StateFlow<List<LogEntry>> = _log.asStateFlow()
    private val _logFailed = MutableStateFlow(false)
    /** The last try to load it failed, so [log] is the older list. */
    val logFailed: StateFlow<Boolean> = _logFailed.asStateFlow()

    /** Fetches the list of releases; on a failure the kept list stays and [logFailed] is set. */
    fun loadLog() {
        scope.launch {
            val result = runCatching { withContext(Dispatchers.IO) { fetchLog() } }
            _logFailed.value = result.isFailure
            result.getOrNull()?.takeIf { it.isNotEmpty() }?.let { _log.value = it; prefs.edit().putString(LOG, it.toJson()).apply() }
        }
    }

    private fun fetchLog(): List<LogEntry> {
        val req = Request.Builder().url("$RELEASES?per_page=100").header("Accept", "application/vnd.github+json").header("User-Agent", "MUVYN/$currentVersion").build()
        return client.newCall(req).execute().use { r ->
            check(r.isSuccessful) { "GitHub answered ${r.code}" }
            parseReleases(r.body!!.string())
        }
    }

    /** On app start: asks GitHub at most once a day. */
    fun checkDaily() { if (now() - _lastChecked.value > DAY_MS) check() }

    fun check() {
        if (_checking.value || _state.value is UpdateState.Downloading) return
        _checking.value = true
        scope.launch {
            val result = runCatching { withContext(Dispatchers.IO) { fetchLatest() } }
            _checking.value = false
            // offline or GitHub busy: try again next time, the old answer stands
            if (result.isFailure) return@launch
            _lastChecked.value = now(); prefs.edit().putLong(LAST_CHECK, _lastChecked.value).apply()
            val release = result.getOrNull()
            val current = _state.value
            _state.value = when {
                release == null || !isNewer(release.version, currentVersion) -> UpdateState.None
                current is UpdateState.Ready && current.release.version == release.version -> current
                current is UpdateState.Downloading -> current
                else -> UpdateState.Available(release)
            }
        }
    }

    fun later(release: Release) { _later.value = release.version; prefs.edit().putString(LATER, release.version).apply() }

    fun update() {
        when (val s = _state.value) {
            is UpdateState.Ready -> install(s.file)
            is UpdateState.Available -> start(s.release)
            is UpdateState.Failed -> start(s.release)
            else -> Unit
        }
    }

    private fun start(r: Release) {
        download?.cancel()
        _state.value = UpdateState.Downloading(r, 0)
        download = scope.launch {
            val file = runCatching { withContext(Dispatchers.IO) { fetchApk(r) } }.getOrNull()
            if (file == null) { _state.value = UpdateState.Failed(r); return@launch }
            _state.value = UpdateState.Ready(r, file)
            install(file)
        }
    }

    private fun fetchLatest(): Release? {
        val req = Request.Builder().url("$RELEASES?per_page=30").header("Accept", "application/vnd.github+json").header("User-Agent", "MUVYN/$currentVersion").build()
        return client.newCall(req).execute().use { r ->
            check(r.isSuccessful) { "GitHub answered ${r.code}" }
            newestPhoneRelease(r.body!!.string())
        }
    }

    private fun fetchApk(r: Release): File {
        val dir = File(context.cacheDir, "updates").apply { deleteRecursively(); mkdirs() }
        val file = File(dir, "muvyn-${r.version}.apk")
        client.newCall(Request.Builder().url(r.apkUrl).header("User-Agent", "MUVYN/$currentVersion").build()).execute().use { resp ->
            check(resp.isSuccessful) { "download failed: ${resp.code}" }
            val body = resp.body!!
            file.outputStream().use { out ->
                val input = body.byteStream()
                val buf = ByteArray(64 * 1024)
                var done = 0L; var shown = 0L
                while (true) {
                    val n = input.read(buf); if (n < 0) break
                    out.write(buf, 0, n); done += n
                    if (done - shown > 256 * 1024) { shown = done; _state.value = UpdateState.Downloading(r, done) }
                }
            }
        }
        return file
    }

    /** Android's installer; the first time Android asks to allow installs from MUVYN, then the user taps Update again. */
    private fun install(file: File) {
        val pm = context.packageManager
        val intent = if (android.os.Build.VERSION.SDK_INT >= 26 && !pm.canRequestPackageInstalls()) {
            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
        } else {
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.updates", file)
            Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    companion object {
        private const val RELEASES = "https://api.github.com/repos/volvasight/muvyn/releases"
        const val LOG = "change_log"
        const val LAST_CHECK = UPDATE_LAST_CHECK
        const val LATER = UPDATE_LATER
        private const val DAY_MS = 24 * 60 * 60 * 1000L
    }
}
