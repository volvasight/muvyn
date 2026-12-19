package com.volvasight.muvyn.data.source

import com.volvasight.muvyn.data.HttpCaps
import com.volvasight.muvyn.data.stringCapped
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/** A song in a hifi-api instance's search results. [durationSec] is as Tidal gives it. */
data class HifiResult(val id: String, val title: String, val artists: List<String>, val album: String, val durationSec: Long, val playable: Boolean)

/**
 * The song as lossless FLAC from a public hifi-api instance (the Tidal proxy from binimum/hifi-api, MIT; this
 * client is written here from its documented API shape), or null without a sure match. Unofficial and not ours:
 * each instance plays through someone else's Tidal account and can go away any day, so every instance is asked at
 * once, the first sure full copy wins, and one that fails is left alone for a few minutes instead of costing
 * every song a wait. Only a copy the instance calls FULL (never a 30-second preview) and whose first bytes or
 * DASH track really are FLAC is taken.
 *
 * The instances below could not be verified live from the development network on 2026-12-17 (every one closed
 * the connection without answering there, while other hosts answered), so they are included unverified and the
 * failover above is what carries a dead one. tidal.kinoplus.online is left out on purpose: its parent domain
 * had expired and pointed at a domain seller when checked.
 */
class HifiSource(
    client: OkHttpClient,
    private val instances: List<String> = HIFI_INSTANCES,
    private val now: () -> Long = System::currentTimeMillis,
    /** Says how each lookup went, for a log. */
    private val log: (String) -> Unit = {},
    /** Per request, and for the reply to start. */
    private val callTimeoutMs: Long = 6_000,
    /** One instance's whole lookup (search, then the stream); past this it counts as not answering. */
    private val attemptTimeoutMs: Long = 12_000,
) {
    // each instance gets the add-on guard: its answers (and redirects) may not point the phone at the home
    // network or downgrade https to http, see guardedForAddOn
    private val clients = instances.associateWith { base ->
        client.newBuilder().callTimeout(callTimeoutMs, TimeUnit.MILLISECONDS).readTimeout(callTimeoutMs, TimeUnit.MILLISECONDS).build()
            .let { c -> base.toHttpUrlOrNull()?.let { c.guardedForAddOn(it) } ?: c }
    }
    private val downUntil = ConcurrentHashMap<String, Long>()

    /** What was found (or surely not) for a song, so a tap, the lookups ahead and the upgrade check do not each ask again. */
    private class Seen(val at: Long, val stream: ResolvedStream?)
    private val seen = ConcurrentHashMap<String, Seen>()
    private val locks = ConcurrentHashMap<String, Mutex>()
    /** The instances refuse when asked too much at once, so only a few songs look up together. */
    private val gate = Semaphore(3)

    suspend fun find(song: Song): ResolvedStream? {
        recall(song)?.let { return it.stream }
        val up = instances.filter { now() >= (downUntil[it] ?: 0L) }
        if (up.isEmpty()) return null.also { log("${song.id}: every HiFi instance is being left alone, not asked") }
        // the same song asked by several callers at once is looked up once; the others read what it found
        return locks.computeIfAbsent(song.id) { Mutex() }.withLock {
            recall(song)?.let { return@withLock it.stream }
            gate.withPermit { race(song, up) }
        }
    }

    private fun recall(song: Song): Seen? = seen[song.id]?.takeIf {
        it.stream?.let { s -> s.expiresAtMs - LINK_SPARE_MS > now() } ?: (now() - it.at < NOT_FOUND_MS)
    }

    /** Every instance still up is asked at once; the first sure copy wins and the rest are cancelled. */
    private suspend fun race(song: Song, up: List<String>): ResolvedStream? = supervisorScope {
        val winner = CompletableDeferred<ResolvedStream?>()
        var answered = 0
        var failed = 0
        val jobs = up.map { base ->
            async {
                val outcome = try {
                    withTimeoutOrNull(attemptTimeoutMs) { lookup(base, song) }
                        ?: Outcome.Failed.also { rest(base, "too slow") }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    rest(base, e.javaClass.simpleName)
                    Outcome.Failed
                }
                when (outcome) {
                    is Outcome.Found -> winner.complete(outcome.stream)
                    Outcome.NoMatch -> synchronized(this@HifiSource) { answered++ }
                    Outcome.Failed -> synchronized(this@HifiSource) { failed++ }
                }
                if (synchronized(this@HifiSource) { answered + failed } >= up.size) winner.complete(null)
            }
        }
        val found = winner.await()
        jobs.forEach { it.cancel() }
        when {
            found != null -> found.also { seen[song.id] = Seen(now(), it) }
            // surely not there only when every instance that was asked answered; a failure is asked again next time
            failed == 0 && answered > 0 -> null.also {
                seen[song.id] = Seen(now(), null)
                log("${song.id}: no HiFi match, not asked again for a while")
            }
            else -> null.also { log("${song.id}: no HiFi copy this time ($answered answered, $failed failed)") }
        }
    }

    private sealed interface Outcome {
        data class Found(val stream: ResolvedStream) : Outcome
        data object NoMatch : Outcome
        data object Failed : Outcome
    }

    /** One instance left alone for a while after failing, so a dead one stops costing every song its timeout. */
    private fun rest(base: String, why: String) {
        downUntil[base] = now() + DOWN_MS
        log("$base left alone for ${DOWN_MS / 1000} s after $why")
    }

    private suspend fun lookup(base: String, song: Song): Outcome {
        val client = clients.getValue(base)
        val root = base.toHttpUrl()
        val search = root.newBuilder().addPathSegment("search").addPathSegment("")
            .addQueryParameter("s", "${searchTitle(song)} ${song.artist.removeSuffix(" - Topic")}")
            .addQueryParameter("limit", "16").build()
        val body = json(client, search) ?: throw IOException("the search answer isn't JSON")
        val results = parseHifiResults(body)
        val hits = results.filter { it.playable && isSameRecording(song, it.title, it.artists, it.album, it.durationSec) }
        if (hits.isEmpty()) return Outcome.NoMatch.also {
            log("$base: no match for ${song.id} \"${song.title}\" ${song.durationSec}s among ${results.joinToString { "\"${it.title}\" ${it.durationSec}s" }}")
        }
        // every sure match is tried in turn: the first may be a preview or a broken file while the next is the full copy
        var failure: Exception? = null
        for (hit in hits) {
            try {
                stream(client, root, hit, song)?.let { return Outcome.Found(it) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failure = e
                log("${root.host}: candidate ${hit.id} failed (${e.javaClass.simpleName}), trying the next")
            }
        }
        // every candidate failed outright is this instance failing, not a sure no-match to remember
        failure?.let { throw it }
        return Outcome.NoMatch
    }

    /**
     * The hit's stream: hi-res first. A plain FLAC file (the BTS manifest) plays and saves as it is; a DASH
     * manifest is taken through the instance's trackManifests link, so playback and saving use the DASH path
     * add-ons already use. Anything that isn't a full lossless copy is no match on this instance.
     */
    private suspend fun stream(client: OkHttpClient, root: HttpUrl, hit: HifiResult, song: Song): ResolvedStream? {
        val hiRes = track(client, root, hit.id, "HI_RES_LOSSLESS") ?: return null
        return when (hiRes.manifestMimeType) {
            BTS_MIME -> flacFile(client, root, hiRes, hit, song)
            DASH_MIME_TYPE -> dashStream(client, root, hiRes, hit, song)
                // the DASH link couldn't be had or read: the CD copy is usually a plain file
                ?: track(client, root, hit.id, "LOSSLESS")?.takeIf { it.manifestMimeType == BTS_MIME }
                    ?.let { flacFile(client, root, it, hit, song) }
            else -> null.also { log("${root.host}: a manifest of a kind not taken (${hiRes.manifestMimeType})") }
        }
    }

    /** One /track/ answer, or null when it isn't a full lossless copy (a preview, a lossy quality, no answer). */
    private suspend fun track(client: OkHttpClient, root: HttpUrl, id: String, quality: String): HifiTrack? {
        val url = root.newBuilder().addPathSegment("track").addPathSegment("")
            .addQueryParameter("id", id).addQueryParameter("quality", quality).build()
        val body = json(client, url, notFoundIsNoMatch = true) ?: return null
        val t = parseHifiTrack(body) ?: return null
        if (t.assetPresentation != "FULL") return null.also { log("${root.host}: only a ${t.assetPresentation.ifEmpty { "partial" }} copy, not taken") }
        if (t.audioQuality != "LOSSLESS" && t.audioQuality != "HI_RES_LOSSLESS") {
            return null.also { log("${root.host}: the copy is ${t.audioQuality.ifEmpty { "of no quality said" }}, not lossless") }
        }
        return t
    }

    /** The plain FLAC file behind a BTS manifest, checked by its first bytes like Monochrome's. */
    private suspend fun flacFile(client: OkHttpClient, root: HttpUrl, t: HifiTrack, hit: HifiResult, song: Song): ResolvedStream? {
        val manifest = runCatching { JSONObject(String(Base64.getMimeDecoder().decode(t.manifest), Charsets.UTF_8)) }.getOrNull()
            ?: return null.also { log("${root.host}: the file manifest doesn't read") }
        if (!manifest.optString("mimeType").contains("flac", ignoreCase = true) ||
            manifest.optString("encryptionType").let { it.isNotEmpty() && it != "NONE" }
        ) return null.also { log("${root.host}: the file isn't plain FLAC") }
        val url = manifest.optJSONArray("urls")?.optString(0)?.takeIf { it.isNotEmpty() }?.toHttpUrlOrNull()
            ?: return null.also { log("${root.host}: no file link in the manifest") }
        // the link is the instance's word, not the listener's: the same limits as an add-on's links
        if (!addOnUrlAllowed(root, url)) return null.also { log("${root.host}: the file link points somewhere an instance may not") }
        var code = 0
        val total = client.newCall(request(url).header("Range", "bytes=0-3").build()).read { r ->
            code = r.code
            if (code != 206 && code != 200) return@read null
            val head = r.body!!.source().let { if (it.request(4)) it.readUtf8(4) else "" }
            if (head != "fLaC") -1L
            else r.header("Content-Range")?.substringAfter('/')?.toLongOrNull()
                ?: r.body!!.contentLength().takeIf { it > 0 } ?: 0L
        } ?: throw IOException("the file check got answer $code")
        if (total < 0) return null.also { log("${root.host}: the found copy isn't FLAC") }
        val kbps = if (total > 0 && hit.durationSec > 0) (total * 8 / (hit.durationSec * 1000)).toInt() else 0
        // a preview file wearing a full copy's name is far too small for the song's length
        if (total > 0 && kbps < MIN_FLAC_KBPS) return null.also { log("${root.host}: the file is only $kbps kbps over ${hit.durationSec}s, a preview is not taken") }
        return ResolvedStream(
            url.toString(), "audio/flac", kbps, now() + LINK_LIFE_MS,
            fromHifi = true, bitDepth = t.bitDepth, sampleRateHz = t.sampleRateHz,
        ).also { log("${root.host}: FLAC for ${song.id} (${t.bitDepth}-bit/${t.sampleRateHz} Hz, $kbps kbps)") }
    }

    /** The DASH copy: the inline manifest must really be FLAC, then its fetchable link comes from trackManifests. */
    private suspend fun dashStream(client: OkHttpClient, root: HttpUrl, t: HifiTrack, hit: HifiResult, song: Song): ResolvedStream? {
        val xml = runCatching { String(Base64.getMimeDecoder().decode(t.manifest), Charsets.UTF_8) }.getOrNull()
            ?: return null.also { log("${root.host}: the DASH manifest doesn't read") }
        val inline = parseDash(xml, root.toString())
        if (inline == null || !inline.isFlac) return null.also { log("${root.host}: the DASH copy isn't FLAC") }
        val url = root.newBuilder().addPathSegment("trackManifests").addPathSegment("")
            .addQueryParameter("id", hit.id)
            .addQueryParameter("formats", "FLAC_HIRES").addQueryParameter("formats", "FLAC")
            .addQueryParameter("adaptive", "false").addQueryParameter("manifestType", "MPEG_DASH")
            .addQueryParameter("uriScheme", "HTTPS").addQueryParameter("usage", "PLAYBACK").build()
        val body = json(client, url, notFoundIsNoMatch = true) ?: return null
        val link = parseHifiManifestLink(body) ?: return null.also { log("${root.host}: no DASH link, or only a preview") }
        val mpd = link.toHttpUrlOrNull() ?: return null
        if (!addOnUrlAllowed(root, mpd)) return null.also { log("${root.host}: the DASH link points somewhere an instance may not") }
        val track = client.newCall(request(mpd).build()).read { r ->
            if (r.code >= 500) throw IOException("HTTP ${r.code}")
            if (r.isSuccessful) parseDash(r.body!!.stringCapped(HttpCaps.LIST_BYTES, "the DASH playlist"), mpd.toString()) else null
        } ?: return null.also { log("${root.host}: a DASH playlist this can't read") }
        if (!track.isFlac) return null.also { log("${root.host}: the DASH copy is ${track.codecs}, not FLAC") }
        return ResolvedStream(
            mpd.toString(), DASH_MIME, (track.bandwidth / 1000).toInt(), now() + LINK_LIFE_MS,
            fromHifi = true, bitDepth = t.bitDepth, sampleRateHz = t.sampleRateHz,
        ).also { log("${root.host}: DASH FLAC for ${song.id} (${t.bitDepth}-bit/${t.sampleRateHz} Hz)") }
    }

    /**
     * Null for an answer that isn't a JSON object, and for a 404 when [notFoundIsNoMatch] (this instance simply
     * hasn't the track, or is too old for the endpoint). Any other error code is a failure of the instance.
     */
    private suspend fun json(client: OkHttpClient, url: HttpUrl, notFoundIsNoMatch: Boolean = false): String? =
        client.newCall(request(url).build()).read { r ->
            when {
                r.isSuccessful -> r.body!!.stringCapped(HttpCaps.JSON_BYTES, "the HiFi instance")
                    .takeIf { runCatching { JSONObject(it) }.isSuccess }
                r.code == 404 && notFoundIsNoMatch -> null
                else -> throw IOException("HTTP ${r.code}")
            }
        }

    private fun request(url: HttpUrl) = Request.Builder().url(url).header("User-Agent", addOnUserAgent())

    companion object {
        /** The public instances asked, in no winning order: they race, and the first sure copy plays. */
        val HIFI_INSTANCES = listOf(
            "https://tidal-api.binimum.org",
            "https://hund.qqdl.site",
            "https://katze.qqdl.site",
            "https://maus.qqdl.site",
            "https://vogel.qqdl.site",
            "https://wolf.qqdl.site",
            "https://triton.squid.wtf",
        )
        private const val BTS_MIME = "application/vnd.tidal.bts"
        private const val DASH_MIME_TYPE = "application/dash+xml"
        private const val LINK_LIFE_MS = 30 * 60 * 1000L
        private const val DOWN_MS = 5 * 60 * 1000L
        private const val NOT_FOUND_MS = 10 * 60 * 1000L
        /** A found link is used again until this long before it expires. */
        private const val LINK_SPARE_MS = 5 * 60 * 1000L
        /** Below this over the song's whole length, a "FLAC" file is a preview or not the song. */
        private const val MIN_FLAC_KBPS = 200
    }
}

