package com.volvasight.muvyn.data

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.security.MessageDigest

data class Release(
    val version: String, val notes: String, val apkUrl: String, val sizeBytes: Long,
    /** The APK's file name in the release, as the checksum list names it. */
    val apkName: String = "MUVYN.apk",
    /** The APK's SHA-256 from GitHub's own asset record ("sha256:…" there), null when GitHub didn't say. */
    val sha256: String? = null,
    /** Where the release's SHA256SUMS.txt is, when it carries one: the checksum's other source. */
    val sumsUrl: String? = null,
) {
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
    /** [corrupt]: the download arrived but its checksum didn't match, so it was thrown away; trying again re-downloads. */
    data class Failed(val release: Release, val corrupt: Boolean = false) : UpdateState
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
    val list = (0 until assets.length()).map { assets.getJSONObject(it) }
    val apk = list.firstOrNull { it.optString("name").endsWith(".apk") } ?: return null
    val sums = list.firstOrNull { it.optString("name") == "SHA256SUMS.txt" }
    return Release(
        tagVersion(o.optString("tag_name")), o.optString("body"),
        apk.getString("browser_download_url"), apk.optLong("size"),
        apkName = apk.optString("name").ifEmpty { "MUVYN.apk" },
        sha256 = apk.optString("digest").removePrefix("sha256:").lowercase().takeIf { SHA256_HEX.matches(it) },
        sumsUrl = sums?.optString("browser_download_url")?.ifEmpty { null },
    )
}

private val SHA256_HEX = Regex("[0-9a-f]{64}")

/**
 * The only hosts an update (or its checksum list) may come from, first link and every redirect hop alike:
 * GitHub itself and the two hosts GitHub serves release files from. Anything else is refused before a byte is read.
 */
internal fun updateHostAllowed(url: String): Boolean {
    val u = url.toHttpUrlOrNull() ?: return false
    return u.scheme == "https" && u.host in UPDATE_HOSTS
}

private val UPDATE_HOSTS = setOf("github.com", "objects.githubusercontent.com", "release-assets.githubusercontent.com")

/**
 * The checksum [sums] (a SHA256SUMS.txt: "<hex>  <name>" a line) gives for [apkName], or for its only APK when
 * the name isn't there. Null when it gives none.
 */
internal fun checksumFor(sums: String, apkName: String): String? {
    val lines = sums.lines().mapNotNull { line ->
        val parts = line.trim().split(Regex("\\s+"), limit = 2)
        val hex = parts.firstOrNull()?.lowercase()
        if (hex == null || !SHA256_HEX.matches(hex)) null else hex to parts.getOrNull(1)?.trim()?.removePrefix("*").orEmpty()
    }
    return lines.firstOrNull { it.second == apkName }?.first
        ?: lines.singleOrNull { it.second.endsWith(".apk") }?.first
}

/** True when [actual] is the checksum that was expected; a missing or malformed expectation never matches. */
internal fun checksumMatches(expected: String?, actual: String): Boolean =
    expected != null && SHA256_HEX.matches(expected) && MessageDigest.isEqual(expected.toByteArray(), actual.lowercase().toByteArray())

