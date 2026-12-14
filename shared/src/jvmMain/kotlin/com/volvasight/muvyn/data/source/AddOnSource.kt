package com.volvasight.muvyn.data.source

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException
import java.io.InterruptedIOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** How an add-on did lately, for its row. Kept in memory only. */
sealed interface AddOnStatus {
    data object Unknown : AddOnStatus
    data object Working : AddOnStatus
    data object NoMatch : AddOnStatus
    /** Three songs in a row failed: not asked until [retryAtMs]. */
    data class NotAnswering(val retryAtMs: Long) : AddOnStatus
}

/**
 * A lossless copy of the song from one add-on, or null. Only a sure match is used: the same recording by
 * [isSameRecording], a FLAC file (its first bytes, through a Range request) or a DASH playlist whose track is FLAC, not
 * encrypted. A request carries the search words, the track id and the quality, with a plain User-Agent; nothing about
 * the listener.
 */
class AddOnSource(
    client: OkHttpClient,
    val addOn: AddOn,
    private val now: () -> Long = System::currentTimeMillis,
    private val log: (String) -> Unit = {},
    /** Per call, and for the reply to start: some add-ons take 15 s. */
    limitMs: Long = 20_000,
) {
    // some add-ons take 4-15 s a call; the race gives an add-on's whole lookup (three calls) a minute, see ChoosingSource
    private val client = client.newBuilder().callTimeout(limitMs, TimeUnit.MILLISECONDS).readTimeout(limitMs, TimeUnit.MILLISECONDS).build()
    private val _status = MutableStateFlow<AddOnStatus>(AddOnStatus.Unknown)
    val status: StateFlow<AddOnStatus> = _status
    private val failures = AtomicInteger()
    /** Songs that already counted a failure since the last answer: one song asked again and again is one failure. */
    private val failed = ConcurrentHashMap.newKeySet<String>()

    private class Seen(val at: Long, val stream: ResolvedStream?)
    private val seen = ConcurrentHashMap<String, Seen>()
    private val locks = ConcurrentHashMap<String, Mutex>()

    /** True while it is left alone after three songs in a row failed. */
    fun skipped(): Boolean = (_status.value as? AddOnStatus.NotAnswering)?.let { now() < it.retryAtMs } == true

    suspend fun find(song: Song): ResolvedStream? {
        recall(song)?.let { return it.stream }
        if (skipped()) return null
        // the same song asked by several callers at once is looked up once
        return locks.computeIfAbsent(song.id) { Mutex() }.withLock {
            recall(song)?.let { return@withLock it.stream }
            if (skipped()) null else lookup(song)
        }
    }

    private fun recall(song: Song): Seen? = seen[song.id]?.takeIf { s ->
        s.stream?.let { it.expiresAtMs > now() } ?: (now() - s.at < NOT_FOUND_MS)
    }

    private suspend fun lookup(song: Song): ResolvedStream? {
        val title = searchTitle(song)
        if (title.isEmpty()) return miss(song, "no title to search with")
        val base = addOn.base.toHttpUrl()
        try {
            val search = base.newBuilder().addPathSegment("search").addQueryParameter("q", "$title ${song.artist.removeSuffix(" - Topic")}").build()
            val tracks = json(search)?.optJSONArray("tracks") ?: return answered(miss(song, "the search answer isn't JSON"))
            val hit = List(tracks.length()) { tracks.optJSONObject(it) }.filterNotNull().firstOrNull { t ->
                val artist = t.optJSONArray("artists")?.let { a -> List(a.length()) { a.optString(it) } } ?: listOf(t.optString("artist"))
                t.optString("id").isNotEmpty() && isSameRecording(song, t.optString("title"), artist, t.optString("album"), t.optDouble("duration", 0.0).toLong())
            } ?: return answered(miss(song, "no match among ${tracks.length()} results"))
            val stream = json(base.newBuilder().addPathSegment("stream").addPathSegment(hit.optString("id")).addQueryParameter("quality", "LOSSLESS").build())
                ?: return answered(miss(song, "the stream answer isn't JSON"))
            if (stream.optBoolean("encrypted")) return answered(miss(song, "the stream is encrypted"))
            val url = stream.optString("url").takeIf { it.isNotEmpty() }?.let { base.resolve(it) } ?: return answered(miss(song, "no stream link"))
            // the first bytes say whether it really is FLAC; the range's total gives the bitrate for the label.
            // An HLS playlist, a lossy file or a server that ignores Range is no match; a DASH playlist is read below
            val total = if (stream.optString("format") == "dash" || stream.optString("manifest") == "dash") DASH
            else client.newCall(request(url).header("Range", "bytes=0-3").build()).read { r ->
                if (r.code >= 500) throw IOException("HTTP ${r.code}")
                val head = r.body!!.source().let { if (it.request(4)) it.readUtf8(4) else "" }
                when {
                    r.isSuccessful && (head == "<?xm" || head == "<MPD") -> DASH
                    r.code != 206 || head != "fLaC" -> -1L
                    else -> r.header("Content-Range")?.substringAfter('/')?.toLongOrNull() ?: 0L
                }
            }
            if (total == DASH) return answered(dash(song, url))
            if (total < 0) return answered(miss(song, "the copy isn't FLAC"))
            val sec = hit.optDouble("duration", 0.0)
            val kbps = if (total > 0 && sec > 0) (total * 8 / (sec * 1000)).toInt() else 0
            return answered(ResolvedStream(url.toString(), "audio/flac", kbps, now() + LINK_LIFE_MS, addOn = addOn.key).also { seen[song.id] = Seen(now(), it) })
        } catch (e: InterruptedIOException) {
            // slow is not broken: some add-ons take 15 s a call and answer the next time
            log("${addOn.key}: ${song.id} too slow ($e)")
            return null
        } catch (e: IOException) {
            // unreachable or answering with errors; three songs in a row and it is left alone for a while
            if (failed.add(song.id) && failures.incrementAndGet() >= 3) { failures.set(0); failed.clear(); _status.value = AddOnStatus.NotAnswering(now() + SKIP_MS) }
            log("${addOn.key}: ${song.id} failed ($e)")
            return null
        }
    }

    /** The DASH playlist at [url], when its track is FLAC in parts this can play and save; the bitrate is the playlist's own. */
    private suspend fun dash(song: Song, url: HttpUrl): ResolvedStream? {
        val track = client.newCall(request(url).build()).read { r ->
            if (r.code >= 500) throw IOException("HTTP ${r.code}")
            if (r.isSuccessful) parseDash(r.body!!.string(), url.toString()) else null
        } ?: return miss(song, "a DASH playlist this can't read")
        if (!track.isFlac) return miss(song, "the DASH copy is ${track.codecs.ifEmpty { "of no codec said" }}, not FLAC")
        return ResolvedStream(url.toString(), DASH_MIME, (track.bandwidth / 1000).toInt(), now() + LINK_LIFE_MS, addOn = addOn.key).also { seen[song.id] = Seen(now(), it) }
    }

    /** Null for an answer that isn't a JSON object (an error page, a Wi-Fi login page); an error code is a failure. */
    private suspend fun json(url: HttpUrl): JSONObject? = client.newCall(request(url).build()).read { r ->
        if (r.code >= 500) throw IOException("HTTP ${r.code}")
        if (!r.isSuccessful) null else runCatching { JSONObject(r.body!!.string()) }.getOrNull()
    }

    private fun answered(found: ResolvedStream?): ResolvedStream? {
        failures.set(0)
        failed.clear()
        _status.value = if (found != null) AddOnStatus.Working else AddOnStatus.NoMatch
        return found
    }

    private fun miss(song: Song, why: String): ResolvedStream? {
        seen[song.id] = Seen(now(), null)
        log("${addOn.key}: ${song.id} \"${song.title}\": $why")
        return null
    }

    private fun request(url: HttpUrl) = Request.Builder().url(url).header("User-Agent", addOnUserAgent())

    private companion object {
        const val LINK_LIFE_MS = 30 * 60 * 1000L
        const val NOT_FOUND_MS = 3 * 60 * 1000L
        const val SKIP_MS = 3 * 60 * 1000L
        /** The Range probe's answer for a DASH playlist. */
        const val DASH = -2L
    }
}