fun parseHifiResults(json: String): List<HifiResult> {
    val items = runCatching { JSONObject(json).optJSONObject("data")?.optJSONArray("items") }.getOrNull() ?: return emptyList()
    return List(items.length()) { items.optJSONObject(it) }.filterNotNull().mapNotNull { t ->
        val id = t.opt("id")?.toString()?.takeIf { it.isNotEmpty() && it != "null" } ?: return@mapNotNull null
        val artists = t.optJSONArray("artists")?.let { a ->
            List(a.length()) { a.optJSONObject(it)?.optString("name").orEmpty() }.filter { it.isNotEmpty() }
        }?.takeIf { it.isNotEmpty() }
            ?: listOfNotNull(t.optJSONObject("artist")?.optString("name")?.takeIf { it.isNotEmpty() })
        val tags = t.optJSONObject("mediaMetadata")?.optJSONArray("tags")
            ?.let { a -> List(a.length()) { a.optString(it) } }.orEmpty()
        val quality = t.optString("audioQuality")
        HifiResult(
            id = id,
            title = t.optString("title"),
            artists = artists,
            album = t.optJSONObject("album")?.optString("title").orEmpty(),
            durationSec = t.optLong("duration"),
            playable = t.optBoolean("allowStreaming", true) && t.optBoolean("streamReady", true) &&
                (quality.isEmpty() || quality == "LOSSLESS" || quality == "HI_RES_LOSSLESS" || tags.any { it.contains("LOSSLESS") }),
        )
    }
}

