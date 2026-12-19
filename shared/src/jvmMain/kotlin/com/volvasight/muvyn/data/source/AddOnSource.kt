package com.volvasight.muvyn.data.source

import com.volvasight.muvyn.data.HttpCaps
import com.volvasight.muvyn.data.ResponseTooLarge
import com.volvasight.muvyn.data.stringCapped
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException
import java.io.InterruptedIOException
import java.net.UnknownHostException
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
    // some add-ons take 4-15 s a call; the race gives an add-on's whole lookup (three calls) a minute, see ChoosingSource.
    // Its own client, never the shared one: an add-on's answers (and its redirects) may not point the phone at
    // the home network or downgrade https to http, see [guardedForAddOn].
    private val client = client.newBuilder().callTimeout(limitMs, TimeUnit.MILLISECONDS).readTimeout(limitMs, TimeUnit.MILLISECONDS).build()
        .let { c -> addOn.base.toHttpUrlOrNull()?.let { c.guardedForAddOn(it) } ?: c }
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
            val hits = List(tracks.length()) { tracks.optJSONObject(it) }.filterNotNull().filter { t ->
                val artist = t.optJSONArray("artists")?.let { a -> List(a.length()) { a.optString(it) } } ?: listOf(t.optString("artist"))
                t.optString("id").isNotEmpty() && isSameRecording(song, t.optString("title"), artist, t.optString("album"), t.optDouble("duration", 0.0).toLong())
            }
            if (hits.isEmpty()) return answered(miss(song, "no match among ${tracks.length()} results"))
            // every sure match is tried in turn, at the highest quality first: the first may be a preview,
            // encrypted or not FLAC while the next candidate, or a lower quality of it, is the full copy
            var reason = "no usable copy"
            var failure: IOException? = null
            for (hit in hits.take(MAX_CANDIDATES)) {
                for (quality in addOnQualityOrder(addOn.qualities)) {
                    try {
                        val (found, why) = attempt(base, hit, quality)
                        if (found != null) return answered(found.also { seen[song.id] = Seen(now(), it) })
                        reason = why
                    } catch (e: InterruptedIOException) {
                        throw e
                    } catch (e: IOException) {
                        failure = e
                        reason = "the stream failed (${e.javaClass.simpleName})"
                        log("${addOn.key}: candidate ${hit.optString("id")} at $quality failed (${e.javaClass.simpleName}), trying the next")
                    }
                }
            }
            // every try failing outright is this add-on failing, not a sure no-match to remember
            failure?.let { if (reason.startsWith("the stream failed")) throw it }
            return answered(miss(song, reason))
        } catch (e: InterruptedIOException) {
            // slow is not broken: some add-ons take 15 s a call and answer the next time
            log("${addOn.key}: ${song.id} too slow (${e.javaClass.simpleName})")
            return null
        } catch (e: IOException) {
            // unreachable or answering with errors; three songs in a row and it is left alone for a while
            if (failed.add(song.id) && failures.incrementAndGet() >= 3) { failures.set(0); failed.clear(); _status.value = AddOnStatus.NotAnswering(now() + SKIP_MS) }
            log("${addOn.key}: ${song.id} failed (${e.javaClass.simpleName})")
            return null
        }
    }

    /** One candidate at one quality: the stream, or null and why not, so the next quality or candidate can be tried. */
    private suspend fun attempt(base: HttpUrl, hit: JSONObject, quality: String): Pair<ResolvedStream?, String> {
        val stream = json(base.newBuilder().addPathSegment("stream").addPathSegment(hit.optString("id")).addQueryParameter("quality", quality).build())
            ?: return null to "the stream answer isn't JSON"
        if (stream.optBoolean("encrypted")) return null to "the stream is encrypted"
        val url = stream.optString("url").takeIf { it.isNotEmpty() }?.let { base.resolve(it) } ?: return null to "no stream link"
        // the link is the add-on's word, not the listener's: https anywhere public, plain http only back to a
        // home-network add-on itself, and a public add-on never into the home network
        if (!addOnUrlAllowed(base, url)) return null to "the stream link points somewhere an add-on may not"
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
        if (total == DASH) return dash(url)
        if (total < 0) return null to "the copy isn't FLAC"
        val sec = hit.optDouble("duration", 0.0)
        val kbps = if (total > 0 && sec > 0) (total * 8 / (sec * 1000)).toInt() else 0
        return ResolvedStream(url.toString(), "audio/flac", kbps, now() + LINK_LIFE_MS, addOn = addOn.key) to ""
    }

    /** The DASH playlist at [url], when its track is FLAC in parts this can play and save; the bitrate is the playlist's own. */
    private suspend fun dash(url: HttpUrl): Pair<ResolvedStream?, String> {
        val track = try {
            client.newCall(request(url).build()).read { r ->
                if (r.code >= 500) throw IOException("HTTP ${r.code}")
                if (r.isSuccessful) parseDash(r.body!!.stringCapped(HttpCaps.LIST_BYTES, "the add-on"), url.toString()) else null
            }
        } catch (_: ResponseTooLarge) { null } ?: return null to "a DASH playlist this can't read"
        if (!track.isFlac) return null to "the DASH copy is ${track.codecs.ifEmpty { "of no codec said" }}, not FLAC"
        return ResolvedStream(url.toString(), DASH_MIME, (track.bandwidth / 1000).toInt(), now() + LINK_LIFE_MS, addOn = addOn.key) to ""
    }

    /** Null for an answer that isn't a JSON object (an error page, a Wi-Fi login page); an error code is a failure. */
    private suspend fun json(url: HttpUrl): JSONObject? = client.newCall(request(url).build()).read { r ->
        if (r.code >= 500) throw IOException("HTTP ${r.code}")
        // an answer too big to be the search or stream JSON asked for is no answer, like one that isn't JSON
        if (!r.isSuccessful) null else runCatching { JSONObject(r.body!!.stringCapped(HttpCaps.LIST_BYTES, "the add-on")) }.getOrNull()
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
        /** Sure matches tried before giving up: each is up to three quality calls, and the race's minute is shared. */
        const val MAX_CANDIDATES = 4
    }
}