/** The download arrived but isn't the file the release says it is: thrown away, never offered to the installer. */
internal class CorruptUpdate : IOException("the downloaded update did not match its checksum")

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

    // Seams for tests; production always talks to GitHub and Android's installer.
    internal var latestFetcher: () -> Release? = ::fetchLatest
    internal var apkFetcher: (Release) -> File = ::fetchApk
    internal var installer: (File) -> Unit = ::install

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
            parseReleases(r.body!!.stringCapped(HttpCaps.LIST_BYTES, "GitHub"))
        }
    }

    /**
     * On app start: asks GitHub again when the last answer is over an hour old. Releases can land several
     * times a day, and a day-old answer offers yesterday's version first, which feels like updating in steps.
     * One small request per app start at most, and only after an hour, stays well inside GitHub's anonymous
     * rate limit; [update] re-checks before downloading anyway, so this only keeps the card fresh.
     */
    fun checkOnStart() { if (shouldCheck(now(), _lastChecked.value)) check() }

    fun check() {
        if (_checking.value || _state.value is UpdateState.Downloading) return
        _checking.value = true
        scope.launch {
            val result = runCatching { withContext(Dispatchers.IO) { latestFetcher() } }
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

    /**
     * One tap goes straight to the newest release there is right now, not the one an older check offered:
     * GitHub is asked again first, so skipping versions never takes several rounds. If that ask fails
     * (offline, GitHub busy) the offered version is used as before; a download already on the phone is
     * installed as-is when nothing newer turned up.
     */
    fun update() {
        val offered = when (val s = _state.value) {
            is UpdateState.Ready -> s.release
            is UpdateState.Available -> s.release
            is UpdateState.Failed -> s.release
            else -> return
        }
        if (_checking.value) return
        _checking.value = true
        scope.launch {
            val latest = try {
                withContext(Dispatchers.IO) { latestFetcher() }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
            _checking.value = false
            if (latest != null) {
                _lastChecked.value = now(); prefs.edit().putLong(LAST_CHECK, _lastChecked.value).apply()
            }
            val target = pickUpdateTarget(offered, latest, currentVersion)
            val ready = _state.value as? UpdateState.Ready
            when {
                target == null -> _state.value = UpdateState.None
                ready != null && ready.release.version == target.version &&
                    withContext(Dispatchers.IO) { readyFileOk(ready) } -> installer(ready.file)
                // a download already on the phone that is gone, cut short or no longer the release's file
                // (the release was replaced, the file was damaged) is fetched again, never a dead end
                else -> start(target)
            }
        }
    }

    private fun start(r: Release) {
        download?.cancel()
        _state.value = UpdateState.Downloading(r, 0)
        download = scope.launch {
            val ready = try {
                withContext(Dispatchers.IO) {
                    val file = apkFetcher(r)
                    // the file was proved against the release's checksum as it arrived; keeping that checksum
                    // with it lets a later tap prove the file on the phone is still the same one
                    UpdateState.Ready(if (r.sha256 != null) r else r.copy(sha256 = sha256Of(file)), file)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.value = UpdateState.Failed(r, corrupt = e is CorruptUpdate)
                return@launch
            }
            _state.value = ready
            installer(ready.file)
        }
    }

    /** A downloaded file still fit to install: there, whole, and matching its checksum when one is known. */
    private fun readyFileOk(ready: UpdateState.Ready): Boolean {
        val file = ready.file
        if (!file.isFile || file.length() == 0L) return false
        if (ready.release.sizeBytes > 0 && file.length() != ready.release.sizeBytes) return false
        val expected = ready.release.sha256 ?: return true
        return checksumMatches(expected, sha256Of(file))
    }

    private fun fetchLatest(): Release? {
        val req = Request.Builder().url("$RELEASES?per_page=30").header("Accept", "application/vnd.github+json").header("User-Agent", "MUVYN/$currentVersion").build()
        return client.newCall(req).execute().use { r ->
            check(r.isSuccessful) { "GitHub answered ${r.code}" }
            newestPhoneRelease(r.body!!.stringCapped(HttpCaps.LIST_BYTES, "GitHub"))
        }
    }

    /**
     * Downloads the APK and proves it is the release's file before it is offered to Android's installer: only
     * from GitHub's hosts ([updateHostAllowed], redirects included), no bigger than the release says, and its
     * SHA-256 matching GitHub's asset record or the release's SHA256SUMS.txt. A mismatch (or no checksum to
     * check against) deletes the file and fails as [CorruptUpdate], so trying again downloads it afresh.
     * Android's same-signature check still stands behind this.
     */
    private fun fetchApk(r: Release): File {
        val dir = File(context.cacheDir, "updates").apply { deleteRecursively(); mkdirs() }
        val file = File(dir, "muvyn-${r.version}.apk")
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            // the release's own size is the bound; without one, far more than any MUVYN has been
            val cap = if (r.sizeBytes > 0) r.sizeBytes else MAX_APK_BYTES
            openFromGitHub(r.apkUrl).use { resp ->
                check(resp.isSuccessful) { "download failed: ${resp.code}" }
                val body = resp.body!!
                file.outputStream().use { out ->
                    val input = body.byteStream()
                    val buf = ByteArray(64 * 1024)
                    var done = 0L; var shown = 0L
                    while (true) {
                        val n = input.read(buf); if (n < 0) break
                        done += n
                        if (done > cap) throw CorruptUpdate()
                        digest.update(buf, 0, n)
                        out.write(buf, 0, n)
                        if (done - shown > 256 * 1024) { shown = done; _state.value = UpdateState.Downloading(r, done) }
                    }
                    if (r.sizeBytes > 0 && done != r.sizeBytes) throw CorruptUpdate()
                }
            }
            val actual = digest.digest().joinToString("") { "%02x".format(it) }
            if (!checksumMatches(expectedChecksum(r), actual)) throw CorruptUpdate()
            return file
        } catch (e: Exception) {
            file.delete()
            throw e
        }
    }

    /** The checksum to hold the download to: GitHub's asset record, else the release's SHA256SUMS.txt, else none. */
    private fun expectedChecksum(r: Release): String? {
        r.sha256?.let { return it }
        val sums = r.sumsUrl ?: return null
        return try {
            openFromGitHub(sums).use { resp ->
                if (!resp.isSuccessful) null
                else checksumFor(resp.body!!.stringCapped(HttpCaps.SMALL_BYTES, "GitHub"), r.apkName)
            }
        } catch (_: Exception) { null }
    }

    /**
     * A GET that stays on GitHub's hosts: redirects are followed by hand (at most [MAX_REDIRECTS]) and every hop
     * must pass [updateHostAllowed], so a link or a redirect pointing elsewhere is refused, not followed.
     * The caller closes the answer.
     */
    private fun openFromGitHub(url: String): okhttp3.Response {
        val plain = client.newBuilder().followRedirects(false).followSslRedirects(false).build()
        var at = url
        repeat(MAX_REDIRECTS + 1) {
            if (!updateHostAllowed(at)) throw IOException("update link not allowed: ${at.toHttpUrlOrNull()?.host}")
            val resp = plain.newCall(Request.Builder().url(at).header("User-Agent", "MUVYN/$currentVersion").build()).execute()
            val next = resp.header("Location")?.takeIf { resp.code in 300..399 }
            if (next == null) return resp
            resp.close()
            at = at.toHttpUrlOrNull()?.resolve(next)?.toString() ?: throw IOException("update redirect not understood")
        }
        throw IOException("too many update redirects")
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
        private const val MAX_APK_BYTES = 256L * 1024 * 1024
        private const val MAX_REDIRECTS = 5
        private const val RELEASES = "https://api.github.com/repos/volvasight/muvyn/releases"
        const val LOG = "change_log"
        const val LAST_CHECK = UPDATE_LAST_CHECK
        const val LATER = UPDATE_LATER
    }
}

/** How old the last answer from GitHub may be before app start asks again. */
internal const val CHECK_INTERVAL_MS = 60 * 60 * 1000L

internal fun shouldCheck(now: Long, lastChecked: Long): Boolean = now - lastChecked > CHECK_INTERVAL_MS

/**
 * Which release one tap on Update goes to: the newest of what was offered and what GitHub just said,
 * or null when neither is newer than the app itself (the offer was withdrawn, or already installed).
 */
internal fun pickUpdateTarget(offered: Release, latest: Release?, currentVersion: String): Release? {
    // GitHub answered with something older than the offer: the offered release was withdrawn, so it is not
    // installed or downloaded; what GitHub now calls newest is the target instead. No answer (offline) keeps
    // the offer, as before.
    val target = when {
        latest == null -> offered
        isNewer(offered.version, latest.version) -> latest
        isNewer(latest.version, offered.version) -> latest
        else -> offered
    }
    return target.takeIf { isNewer(it.version, currentVersion) }
}

/** A file's SHA-256 as hex, read in pieces. */
internal fun sha256Of(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().use { input ->
        val buf = ByteArray(64 * 1024)
        while (true) {
            val n = input.read(buf); if (n < 0) break
            digest.update(buf, 0, n)
        }
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}