/** One /track/ answer's data: how much of the song it is, its quality, and the manifest naming the file. */
data class HifiTrack(
    val assetPresentation: String, val audioQuality: String, val manifestMimeType: String,
    val manifest: String, val bitDepth: Int, val sampleRateHz: Int,
)

fun parseHifiTrack(json: String): HifiTrack? {
    val d = runCatching { JSONObject(json).optJSONObject("data") }.getOrNull() ?: return null
    val manifest = d.optString("manifest").takeIf { it.isNotEmpty() } ?: return null
    return HifiTrack(
        assetPresentation = d.optString("assetPresentation"),
        audioQuality = d.optString("audioQuality"),
        manifestMimeType = d.optString("manifestMimeType"),
        manifest = manifest,
        bitDepth = d.optInt("bitDepth"),
        sampleRateHz = d.optInt("sampleRate"),
    )
}

/** The fetchable DASH link from a trackManifests answer, only for a full copy in a FLAC format. */
fun parseHifiManifestLink(json: String): String? {
    val root = runCatching { JSONObject(json) }.getOrNull() ?: return null
    val attributes = root.optJSONObject("data")?.optJSONObject("data")?.optJSONObject("attributes")
        ?: root.optJSONObject("data")?.optJSONObject("attributes")
        ?: return null
    if (attributes.optString("trackPresentation") != "FULL") return null
    val formats = attributes.optJSONArray("formats")?.let { a -> List(a.length()) { a.optString(it) } }.orEmpty()
    if (formats.none { it == "FLAC" || it == "FLAC_HIRES" }) return null
    return attributes.optString("uri").takeIf { it.isNotEmpty() }
}