/**
 * Where an add-on may point the phone. The add-on at [base] was added by the listener; the links in its answers
 * were not. https to a public host is fine (a CDN), plain http only back to the add-on's own host and only when
 * that host is on the home network, and a public add-on may never point at a private, loopback or link-local
 * address. Anything that isn't http/https is refused.
 */
internal fun addOnUrlAllowed(base: HttpUrl, url: HttpUrl): Boolean = when (url.scheme) {
    "https" -> isPrivateOrLocalHost(base.host) || !isPrivateOrLocalHost(url.host)
    "http" -> url.host.equals(base.host, ignoreCase = true) && isPrivateOrLocalHost(base.host)
    else -> false
}

internal fun addOnUrlAllowed(base: HttpUrl, url: String): Boolean =
    url.toHttpUrlOrNull()?.let { addOnUrlAllowed(base, it) } ?: false

/**
 * A client for one add-on's traffic, derived from the shared one so pools and timeouts stay: https never
 * downgrades to http (nor http upgrades by redirect), every request — the first and each redirect hop, which a
 * network interceptor sees — must pass [addOnUrlAllowed], and a public add-on's hostnames may not resolve into
 * the home network. A home-network add-on is left to resolve as it likes: pointing around its own network is
 * what it is for.
 */
internal fun OkHttpClient.guardedForAddOn(base: HttpUrl): OkHttpClient {
    val resolve = dns
    return newBuilder()
        .followSslRedirects(false)
        .dns(object : Dns {
            override fun lookup(hostname: String): List<java.net.InetAddress> {
                val addresses = resolve.lookup(hostname)
                if (isPrivateOrLocalHost(base.host) || isPrivateOrLocalHost(hostname)) return addresses
                return addresses.filterNot { isPrivateOrLocalHost(it.hostAddress.orEmpty()) }
                    .ifEmpty { throw UnknownHostException("$hostname resolves only to a private address") }
            }
        })
        .addNetworkInterceptor { chain ->
            val url = chain.request().url
            if (!addOnUrlAllowed(base, url)) throw IOException("add-on link not allowed: ${url.scheme}://${url.host}")
            chain.proceed(chain.request())
        }
        .build()
}

/** A private, loopback, link-local, multicast or otherwise non-public host: an IP literal in such a range, or a local name. */
fun isPrivateOrLocalHost(raw: String): Boolean {
    val host = raw.trim().trim('[', ']').substringBefore('%').lowercase().trimEnd('.')
    if (host.isEmpty() || host == "localhost" || host.endsWith(".localhost") || host.endsWith(".local") ||
        host.endsWith(".home.arpa") || host.endsWith(".internal")
    ) return true
    val v4 = host.split('.').map { it.toIntOrNull() }
    if (v4.size == 4 && v4.all { it != null && it in 0..255 }) return isPrivateV4(v4.filterNotNull())
    if (':' in host) return isPrivateV6(host)
    return false
}

private fun isPrivateV4(n: List<Int>): Boolean = when (n[0]) {
    0, 10, 127 -> true // this network, private, loopback
    100 -> n[1] in 64..127 // CGNAT shared address space
    169 -> n[1] == 254 // link-local
    172 -> n[1] in 16..31 // private
    192 -> n[1] == 168 || n[1] == 0 || (n[1] == 88 && n[2] == 99) // private, IETF special, 6to4 relay (deprecated)
    198 -> n[1] in 18..19 || (n[1] == 51 && n[2] == 100) // benchmarking, documentation
    203 -> n[1] == 0 && n[2] == 113 // documentation
    else -> n[0] >= 224 // multicast and reserved
}

private fun isPrivateV6(host: String): Boolean {
    // an IPv4 tail (::ffff:192.168.1.1) is judged by the IPv4 rules
    val tail = host.substringAfterLast(':')
    if ('.' in tail) {
        val v4 = tail.split('.').map { it.toIntOrNull() }
        if (v4.size == 4 && v4.all { it != null && it in 0..255 }) return isPrivateV4(v4.filterNotNull())
    }
    val halves = host.split("::")
    if (halves.size > 2) return true
    val head = halves[0].split(':').filter { it.isNotEmpty() }.map { it.toIntOrNull(16) }
    val rest = if (halves.size == 2) halves[1].split(':').filter { it.isNotEmpty() }.map { it.toIntOrNull(16) } else emptyList()
    if (head.any { it == null } || rest.any { it == null }) return true
    val groups = head.filterNotNull() + List((8 - head.size - rest.size).coerceAtLeast(0)) { 0 } + rest.filterNotNull()
    if (groups.size != 8 || groups.any { it !in 0..0xffff }) return true
    val first = groups[0]
    return groups.all { it == 0 } || // unspecified
        (groups.dropLast(1).all { it == 0 } && groups[7] == 1) || // loopback
        first in 0xfe80..0xfebf || // link-local
        first and 0xfe00 == 0xfc00 || // unique local
        first and 0xff00 == 0xff00 || // multicast
        (first == 0x2001 && groups[1] == 0xdb8) || // documentation
        (first == 0x0064 && groups[1] == 0xff9b && groups[2] == 1) // local-use NAT64
}
