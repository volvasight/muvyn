package com.volvasight.muvyn.data.source

import com.volvasight.muvyn.data.HttpCaps
import com.volvasight.muvyn.data.stringCapped

import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.text.Normalizer
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec
import kotlin.math.abs

/** A song in JioSaavn's search results. [artists] are the performers: `more_info.music` is the composer, so a cover has it too. */
data class SaavnResult(
    val title: String,
    val artists: List<String>,
    val album: String,
    val durationSec: Long,
    val has320: Boolean,
    val encryptedUrl: String,
)

/** The song at 320 kbps from JioSaavn's own website endpoint, or null without a sure match. Unofficial; no login, no relay. */
class JioSaavnSource(
    private val client: OkHttpClient,
    private val base: String = "https://www.jiosaavn.com",
    private val now: () -> Long = System::currentTimeMillis,
) {
    suspend fun find(song: Song): ResolvedStream? {
        val url = base.toHttpUrl().newBuilder().addPathSegment("api.php")
            .addQueryParameter("__call", "search.getResults").addQueryParameter("_format", "json").addQueryParameter("_marker", "0")
            .addQueryParameter("api_version", "4").addQueryParameter("ctx", "web6dot0").addQueryParameter("n", "5").addQueryParameter("p", "1")
            .addQueryParameter("q", "${searchTitle(song)} ${song.artist.removeSuffix(" - Topic")}").build()
        val body = client.newCall(request(url.toString()).build()).read { r -> if (r.isSuccessful) r.body!!.stringCapped(HttpCaps.JSON_BYTES, "JioSaavn") else throw IOException("HTTP ${r.code}") }
        val hit = parseSaavnResults(body).firstOrNull { isSameSong(song, it) } ?: return null
        val link = url320(decryptMediaUrl(hit.encryptedUrl)) ?: return null
        // the 320 file's name is worked out, not given: without this a missing one fails the song on every play
        val exists = client.newCall(request(link).header("Range", "bytes=0-0").build()).read { it.code == 200 || it.code == 206 }
        return if (exists) ResolvedStream(link, "audio/mp4", 320, now() + LINK_LIFE_MS, fromSaavn = true) else null
    }

    private fun request(url: String) = Request.Builder().url(url).header("User-Agent", OkHttpDownloader.USER_AGENT)

    private companion object { const val LINK_LIFE_MS = 60 * 60 * 1000L }
}

/** Cancelled with the coroutine, so the time cap holds even while a blocking call would still sit in a DNS lookup. */
suspend fun <T> Call.read(answer: (Response) -> T): T = suspendCancellableCoroutine { waiting ->
    waiting.invokeOnCancellation { cancel() }
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) = waiting.resumeWith(Result.failure(e))
        override fun onResponse(call: Call, response: Response) = response.use { r ->
            waiting.resumeWith(runCatching { answer(r) })
        }
    })
}

fun parseSaavnResults(json: String): List<SaavnResult> {
    val results = JSONObject(json).optJSONArray("results") ?: return emptyList()
    return List(results.length()) { results.getJSONObject(it) }.mapNotNull { r ->
        val info = r.optJSONObject("more_info") ?: return@mapNotNull null
        val map = info.optJSONObject("artistMap")
        SaavnResult(
            title = plainText(r.optString("title")),
            artists = (names(map?.optJSONArray("primary_artists")) + names(map?.optJSONArray("featured_artists"))).map(::plainText),
            album = plainText(info.optString("album")),
            durationSec = info.optString("duration").toLongOrNull() ?: 0,
            has320 = info.optString("320kbps") == "true",
            encryptedUrl = info.optString("encrypted_media_url"),
        )
    }
}

private fun names(list: JSONArray?) = List(list?.length() ?: 0) { list!!.getJSONObject(it).optString("name") }

/** Their text comes with HTML entities: Tum Hi Ho (From &quot;Aashiqui 2&quot;). */
internal fun plainText(s: String): String = s.replace(Regex("<[^>]*>"), "")
    .replace(Regex("&(#x?[0-9a-fA-F]+|[a-zA-Z]+);")) { m ->
        val e = m.groupValues[1]
        when {
            e.startsWith("#x") || e.startsWith("#X") -> e.drop(2).toIntOrNull(16)?.let { String(Character.toChars(it)) }
            e.startsWith("#") -> e.drop(1).toIntOrNull()?.let { String(Character.toChars(it)) }
            else -> NAMED[e]
        } ?: m.value
    }

// ponytail: the few entities their text uses; add a name here if one shows up undecoded
private val NAMED = mapOf("quot" to "\"", "amp" to "&", "lt" to "<", "gt" to ">", "apos" to "'", "nbsp" to "\u00A0")

/** The key is a public constant from their web player. */
fun decryptMediaUrl(encrypted: String): String {
    val cipher = Cipher.getInstance("DES/ECB/PKCS5Padding")
    cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec("38346591".toByteArray(), "DES"))
    return String(cipher.doFinal(Base64.getMimeDecoder().decode(encrypted)))
}

