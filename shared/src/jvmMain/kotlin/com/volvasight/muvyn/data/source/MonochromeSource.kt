package com.volvasight.muvyn.data.source

import com.volvasight.muvyn.data.HttpCaps
import com.volvasight.muvyn.data.stringCapped
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit

/** A song in Monochrome's search results. [durationMs] is as Tidal gives it. */
data class MonochromeResult(val id: String, val title: String, val artists: List<String>, val durationMs: Long, val playable: Boolean)

/**
 * The song as lossless FLAC from Monochrome's track server (the one Mochy Music also uses), or null without a sure match.
 * Unofficial and not ours: the server plays through someone else's Tidal account and can go away any day, so a failure
 * is remembered for a few minutes instead of costing every song a wait.
 */
class MonochromeSource(
    client: OkHttpClient,
    private val base: String = "https://apiv2.monochrome.st/default",
    private val now: () -> Long = System::currentTimeMillis,
    /** Says how each lookup went, for a log. */
    private val log: (String) -> Unit = {},
    /** The playback pass the server asks for; null (the desktop) sends none. */
    private val session: PlaybackSession? = null,
) {
    @Volatile private var downUntil = 0L
    /** The server often takes over 10 s to answer a search, then answers in 1 s the next time: it gets 20 s, and a second try. */
    private val client = client.newBuilder().readTimeout(20, java.util.concurrent.TimeUnit.SECONDS).build()

    /** What was found (or not) for a song, so a tap, the lookups ahead and the upgrade check do not each ask the server again. */
    private class Seen(val at: Long, val stream: ResolvedStream?, val pass: String? = null)
    private val seen = ConcurrentHashMap<String, Seen>()
    private val locks = ConcurrentHashMap<String, Mutex>()
    /** The server refuses when asked too much at once, so only a couple of lookups run together. */
    private val gate = Semaphore(2)

    suspend fun find(song: Song): ResolvedStream? {
        recall(song)?.let { if (it.stream == null) log("${song.id}: not found a moment ago, not asked again yet"); return it.stream }
        if (now() < downUntil) return null.also { log("${song.id}: not asked, the server is left alone for ${(downUntil - now()) / 1000} s more") }
        // the same song asked by several callers at once is looked up once; the others read what it found
        return locks.computeIfAbsent(song.id) { Mutex() }.withLock {
            recall(song)?.let { return@withLock it.stream }
            if (now() < downUntil) return@withLock null
            gate.withPermit { lookup(song) }
        }
    }

    private fun recall(song: Song): Seen? = seen[song.id]?.takeIf {
        val s = it.stream
        // a link carries its pass: once that pass is replaced or dropped, the link would 401
        if (s != null) s.expiresAtMs - LINK_SPARE_MS > now() && (it.pass == null || it.pass == session?.current())
        else now() - it.at < NOT_FOUND_MS
    }

    private suspend fun lookup(song: Song): ResolvedStream? {
        try {
            var pass = session?.get()
            val search = base.toHttpUrl().newBuilder().addPathSegments("search/tracks")
                .addQueryParameter("q", "${searchTitle(song)} ${song.artist.removeSuffix(" - Topic")}").addQueryParameter("limit", "16").build()
            suspend fun searchWith(p: String?) = searchOnce(search.withPass(p)) ?: searchOnce(search.withPass(p), last = true)!!
            val body = try { searchWith(pass) } catch (_: Refused) {
                // the pass was refused: renewed once and asked once more; a second refusal is a plain miss, no pause
                pass = renewed(pass)
                // no new pass to be had: every song would be refused, so the server is left alone for a while
                if (pass == null) return null.also { downUntil = now() + refusedMs(); log("${song.id}: the search was refused and no new pass came, server left alone") }
                try { searchWith(pass) } catch (_: Refused) { null }
                    ?: return null.also { log("${song.id}: the search was refused, asked again next time") }
            }
            val results = parseMonochromeResults(body)
            val hits = results.filter { it.playable && isSameRecording(song, it.title, it.artists, "", it.durationMs / 1000) }
            if (hits.isEmpty()) return null.also {
                seen[song.id] = Seen(now(), null)
                log("no match for ${song.id} \"${song.title}\" ${song.durationSec}s among ${results.joinToString { "\"${it.title}\" ${it.durationMs / 1000}s" }}")
            }
            // every sure match is tried in turn: the first may not be FLAC, or its file may be gone, while the next is the copy
            var lastCode = 0
            var anyNotFlac = false
            var unanswered = false
            for (hit in hits) {
                val track = base.toHttpUrl().newBuilder().addPathSegments("track").addPathSegment(hit.id).build()
                // the first bytes say whether it really is FLAC; the range's total says how big, which gives the bitrate for the label.
                // -1: not FLAC. null: the server said no this time (busy, an error), so it is asked again next time
                var code = 0
                suspend fun check(p: String?) = client.newCall(request(track.withPass(p)).header("Range", "bytes=0-3").build()).read { r ->
                    code = r.code
                    if (code != 206 && code != 200) return@read null
                    if (r.body!!.source().readUtf8(4) == "fLaC") r.header("Content-Range")?.substringAfter('/')?.toLongOrNull() ?: 0L else -1L
                }
                var checked = check(pass)
                var fresh = false
                if (code == 401 && pass != null) {
                    // the pass was refused: renewed once, and the check asked once more with the new one
                    renewed(pass)?.let { pass = it; fresh = true; checked = check(it) }
                }
                lastCode = code
                if (checked == null) {
                    // asked too often, or the pass refused: the next candidate would only be refused too
                    if (code == 429 || (code == 401 && !fresh)) {
                        downUntil = now() + if (code == 429) RATE_LIMITED_MS else refusedMs()
                        return null.also { log("${song.id}: the file check got answer $code, asked again next time") }
                    }
                    unanswered = true
                    log("${song.id}: candidate ${hit.id} check got answer $code, trying the next")
                    continue
                }
                if (checked < 0) { anyNotFlac = true; log("${song.id}: candidate ${hit.id} isn't FLAC, trying the next"); continue }
                val kbps = if (checked > 0 && hit.durationMs > 0) (checked * 8 / hit.durationMs).toInt() else 0
                // the link dies with its pass, so neither this cache nor StreamResolver's keeps it longer
                val expires = if (pass != null && session != null) minOf(now() + LINK_LIFE_MS, session.expiresAtMs()) else now() + LINK_LIFE_MS
                return ResolvedStream(track.withPass(pass), "audio/flac", kbps, expires, fromMonochrome = true).also { seen[song.id] = Seen(now(), it, pass) }
            }
            // surely no FLAC copy only when every candidate answered and none was FLAC; a refusal is asked again next time
            if (anyNotFlac && !unanswered) seen[song.id] = Seen(now(), null)
            return null.also { log("${song.id}: no FLAC copy among ${hits.size} candidates, last answer $lastCode") }
        } catch (e: IOException) {
            // asked too often (429): a short pause. Any other failure: the server is left alone for a few minutes
            downUntil = now() + if (e.message?.contains("429") == true) RATE_LIMITED_MS else DOWN_MS
            log("${song.id}: server left alone for ${(downUntil - now()) / 1000} s after ${e.javaClass.simpleName}")
            return null
        }
    }

    /** One search; a slow or failed answer is null so it is asked once more, except a refusal for asking too often and the [last] try. */
    private suspend fun searchOnce(url: String, last: Boolean = false): String? = try {
        client.newCall(request(url).build()).read { r -> if (r.isSuccessful) r.body!!.stringCapped(HttpCaps.JSON_BYTES, "the lossless server") else throw if (r.code == 401) Refused() else IOException("HTTP ${r.code}") }
    } catch (e: IOException) {
        if (last || e is Refused || e.message?.contains("429") == true) throw e
        log("search failed (${e.javaClass.simpleName}), asking once more"); null
    }

    /** Forgets the refused [pass] and gives a different one, or null. */
    private suspend fun renewed(pass: String?): String? {
        if (pass == null || session == null) return null
        session.drop(pass)
        return session.get()?.takeIf { it != pass }
    }

    /** Desktop never gets a pass, so its pause is long; on the phone a check may bring one soon. */
    private fun refusedMs() = if (session == null) DOWN_MS else RATE_LIMITED_MS

    private class Refused : IOException("HTTP 401")

    private fun HttpUrl.withPass(pass: String?) = (if (pass == null) this else newBuilder().setQueryParameter("s", pass).build()).toString()

    private fun request(url: String) = Request.Builder().url(url).header("User-Agent", OkHttpDownloader.USER_AGENT)

    private companion object {
        const val LINK_LIFE_MS = 60 * 60 * 1000L
        const val DOWN_MS = 5 * 60 * 1000L
        const val RATE_LIMITED_MS = 60 * 1000L
        const val NOT_FOUND_MS = 10 * 60 * 1000L
        /** A found link is used again until this long before it expires. */
        const val LINK_SPARE_MS = 5 * 60 * 1000L
    }
}

fun parseMonochromeResults(json: String): List<MonochromeResult> {
    val tracks = JSONObject(json).optJSONArray("tracks") ?: return emptyList()
    return List(tracks.length()) { tracks.getJSONObject(it) }.mapNotNull { t ->
        val names = t.optJSONArray("artistNames")
        MonochromeResult(
            id = t.optString("trackId").ifEmpty { return@mapNotNull null },
            title = t.optString("title"),
            artists = List(names?.length() ?: 0) { names!!.getString(it) },
            durationMs = t.optLong("duration"),
            playable = t.optBoolean("playable", true),
        )
    }
}