/** The search gives the 96 kbps file; the 320 kbps one sits next to it. Null for a link that doesn't look as expected. */
fun url320(url: String): String? = url.takeIf { it.startsWith("https://") && "_96.mp4" in it }?.replace("_96.mp4", "_320.mp4")

private const val MAX_LENGTH_DIFF_SEC = 3

/**
 * Only a sure match, because a wrong song is worse than a lower bitrate: 320 kbps exists, same title once the extras are
 * gone, a performer in common, length within 3 s, and nothing marks it as another version unless our title says so too.
 */
fun isSameSong(song: Song, r: SaavnResult): Boolean =
    r.has320 && isSameRecording(song, r.title, r.artists, r.album, r.durationSec)

/** The same checks for any service's result; Monochrome uses them too. */
fun isSameRecording(song: Song, title: String, artists: List<String>, album: String, durationSec: Long): Boolean {
    if (song.durationSec <= 0 || abs(song.durationSec - durationSec) > MAX_LENGTH_DIFF_SEC) return false
    val own = cleanTitle(withoutArtist(song.title, artistNames(song.artist) + artists.flatMap(::artistNames)))
    if (own.isEmpty() || own != cleanTitle(title)) return false
    if (artistNames(song.artist).intersect(artists.flatMap(::artistNames).toSet()).isEmpty()) return false
    val ownVersions = VERSION.findAll(plain(song.title)).map { it.value }.toSet()
    return VERSION.findAll(plain("${artists.joinToString(" ")} $album")).all { it.value in ownVersions }
}

/** Another recording or arrangement. A group with one of these words stays in the title, so it never matches the plain song. */
private val VERSION = Regex("\\b(8d|cover|covers|karaoke|tribute|remix|remixes|instrumental|live|acoustic|unplugged|reprise|lofi|nightcore|slowed|reverb|sped|demo|version|edit|mix|techno|ambient|extended|radio|club|dub|piano|orchestra|orchestral|mashup|bootleg|session|sessions)\\b")
/** Words on a group that says nothing about the recording: (feat. X), (with X), (Official Video), - Remastered 2011, (From "Film"). */
private val EXTRA = Regex("\\b(feat|ft|featuring|with|official|lyric|lyrics|audio|video|mv|hd|hq|visuali[sz]er|remaster|remastered|from)\\b")
/** Words in a group that are only about the upload, dropped even next to a version word. */
private val NOISE = Regex("\\b(official|lyric|lyrics|audio|video|music|mv|hd|hq|visuali[sz]er)\\b")
private val GROUP = Regex("[(\\[][^)\\]]*[)\\]]|\\s[-–—|]\\s.*$")
private val TRAILING_FEAT = Regex("\\s(feat\\.?|ft\\.?|featuring)\\s.*$", RegexOption.IGNORE_CASE)
/** Latin accents only: the vowel signs of Hindi and other scripts are marks too, and without them different words look the same. */
private val ACCENTS = Regex("[\u0300-\u036f]+")
private val NOT_WORD = Regex("[^\\p{L}\\p{M}\\p{N}]+")
private val ARTIST_JOINS = Regex(",|&|/|;|\\s(feat\\.?|ft\\.?|featuring|x|vs\\.?|with)\\s", RegexOption.IGNORE_CASE)

/** Lowercase, no accents, words and digits only. */
private fun plain(s: String) = NOT_WORD.replace(ACCENTS.replace(Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD), ""), " ").trim()

fun cleanTitle(title: String): String = plain(
    GROUP.replace(title) { m ->
        val group = plain(m.value)
        when {
            !VERSION.containsMatchIn(group) -> if (EXTRA.containsMatchIn(group)) "" else m.value
            // "(Remix / Lyric Video)": the version stays, the video words go
            else -> " " + NOISE.replace(group, " ")
        }
    }.replace(TRAILING_FEAT, ""),
)

/** "Artist - Song" as many YouTube uploads write it: the song, when the part before the dash names one of [names]. */
private fun withoutArtist(title: String, names: Set<String>): String {
    val head = title.substringBefore(" - ", "")
    return if (head.isNotEmpty() && artistNames(head).intersect(names).isNotEmpty()) title.substringAfter(" - ") else title
}

/** The title to search other services with: no "Artist - " in front, no extras. */
fun searchTitle(song: Song): String = cleanTitle(withoutArtist(song.title, artistNames(song.artist)))

/** Without spaces, so the channel ArijitSinghVEVO is Arijit Singh. */
fun artistNames(artist: String): Set<String> =
    artist.removeSuffix(" - Topic").removeSuffix("VEVO").split(ARTIST_JOINS).map { plain(it).replace(" ", "") }.filter { it.isNotEmpty() }.toSet()
