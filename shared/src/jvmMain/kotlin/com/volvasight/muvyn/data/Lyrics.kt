package com.volvasight.muvyn.data

import com.volvasight.muvyn.data.source.Song
import com.volvasight.muvyn.data.source.isLocal
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.ResponseBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import kotlin.math.abs

/** One word as it is sung; [text] keeps the space after it, if any, so the words join back into the line. */
data class LyricWord(val startMs: Long, val endMs: Long, val text: String)

/** A line and when it starts; [words] has each word's timing when the lyrics site knows it, else empty. */
data class LyricLine(val atMs: Long, val text: String, val words: List<LyricWord> = emptyList())

sealed interface Lyrics {
    /** Lines with the time each is sung, so the one being sung can be shown. */
    data class Timed(val lines: List<LyricLine>, val from: String = LRCLIB) : Lyrics
    /** Lines without times; [from] names the source, as on [Timed], so the page can say where they came from. */
    data class Plain(val lines: List<String>, val from: String = LRCLIB) : Lyrics

    companion object {
        const val LRCLIB = "LRCLIB"
        const val BETTER_LYRICS = "BetterLyrics"
        const val LRC_RED = "lrc.red"
        const val UNISON = "Unison"
        const val PORTATO = "QQ Music"
        const val SIMPMUSIC = "SimpMusic"
        const val NETEASE = "NetEase"
        const val DEEZER = "Deezer"
        const val KUGOU = "KuGou"
        const val LASTWAVE = "Lastwave"
        const val LYRICS_PLUS = "LyricsPlus"
        const val YOUTUBE_MUSIC = "YouTube Music"
        /** The video's own captions, asked only when every lyrics source has nothing (a small channel's upload). */
        const val YOUTUBE_CAPTIONS = "YouTube captions"
        /** Lyrics written into the file itself; only for files on this phone, never asked online. */
        const val EMBEDDED = "Embedded"
        /**
         * Every source, best first, asked in tiers (see [LyricsSource.fromSources]): the top tier first, the next only
         * when no tier so far has timed lyrics, so a song is not broadcast to every site at once. Within what was asked,
         * YouTube Music's timed lyrics win (made for that exact upload), then word-timed beats line-timed, then the
         * earlier wins. LRCLIB is asked only when the rest have no timed lyrics.
         */
        val SOURCES = listOf(YOUTUBE_MUSIC, KUGOU, BETTER_LYRICS, LRC_RED, PORTATO, SIMPMUSIC, NETEASE, DEEZER, LYRICS_PLUS, LASTWAVE, UNISON, LRCLIB, YOUTUBE_CAPTIONS)
    }
}

/** How a source's lyrics are timed, for grouping them in the Lyrics source sheet. */
enum class LyricsKind { WORD, LINE, PLAIN }

/**
 * Lyrics text carried inside a music file: timed when it is LRC ("[01:23.45] words", as many
 * taggers write into USLT/LYRICS), else plain lines. Null when there is nothing worth showing.
 */
fun embeddedLyrics(text: String): Lyrics? {
    val clean = text.replace("\u0000", "").trim()
    if (clean.isEmpty()) return null
    val timed = LyricsSource.parseLrc(clean)
    if (timed.isNotEmpty()) return Lyrics.Timed(timed, Lyrics.EMBEDDED)
    val lines = clean.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.take(500).toList()
    return lines.takeIf { it.isNotEmpty() }?.let { Lyrics.Plain(it, Lyrics.EMBEDDED) }
}

fun Lyrics.kind(): LyricsKind = when {
    this is Lyrics.Timed && lines.any { it.words.isNotEmpty() } -> LyricsKind.WORD
    this is Lyrics.Timed -> LyricsKind.LINE
    else -> LyricsKind.PLAIN
}

/**
 * Lyrics from the sites in [Lyrics.SOURCES], asked in tiers rather than all at once: YouTube Music and KuGou first,
 * then the other word-timed sites a few at a time, each tier only when the ones before it had no timed lyrics, and
 * LRCLIB (lrclib.net, timed by line) only if none of them has timed lyrics. A word-timed answer beats a line-timed
 * one, then the earlier in [Lyrics.SOURCES] wins.
 * All free, no account; a site that is asked gets the song's title, artist and length. [off] names the sources the
 * listener turned off. A file on this phone ("local:" id) is never asked about online: only the lyrics
 * embedded in the file itself are read, on the phone.
 * Null means no source has lyrics for the song; an exception means LRCLIB couldn't be asked (offline, busy).
 */
class LyricsSource(
    private val client: OkHttpClient,
    /** YouTube Music's song search, to find the original of a slowed or sped-up upload. */
    private val findSongs: suspend (String) -> List<Song> = { emptyList() },
    /** Clock seam for tests: when a remembered miss may be asked again. */
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val off: () -> Set<String> = { emptySet() },
    /** Prioritise word sync: tiers keep being asked until a word-timed answer wins over a line-timed one. */
    private val wordSync: () -> Boolean = { true },
    /** Lyrics embedded in a local file, read on the phone; null when the file carries none. */
    private val embedded: suspend (Song) -> Lyrics? = { null },
    /** The caption track of the song's own video, the last fallback; null when it has none. */
    private val captions: suspend (Song) -> com.volvasight.muvyn.data.source.CaptionTrack? = { null },
) {
    // ponytail: kept for this run of the app only; a disk copy would make lyrics work offline.
    // Found lyrics are kept; a miss (null) only for [MISS_TTL_MS], so reopening lyrics or replaying
    // the song a little later asks again instead of remembering one bad moment for the whole run.
    private val known = HashMap<String, Pair<Lyrics?, Long>>()

    /** The remembered answer for [key], or null when there is none or a miss has aged out. Pair so a remembered miss counts. */
    private fun remembered(map: HashMap<String, Pair<Lyrics?, Long>>, key: String): Pair<Boolean, Lyrics?> {
        val hit = synchronized(map) { map[key] } ?: return false to null
        return if (hit.first != null || nowMs() - hit.second < MISS_TTL_MS) true to hit.first else false to null
    }

    private fun remember(map: HashMap<String, Pair<Lyrics?, Long>>, key: String, found: Lyrics?) {
        synchronized(map) { map[key] = found to nowMs() }
    }
    /** A word-timed source that hasn't answered in 4 seconds is a miss, so a dead site can't hold the lyrics up. */
    private val quick = client.newBuilder().callTimeout(4, java.util.concurrent.TimeUnit.SECONDS).build()

    /** Tier races run here so a decisive answer can return without waiting out a slow
     *  tier-mate's blocking call; abandoned calls end at their 4-second cap, discarded. */
    private val raceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** The sources the listener has not turned off, in priority order. */
    fun enabledSources(): List<String> = off().let { skip -> Lyrics.SOURCES.filter { it !in skip } }

    /** The name a lyrics site has filed the song under, not YouTube's upload title and channel name. */
    private fun named(song: Song) = song.copy(title = videoTitleForLyrics(song.title, song.artist), artist = artistForLyrics(song.artist))

    /**
     * The names to look the song up by: the channel's first, then its core name without the label it
     * trails ("KALA Music" is filed as "KALA"), then the artist written in the title, if any.
     */
    private fun namings(song: Song): List<Song> {
        val first = named(song)
        return listOfNotNull(
            first,
            coreArtist(song.artist)?.let { first.copy(artist = it) },
            artistInVideoTitle(song.title, song.artist)?.let { (t, a) -> song.copy(title = t, artist = a) },
        ).distinctBy { it.title.lowercase() to it.artist.lowercase() }
    }

    /**
     * The original of a slowed or sped-up upload, found in YouTube Music's songs: same title, an artist in common, not
     * itself another tempo. Null when none is sure to be it.
     */
    private suspend fun originalOf(song: Song): Song? {
        val n = namings(song).last()
        val title = withoutTempo(n.title).ifBlank { return null }
        val ours = words(n.artist)
        return try { findSongs("${n.artist} $title") } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { return null }
            .firstOrNull { r -> r.id != song.id && !changedTempo(r) && nearlySameTitle(videoTitleForLyrics(r.title, r.artist), title) && words(r.artist).any { it in ours } }
    }

    /**
     * Each naming in turn until one has lyrics: YouTube Music and the other sources together, then LRCLIB when they have
     * nothing timed. A slowed or sped-up upload gets its original's words, untimed, since the timing would not line up.
     */
    private suspend fun lookUp(song: Song, skip: Set<String>, early: (Lyrics) -> Unit = {}): Lyrics? {
        if (changedTempo(song)) return originalOf(song)?.let { lookUp(it, skip) }?.untimed()
        var untimed: Lyrics? = null
        for ((i, named) in namings(song).withIndex()) {
            // YouTube Music is asked by the video id, which the second naming doesn't change
            val sourced = fromSources(named, if (i == 0) skip else skip + Lyrics.YOUTUBE_MUSIC, early)
            if (sourced is Lyrics.Timed && (sourced.kind() == LyricsKind.WORD || !wordSync())) return sourced
            untimed = untimed ?: sourced
            // LRCLIB is asked even with line-timed lyrics in hand when word sync is prioritised:
            // its lyricsfile may carry word times the earlier tiers didn't have
            val lrc = if (Lyrics.LRCLIB in skip) null else try { lrclib(named) } catch (e: IOException) { if (untimed == null) throw e else null }
            if (lrc is Lyrics.Timed && (untimed !is Lyrics.Timed || lrc.kind() == LyricsKind.WORD)) return lrc
            untimed = untimed ?: lrc
            if (untimed != null) return untimed
        }
        // no lyrics site has this upload (a small channel's music video): the video's own captions
        // are the words as sung on this exact recording, auto-generated ones included and labelled so
        if (Lyrics.YOUTUBE_CAPTIONS !in skip) captionsLyrics(song)?.let { return it }
        return null
    }

    /** The video's captions as timed lines, or null when it has none worth showing. */
    private suspend fun captionsLyrics(song: Song): Lyrics? = runCatching {
        if (!VIDEO_ID.matches(song.id)) return null
        val track = captions(song) ?: return null
        val body = fetch(track.url, System.currentTimeMillis() + 6_000) ?: return null
        captionLines(body, track.format).takeIf { it.isNotEmpty() }
            ?.let { Lyrics.Timed(it, if (track.autoGenerated) Lyrics.YOUTUBE_CAPTIONS + " (auto)" else Lyrics.YOUTUBE_CAPTIONS) }
    }.getOrNull()

    private val bySource = HashMap<String, Pair<Lyrics?, Long>>()

    /**
     * What one source has for [song]: null when it has nothing or couldn't be asked. Kept for this run of the app. Feeds the
     * Lyrics source sheet and a source the listener picked.
     */
    suspend fun from(song: Song, source: String): Lyrics? {
        if (song.isLocal) return if (source == Lyrics.EMBEDDED) embedded(song) else null // a file on this phone is not broadcast to lyrics sites
        val key = song.id + "/" + source
        remembered(bySource, key).let { (hit, found) -> if (hit) return found }
        val found = try {
            withContext(Dispatchers.IO) {
                if (changedTempo(song)) originalOf(song)?.let { from(it, source) }?.untimed()
                else if (source == Lyrics.YOUTUBE_CAPTIONS) captionsLyrics(song)?.cleaned() else namings(song).firstNotNullOfOrNull { named -> if (source == Lyrics.LRCLIB) lrclib(named) else asking[source]?.invoke(named) }?.cleaned()
            }
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { return null }
        remember(bySource, key, found)
        return found
    }

    /**
     * [pick] is the source the listener chose for this song: used when it has lyrics, else the best one is.
     * [early] is called the moment lyrics first exist — plain, then line-timed, then word-timed as
     * better answers land — so the page shows words satset instead of "looking…" while word-sync
     * priority keeps asking later tiers (Kyra: the song was already playing, lyrics still searching,
     * where they used to appear at once). The return value is still the best answer overall.
     */
    suspend fun get(song: Song, pick: String? = null, early: (Lyrics) -> Unit = {}): Lyrics? {
        // a file on this phone is not broadcast to lyrics sites; its own embedded lyrics are the one source
        if (song.isLocal) return embedded(song)
        val skip = off()
        if (pick != null && pick !in skip) from(song, pick)?.let { return it }
        val key = song.id + skip.sorted() + wordSync()
        remembered(known, key).let { (hit, found) -> if (hit) return found }
        var shown = 0
        val show: (Lyrics) -> Unit = { found ->
            val rank = when (found.kind()) { LyricsKind.PLAIN -> 1; LyricsKind.LINE -> 2; LyricsKind.WORD -> 3 }
            if (rank > shown) { shown = rank; early(found.cleaned()) }
        }
        // a failure throws and is not remembered at all; a miss is remembered only briefly (see [remembered])
        val found = withContext(Dispatchers.IO) { lookUp(song, skip, show)?.cleaned() }
        remember(known, key, found)
        return found
    }

    /** Every source but LRCLIB (which waits for the rest), in priority order. */
    private val asking: Map<String, (Song) -> Lyrics?> = linkedMapOf(
        Lyrics.YOUTUBE_MUSIC to ::youTubeMusic, Lyrics.KUGOU to ::kugou, Lyrics.BETTER_LYRICS to ::wordTimed, Lyrics.LRC_RED to ::lrcRed, Lyrics.PORTATO to ::portato,
        Lyrics.SIMPMUSIC to ::simpMusic, Lyrics.NETEASE to ::netease, Lyrics.DEEZER to ::deezer, Lyrics.LYRICS_PLUS to ::lyricsPlus, Lyrics.LASTWAVE to ::lastwave, Lyrics.UNISON to ::unison,
    )

    /**
     * The tiers, best sources first, in [Lyrics.SOURCES] order: the two that most often have this listener's songs,
     * then the remaining word-timed sites a few at a time. LRCLIB is not here; [lookUp] asks it last, as before.
     */
    private val tiers = listOf(
        listOf(Lyrics.YOUTUBE_MUSIC, Lyrics.KUGOU),
        listOf(Lyrics.BETTER_LYRICS, Lyrics.LRC_RED, Lyrics.PORTATO),
        listOf(Lyrics.SIMPMUSIC, Lyrics.NETEASE, Lyrics.DEEZER),
        listOf(Lyrics.LYRICS_PLUS, Lyrics.LASTWAVE, Lyrics.UNISON),
    )

    /**
     * One tier at a time (together within a tier, each capped at about 4 seconds), stopping at the first tier with
     * timed lyrics: synced lyrics stay preferred exactly as when all were asked at once, and the usual case — the top
     * tier has the song — no longer waits for the slowest of ten sites. The trade-off: a line-timed answer in an early
     * tier now wins over a word-timed one a later tier might have had, and a song only a late tier knows takes the
     * tiers before it first (a few seconds each at worst, when a site hangs until its cap).
     * Plain lyrics (only YouTube Music gives them here) are kept while the later tiers are asked for timed ones.
     */
    private suspend fun fromSources(song: Song, skip: Set<String>, early: (Lyrics) -> Unit = {}): Lyrics? {
        var plain: Lyrics? = null
        val all = ArrayList<Lyrics>()
        for (tier in tiers) {
            val asked = tier.filter { it !in skip }
            if (asked.isEmpty()) continue
            // race the tier: answers are read as they land, not when the slowest lands.
            // The first lyrics show at once via [early]; a word-timed answer (or any timed
            // answer without word-sync priority) ends the asking there and then, tier-mates
            // still in flight abandoned to their 4-second cap.
            val landed = Channel<Lyrics?>(asked.size)
            val jobs = asked.map { name -> raceScope.launch { landed.send(runCatching { asking.getValue(name)(song) }.getOrNull()) } }
            var decisive: Lyrics? = null
            for (n in asked.indices) {
                landed.receive()?.let { all += it }
                val best = bestOf(all)
                if (best != null) {
                    early(best)
                    if (best is Lyrics.Timed && (best.kind() == LyricsKind.WORD || !wordSync())) { decisive = best; break }
                }
            }
            if (decisive != null) { jobs.forEach { it.cancel() }; return decisive }
            plain = plain ?: bestOf(all)
        }
        return bestOf(all) ?: plain
    }

    /**
     * With word sync prioritised, word-timed beats everything (earlier in [Lyrics.SOURCES] first);
     * without it, YouTube Music's timed lyrics first, then word-timed, then line-timed, then plain.
     */
    private fun bestOf(answers: List<Lyrics>): Lyrics? {
        val ordered = answers.sortedBy { a -> Lyrics.SOURCES.indexOf((a as? Lyrics.Timed)?.from).takeIf { it >= 0 } ?: Lyrics.SOURCES.size }
        val word = ordered.firstOrNull { it.kind() == LyricsKind.WORD }
        val youtube = ordered.firstOrNull { it is Lyrics.Timed && it.from == Lyrics.YOUTUBE_MUSIC }
        return if (wordSync()) word ?: youtube ?: ordered.firstOrNull { it is Lyrics.Timed } ?: ordered.firstOrNull()
        else youtube ?: word ?: ordered.firstOrNull { it is Lyrics.Timed } ?: ordered.firstOrNull()
    }

    /** Time left of a source's 4 seconds, so a source that needs two or three requests still answers in 4 s in all. */
    private fun fetch(url: String, endAtMs: Long, post: String? = null, headers: Map<String, String> = emptyMap()): String? {
        val left = endAtMs - System.currentTimeMillis()
        if (left <= 0) return null
        val req = Request.Builder().url(url).header("User-Agent", UA).apply {
            headers.forEach { (k, v) -> header(k, v) }
            if (post != null) post(post.toRequestBody("application/json".toMediaType()))
        }.build()
        return quick.newBuilder().callTimeout(left, java.util.concurrent.TimeUnit.MILLISECONDS).build().newCall(req).execute().use {
            if (it.code == 401 || it.code == 403) throw IOException("refused ${it.code}")
            if (!it.isSuccessful) null else it.body.readCapped()
        }
    }

    /**
     * YouTube Music's own lyrics (from LyricFind), asked by the song's video id the way its apps ask, so a cover, DJ
     * version or re-upload gets the words made for it. Timed lines come from the Android app's answer; without them,
     * the web player's plain text. Unofficial: any error or timeout is a miss.
     */
    private fun youTubeMusic(song: Song): Lyrics? = runCatching {
        if (!VIDEO_ID.matches(song.id)) return null
        val end = System.currentTimeMillis() + 4_000
        val next = fetch("$YTM/next?prettyPrint=false", end, ytmBody(YTM_WEB, "videoId", song.id)) ?: return null
        val page = YTM_LYRICS_PAGE.find(next)?.groupValues?.get(1) ?: return null
        fetch("$YTM/browse?prettyPrint=false", end, ytmBody(YTM_ANDROID, "browseId", page), mapOf("User-Agent" to YTM_ANDROID_UA))
            ?.let(::youTubeTimed)
            // timing that runs past the end is for another cut of the song (the music video): the words still fit
            ?.let { return if (song.durationSec > 0 && it.last().atMs > song.durationSec * 1000) Lyrics.Plain(it.map(LyricLine::text), Lyrics.YOUTUBE_MUSIC) else Lyrics.Timed(it, Lyrics.YOUTUBE_MUSIC) }
        youTubePlain(fetch("$YTM/browse?prettyPrint=false", end, ytmBody(YTM_WEB, "browseId", page)) ?: return null)?.let { Lyrics.Plain(it, Lyrics.YOUTUBE_MUSIC) }
    }.getOrNull()

    /**
     * SimpMusic Lyrics (listener-contributed): asked by the song's YouTube video id, so there is no guessing which song
     * it is. Several entries can exist for one video; the one nearest in length counts, and only within 3 seconds.
     * Songs that are not from YouTube (this phone, JioSaavn) have no video id and are not asked.
     */
    private fun simpMusic(song: Song): Lyrics? = runCatching {
        if (!VIDEO_ID.matches(song.id)) return null
        val body = fetch("https://api-lyrics.simpmusic.org/v1/${song.id}", System.currentTimeMillis() + 4_000, headers = mapOf("User-Agent" to "SimpMusicLyrics/1.0", "Accept" to "application/json")) ?: return null
        val json = JSONObject(body)
        if (json.optString("type") != "success") return null
        simpMusicLines(json.optJSONArray("data") ?: return null, song.durationSec)?.let { Lyrics.Timed(it, Lyrics.SIMPMUSIC) }
    }.getOrNull()

    /**
     * NetEase Cloud Music's word-timed lyrics (yrc). Unofficial, no account: a free-text search, then the lyric of the
     * hit that is this recording ([neteaseId]). Any error or timeout is a miss.
     */
    private fun netease(song: Song): Lyrics? = runCatching {
        val end = System.currentTimeMillis() + 4_000
        val search = "https://music.163.com/api/search/get".toHttpUrl().newBuilder().addQueryParameter("s", "${song.title} ${song.artist}")
            .addQueryParameter("type", "1").addQueryParameter("limit", "25").build()
        val hits = JSONObject(fetch(search.toString(), end) ?: return null).optJSONObject("result")?.optJSONArray("songs") ?: return null
        val id = neteaseId(hits, song.title, song.artist, song.durationSec) ?: return null
        val body = fetch("https://music.163.com/api/song/lyric?id=$id&lv=1&yv=1&tv=-1", end) ?: return null
        parseYrc(JSONObject(body).optJSONObject("yrc")?.optString("lyric").orEmpty()).takeIf { it.isNotEmpty() }?.let { Lyrics.Timed(it, Lyrics.NETEASE) }
    }.getOrNull()

    // Deezer's guest pass: handed out without an account, good for about 6 minutes; kept until 30 s before it ends.
    private var deezerPass: Pair<String, Long>? = null

    @Synchronized private fun deezerJwt(end: Long): String? {
        deezerPass?.takeIf { System.currentTimeMillis() < it.second - 30_000 }?.let { return it.first }
        val jwt = JSONObject(fetch("https://auth.deezer.com/login/anonymous?jo=p&rto=c", end) ?: return null).optString("jwt").ifEmpty { return null }
        val exp = JSONObject(String(java.util.Base64.getUrlDecoder().decode(jwt.split('.')[1]))).optLong("exp") * 1000
        deezerPass = jwt to exp
        return jwt
    }

    /**
     * Deezer's word-timed lyrics. Unofficial: its public search finds the song ([deezerId]), its own lyrics interface
     * answers with a guest pass. A refused or stale pass is forgotten so the next song logs in again; any error is a miss.
     */
    private fun deezer(song: Song): Lyrics? = runCatching {
        val end = System.currentTimeMillis() + 4_000
        val search = "https://api.deezer.com/search".toHttpUrl().newBuilder().addQueryParameter("q", "${song.title} ${song.artist}").addQueryParameter("limit", "10").build()
        val hits = JSONObject(fetch(search.toString(), end) ?: return null).optJSONArray("data") ?: return null
        val id = deezerId(hits, song.title, song.artist, song.durationSec) ?: return null
        val query = JSONObject().put("query", "query { track(trackId: \"$id\") { lyrics { synchronizedWordByWordLines { start end words { start end word } } } } }").toString()
        val answer = try {
            fetch("https://pipe.deezer.com/api", end, query, mapOf("Authorization" to "Bearer ${deezerJwt(end) ?: return null}"))
        } catch (e: IOException) { deezerPass = null; throw e }
        val json = JSONObject(answer ?: return null)
        if (json.has("errors")) { deezerPass = null; return null }
        val lines = json.optJSONObject("data")?.optJSONObject("track")?.optJSONObject("lyrics")?.optJSONArray("synchronizedWordByWordLines") ?: return null
        deezerLines(lines, song.durationSec).takeIf { it.isNotEmpty() }?.let { Lyrics.Timed(it, Lyrics.DEEZER) }
    }.getOrNull()

    /** QQ Music's karaoke lyrics through BetterLyrics' Portato endpoint: a big catalogue, timed word by word. */
    private fun portato(song: Song): Lyrics? = runCatching {
        val url = "https://lyrics-api.boidu.dev/qq/getLyrics".toHttpUrl().newBuilder()
            .addQueryParameter("s", song.title).addQueryParameter("a", song.artist).addQueryParameter("d", song.durationSec.toString()).build()
        val raw = quick.newCall(Request.Builder().url(url).header("User-Agent", UA).build()).execute().use {
            if (!it.isSuccessful) return null
            JSONObject(it.body.readCapped()).optString("lyrics")
        }
        parseQrc(raw).takeIf { it.isNotEmpty() }?.let { Lyrics.Timed(it, Lyrics.PORTATO) }
    }.getOrNull()

    /**
     * LyricsPlus: a free aggregator (Apple/QQ/Spotify syllable timings), no key. Its answer counts
     * only when [sameRecording] agrees it is this song; credit lines are dropped in [lyricsPlusLines].
     * Fragile upstream, so a mirror is tried when the first host doesn't answer.
     */
    private fun lyricsPlus(song: Song): Lyrics? = runCatching {
        val end = System.currentTimeMillis() + 4_000
        for (host in LYRICS_PLUS_HOSTS) {
            val url = "https://$host/v1/lyrics/get".toHttpUrl().newBuilder().addQueryParameter("title", song.title)
                .addQueryParameter("artist", song.artist).apply { if (song.durationSec > 0) addQueryParameter("duration", song.durationSec.toString()) }.build()
            val body = try { fetch(url.toString(), end) } catch (_: IOException) { null } ?: continue
            val json = JSONObject(body)
            val meta = json.optJSONObject("metadata")
            val total = meta?.optString("totalDuration")?.let { clock(it)?.div(1000.0) }
            if (meta != null && !sameRecording(meta.optString("title"), meta.optString("artist"), total, song.title, song.artist, song.durationSec)) return null
            val lines = lyricsPlusLines(json.optJSONArray("lyrics") ?: return null, json.optString("type"))
            if (lines.isNotEmpty()) return Lyrics.Timed(lines, Lyrics.LYRICS_PLUS)
        }
        null
    }.getOrNull()

    /**
     * Lastwave Lyrics (clashgram.org): free, open source, word or line timed. Its answer is its best guess, so it counts
     * only when [sameRecording] agrees it is this song. A 404 is a miss; it never asks other sites itself.
     */
    private fun lastwave(song: Song): Lyrics? = runCatching {
        val url = "https://clashgram.org/v1/lyrics".toHttpUrl().newBuilder().addQueryParameter("title", song.title)
            .addQueryParameter("artist", song.artist).apply { if (song.durationSec > 0) addQueryParameter("duration", song.durationSec.toString()) }.build()
        val json = JSONObject(fetch(url.toString(), System.currentTimeMillis() + 4_000) ?: return null)
        val sec = json.optLong("durationMs").takeIf { it > 0 }?.div(1000.0)
        if (!sameRecording(json.optString("title"), json.optString("artist"), sec, song.title, song.artist, song.durationSec)) return null
        lastwaveLines(json.optJSONArray("lines") ?: return null).takeIf { it.isNotEmpty() }?.let { Lyrics.Timed(it, Lyrics.LASTWAVE) }
    }.getOrNull()

    /** Unison is listener-contributed: it answers with TTML (word timed), LRC (line timed) or plain text, which is left to LRCLIB. */
    private fun unison(song: Song): Lyrics? = runCatching {
        val url = "https://unison.boidu.dev/lyrics".toHttpUrl().newBuilder()
            .addQueryParameter("song", song.title).addQueryParameter("artist", song.artist).addQueryParameter("duration", song.durationSec.toString()).build()
        val data = quick.newCall(Request.Builder().url(url).header("User-Agent", UA).build()).execute().use {
            if (!it.isSuccessful) return null
            JSONObject(it.body.readCapped()).takeIf { o -> o.optBoolean("success") }?.optJSONObject("data") ?: return null
        }
        unisonLines(data.optString("lyrics"), data.optString("format"), data.optString("syncType"))?.let { Lyrics.Timed(it, Lyrics.UNISON) }
    }.getOrNull()

    /**
     * KuGou's karaoke lyrics (word by word, "KRC"), with its line-timed file as the fallback. KuGou's lyric search is
     * by "Artist - Title"; when that finds nothing, its song search gives the file hashes of this song, and the lyric
     * search is asked by hash. Only lyrics of the same title, an artist sharing a word and a length within 5 s count, and
     * lyrics whose own title names another edition (live, remix…) are passed over. Unofficial. Follows Prism's way of asking.
     */
    private fun kugou(song: Song): Lyrics? = runCatching {
        val end = System.currentTimeMillis() + 5_000
        fun url(base: String, vararg q: Pair<String, String>) =
            base.toHttpUrl().newBuilder().apply { q.forEach { (k, v) -> addQueryParameter(k, v) } }.build().toString()
        fun search(keyword: String, hash: String = ""): JSONArray? =
            fetch(url("https://lyrics.kugou.com/search", "ver" to "1", "man" to "yes", "client" to "pc", "keyword" to keyword,
                "duration" to (song.durationSec * 1000).toString(), "hash" to hash), end)
                ?.let { JSONObject(it).optJSONArray("candidates") }?.takeIf { it.length() > 0 }
        fun hashes() = fetch(url("https://songsearch.kugou.com/song_search_v2", "keyword" to "${song.artist} ${song.title}", "page" to "1", "pagesize" to "10", "platform" to "WebFilter"), end)
            ?.let { JSONObject(it).optJSONObject("data")?.optJSONArray("lists") }?.let { kugouHashes(it, song.title, song.artist, song.durationSec) }.orEmpty()
        val candidates = search("${song.artist} - ${song.title}") ?: hashes().firstNotNullOfOrNull { search("", it) } ?: return null
        for (hit in kugouPick(candidates, song.title, song.artist, song.durationSec)) {
            fun download(fmt: String) = fetch(url("https://lyrics.kugou.com/download", "fmt" to fmt, "charset" to "utf8", "client" to "pc", "ver" to "1",
                "id" to hit.getString("id"), "accesskey" to hit.getString("accesskey")), end)?.let { JSONObject(it).optString("content") }
            val karaoke = download("krc")?.let(::decodeKrc)
            val text = karaoke ?: download("lrc")?.let { String(java.util.Base64.getMimeDecoder().decode(it), Charsets.UTF_8) } ?: continue
            if (otherEdition(text, song.title)) continue
            val lines = (if (karaoke != null) parseKrc(text) else kugouLines(text)) ?: continue
            return Lyrics.Timed(lines, Lyrics.KUGOU)
        }
        null
    }.getOrNull()

    /** lrc.red's search is free text, so a hit counts only when [bestHit] is sure it is this recording. */
    private fun lrcRed(song: Song): Lyrics? = runCatching {
        val url = "https://lrc.red/search.json".toHttpUrl().newBuilder().addQueryParameter("q", "${song.title} ${song.artist}").build()
        val hits = quick.newCall(Request.Builder().url(url).header("User-Agent", UA).build()).execute().use {
            if (!it.isSuccessful) return null
            JSONObject(it.body.readCapped()).optJSONArray("hits") ?: return null
        }
        val isrc = bestHit(hits, song.title, song.artist, song.durationSec) ?: return null
        quick.newCall(Request.Builder().url("https://lrc.red/s/$isrc.ttml").header("User-Agent", UA).build()).execute().use {
            if (!it.isSuccessful) return null
            parseTtml(it.body.readCapped()).takeIf { l -> l.isNotEmpty() }?.let { l -> Lyrics.Timed(l, Lyrics.LRC_RED) }
        }
    }.getOrNull()

    /**
     * BetterLyrics only answers for songs someone has looked up before (others need a key it doesn't hand out),
     * so any no, error or timeout just means: ask LRCLIB.
     */
    private fun wordTimed(song: Song): Lyrics? = runCatching {
        val url = "https://lyrics-api.boidu.dev/getLyrics".toHttpUrl().newBuilder()
            .addQueryParameter("s", song.title).addQueryParameter("a", song.artist).addQueryParameter("d", song.durationSec.toString()).build()
        quick.newCall(Request.Builder().url(url).header("User-Agent", UA).build()).execute().use {
            if (!it.isSuccessful) return null
            parseTtml(JSONObject(it.body.readCapped()).optString("ttml")).takeIf { l -> l.isNotEmpty() }?.let { l -> Lyrics.Timed(l, Lyrics.BETTER_LYRICS) }
        }
    }.getOrNull()

    /** The site is often briefly "busy" (503): three tries, a second or two apart, before giving up. */
    private suspend fun <T> tries(block: () -> T): T {
        repeat(2) { n ->
            try { return block() } catch (e: IOException) { Log.w("Lyrics", "try ${n + 1} failed: ${e.message}"); delay(1_000L * (n + 1)) }
        }
        return block()
    }

    /** An exact record marked instrumental is the answer (no lyrics); only a missing record or an empty one goes on to the fuzzy search. */
    private suspend fun lrclib(song: Song): Lyrics? {
        val record = tries { exact(song) }
        if (record?.optBoolean("instrumental") == true) return null
        return record?.let(::fromEntry) ?: tries { closest(song) } ?: titleOnly(song)
    }

    /**
     * The last try on LRCLIB, for a song the artist's spelling kept hidden (a channel called "Nella Kharisma Music"):
     * a search by title alone, accepted only for the same title, within 3 s of the length, by an artist that shares a word with ours.
     */
    private fun titleOnly(song: Song): Lyrics? = runCatching {
        if (song.durationSec <= 0) return null
        val url = BASE.toHttpUrl().newBuilder().addPathSegments("api/search").addQueryParameter("track_name", song.title).build()
        pickSameTitle(JSONArray(call(url.toString()) ?: return null), song.title, song.artist, song.durationSec)
    }.getOrNull()

    private fun exact(song: Song): JSONObject? {
        if (song.durationSec <= 0) return null // length unknown (radio): the search below answers instead
        val url = BASE.toHttpUrl().newBuilder().addPathSegments("api/get")
            .addQueryParameter("track_name", song.title).addQueryParameter("artist_name", song.artist)
            .addQueryParameter("duration", song.durationSec.toString()).build()
        val body = call(url.toString()) ?: return null
        return JSONObject(body)
    }

    /** The search finds songs whose title or artist is written a bit differently; the length keeps it honest. */
    private fun closest(song: Song): Lyrics? {
        val url = BASE.toHttpUrl().newBuilder().addPathSegments("api/search")
            .addQueryParameter("track_name", song.title).addQueryParameter("artist_name", song.artist).build()
        val body = call(url.toString()) ?: return null
        return pickClosest(JSONArray(body), song.durationSec, song.title, song.artist)
    }

    private fun call(url: String): String? =
        client.newCall(Request.Builder().url(url).header("User-Agent", UA).build()).execute().use {
            if (it.code == 404) return null
            if (!it.isSuccessful) throw IOException("lyrics site said ${it.code}")
            it.body.readCapped()
        }

    companion object {
        private const val BASE = "https://lrclib.net/"
        /** LyricsPlus hosts, best first; the mirror is only asked when the first doesn't answer. */
        private val LYRICS_PLUS_HOSTS = listOf("lyricsplus.binimum.org", "lyricsplus.prjktla.workers.dev")
        /** How long a "no lyrics" answer is trusted before the sites are asked again. */
        internal const val MISS_TTL_MS = 120_000L
        /** Most lines an LRC file may contribute; a real song is a few hundred. */
        internal const val MAX_LRC_LINES = 2_000
        /**
         * LRCLIB's lyricsfile (YAML): "- text: …" lines with start_ms/end_ms and a words list of
         * "- text: 'word '" with start_ms (a word ends where the next starts, the last at the line's
         * end). Single-quoted scalars double their quotes; plain and double-quoted ones are read too.
         * Broken entries are skipped, never fatal, and at most [MAX_LRC_LINES] lines are taken.
         */
        fun parseLyricsFile(yaml: String): List<LyricLine> {
            fun scalar(raw: String): String {
                val v = raw.trim()
                return when {
                    v.length >= 2 && v.first() == '\'' && v.last() == '\'' -> v.substring(1, v.length - 1).replace("''", "'")
                    v.length >= 2 && v.first() == '"' && v.last() == '"' -> v.substring(1, v.length - 1)
                        .replace("\\n", "\n").replace("\\t", "\t").replace("\\\"", "\"").replace("\\\\", "\\")
                    else -> v
                }
            }
            val lines = ArrayList<LyricLine>()
            var text: String? = null; var start = 0L; var end = 0L
            var words = ArrayList<Pair<String, Long>>()
            var inWords = false
            fun flush() {
                val t = text?.trim().orEmpty()
                if (t.isNotEmpty() && lines.size < MAX_LRC_LINES) {
                    val ws = words.mapIndexed { n, (w, at) ->
                        LyricWord(at, maxOf(at, words.getOrNull(n + 1)?.second ?: end.takeIf { it > at } ?: (at + 500)), w)
                    }.filter { it.text.isNotEmpty() && it.startMs >= 0 }
                    lines += LyricLine(minOf(start, ws.firstOrNull()?.startMs ?: start), t, ws)
                }
                text = null; start = 0; end = 0; words = ArrayList(); inWords = false
            }
            var inLines = false
            for (raw in yaml.lineSequence()) {
                val line = raw.trimEnd()
                if (line == "lines:") { inLines = true; continue }
                if (!inLines) continue
                val trimmed = line.trim()
                when {
                    trimmed.startsWith("- text:") && !line.startsWith("  -") -> { flush(); text = scalar(trimmed.removePrefix("- text:")) }
                    trimmed.startsWith("- text:") -> { inWords = true; words += scalar(trimmed.removePrefix("- text:")) to -1L }
                    trimmed == "words:" -> inWords = true
                    trimmed.startsWith("start_ms:") -> {
                        val v = trimmed.removePrefix("start_ms:").trim().toLongOrNull() ?: continue
                        if (inWords && words.isNotEmpty() && words.last().second < 0) words[words.lastIndex] = words.last().first to v else start = v
                    }
                    trimmed.startsWith("end_ms:") -> { if (!inWords) end = trimmed.removePrefix("end_ms:").trim().toLongOrNull() ?: 0 }
                }
            }
            flush()
            return lines.sortedBy { it.atMs }
        }

        /**
         * LyricsPlus syllables: each entry is a syllable ("time", "duration", "text", "isLineEnding");
         * a line ends at the entry flagged so. Line-typed answers give whole lines. Credit lines
         * ("Lyrics by …", "Composed by: …") the aggregator leaves in are dropped.
         */
        fun lyricsPlusLines(entries: JSONArray, type: String): List<LyricLine> {
            val credit = Regex("""^(lyrics|composed|written|produced|arranged|music|words)\b.*[:：]""", RegexOption.IGNORE_CASE)
            val out = ArrayList<LyricLine>()
            var words = ArrayList<LyricWord>()
            fun flush() {
                val text = words.joinToString("") { it.text }.trim()
                if (text.isNotEmpty() && !credit.containsMatchIn(text) && out.size < MAX_LRC_LINES)
                    out += LyricLine(words.first().startMs, text, if (type.equals("syllable", true)) words.toList() else emptyList())
                words = ArrayList()
            }
            for (i in 0 until entries.length()) {
                val e = entries.optJSONObject(i) ?: continue
                val singer = e.optJSONObject("element")?.optString("singer").orEmpty()
                if (singer.contains("bg", true)) continue
                val at = e.optLong("time", -1); if (at < 0) continue
                val text = e.optString("text"); if (text.isEmpty()) continue
                words += LyricWord(at, at + e.optLong("duration").coerceAtLeast(0), text)
                if (!type.equals("syllable", true) || e.optInt("isLineEnding") == 1) flush()
            }
            flush()
            return out.sortedBy { it.atMs }
        }

        /**
         * QQ Music's karaoke format, inside an XML wrapper: "[lineStartMs,lengthMs]word (startMs,lengthMs)word (...)".
         * Each word keeps the space after it. Credit lines ("Composed by：…") and the title line are dropped. If the
         * entry has plain "[mm:ss.xx]" lines instead, those are used, timed by line.
         */
        fun parseQrc(raw: String): List<LyricLine> {
            // the lyrics may hold bare quote marks ("stay with me"), so the text runs to the tag's end, not the first quote
            val body = Regex("""LyricContent="(.*?)"\s*/>""", RegexOption.DOT_MATCHES_ALL).find(raw)?.groupValues?.get(1)?.let(::unescapeXml) ?: raw
            val lines = body.lines().mapNotNull { src ->
                val m = Regex("""^\[(\d+),(\d+)](.*)$""").find(src.trim()) ?: return@mapNotNull null
                val words = Regex("""([^()]*)\((\d+),(\d+)\)""").findAll(m.groupValues[3]).map { w ->
                    val at = w.groupValues[2].toLong()
                    LyricWord(at, at + w.groupValues[3].toLong(), w.groupValues[1])
                }.filter { it.text.isNotEmpty() }.toList()
                val text = words.joinToString("") { it.text }.trim()
                if (text.isEmpty() || "：" in text || (m.groupValues[1] == "0" && " - " in text)) null
                else LyricLine(minOf(m.groupValues[1].toLong(), words.first().startMs), text, words)
            }.sortedBy { it.atMs }
            return lines.ifEmpty { parseLrc(body) }
        }

        private fun unescapeXml(s: String) = decodeEntities(s)

        /**
         * Lastwave's lines: "start", "end", "text", and "words" ("end" may be missing: then it ends where
         * the next word starts). Its entries come in two shapes: some words keep the space after them,
         * others are bare whole words or syllables with no spaces at all — joined as they arrive, the
         * bare shape read as one long word in every style (Kyra's "ITCOULDALLBEYOURSIFYOU"). So each
         * word is matched back into the line's own text in order and takes the whitespace that follows
         * it there: whole words gain their space, syllables ("Perja"+"la"+"nan") stay joined until the
         * line's space. A word that doesn't spell the line (censored, other punctuation) keeps its own
         * text, and the next word that does match lends it the space the line has before that word.
         * Background singing ("isBg") is left out, as from the other sources.
         */
        fun lastwaveLines(lines: JSONArray): List<LyricLine> = (0 until lines.length()).map { lines.getJSONObject(it) }
            .filter { !it.optBoolean("isBg") && it.optString("text").isNotBlank() }.map { l ->
                val text = l.optString("text").trim()
                val ws = l.optJSONArray("words")?.let { a -> (0 until a.length()).map { a.getJSONObject(it) } }.orEmpty().filter { it.optString("text").isNotBlank() }
                val lineEnd = l.optLong("end", l.optLong("start"))
                val texts = ArrayList<String>(ws.size)
                var cursor = 0
                for (w in ws) {
                    val raw = w.optString("text")
                    val core = raw.trim()
                    val found = text.indexOf(core, cursor)
                    if (found < 0) {
                        texts += raw
                    } else {
                        // skipped line text holding a space (a censored word before this one)
                        // means the word before it ended there, space and all
                        if (found > cursor && text.substring(cursor, found).any { it.isWhitespace() } &&
                            texts.isNotEmpty() && !texts.last().endsWith(' ')
                        ) texts[texts.lastIndex] = texts.last() + " "
                        val after = found + core.length
                        val space = text.substring(after).takeWhile { it.isWhitespace() }
                        texts += core + space
                        cursor = after + space.length
                    }
                }
                val words = ws.mapIndexed { n, w ->
                    val at = w.optLong("start")
                    LyricWord(at, maxOf(at, w.optLong("end", ws.getOrNull(n + 1)?.optLong("start") ?: lineEnd)), texts[n])
                }
                LyricLine(minOf(l.optLong("start"), words.firstOrNull()?.startMs ?: Long.MAX_VALUE), text, words)
            }.sortedBy { it.atMs }

        /**
         * A caption track's lines: TTML through [parseTtml], WebVTT/SRT by their cue timings. Caption
         * furniture ("[Music]", "(applause)", speaker names in caps) is dropped, and a rolling
         * auto-caption that repeats the line before it is shown once.
         */
        fun captionLines(body: String, format: String): List<LyricLine> {
            val raw = if (format.equals("ttml", true)) parseTtml(body) else parseCues(body)
            val out = ArrayList<LyricLine>()
            for (line in raw) {
                val text = line.text.replace(Regex("""^\[[^\]]*\]\s*|^\([^)]*\)\s*"""), "").trim()
                if (text.isEmpty() || text.startsWith("[") && text.endsWith("]")) continue
                if (out.lastOrNull()?.text.equals(text, ignoreCase = true)) continue
                out += LyricLine(line.atMs, text)
            }
            return out
        }

        /** WebVTT/SRT cues: "00:01:02.345 --> 00:01:05.000" (SRT with commas) and the words under it. */
        fun parseCues(body: String): List<LyricLine> {
            val cue = Regex("""(?:(\d+):)?(\d{1,2}):(\d{2})[.,](\d{1,3})\s*-->""")
            val lines = body.lines()
            val out = ArrayList<LyricLine>()
            var i = 0
            while (i < lines.size) {
                val m = cue.find(lines[i])
                if (m == null) { i++; continue }
                val at = ((m.groupValues[1].toLongOrNull() ?: 0) * 3600 + m.groupValues[2].toLong() * 60 +
                    m.groupValues[3].toLong()) * 1000 + m.groupValues[4].padEnd(3, '0').toLong()
                val text = StringBuilder()
                i++
                while (i < lines.size && lines[i].isNotBlank() && cue.find(lines[i]) == null) {
                    val clean = unescape(lines[i].replace(Regex("<[^>]+>"), "")).trim()
                    if (clean.isNotEmpty() && !clean.all { it.isDigit() }) {
                        if (text.isNotEmpty()) text.append(' ')
                        text.append(clean)
                    }
                    i++
                }
                if (text.isNotEmpty()) out += LyricLine(at, text.toString())
            }
            return out.sortedBy { it.atMs }
        }

        /** The timed lines of a Unison entry, or null when it is empty or plain text. */
        fun unisonLines(text: String, format: String, syncType: String): List<LyricLine>? {
            if (text.isBlank() || syncType.equals("plain", true)) return null
            return (if (format.equals("ttml", true)) parseTtml(text) else parseLrc(text)).takeIf { it.isNotEmpty() }
        }

        /** Says who is asking, so a lyrics site's owner can reach us instead of blocking us. */
        private val UA get() = "MUVYN/" + AppVersion.name + " (+https://github.com/volvasight/muvyn)"

        /**
         * The ISRC (recording code) of the hit that is this recording, or null if none is sure to be. A miss just means
         * the next source is asked; the wrong words in time with the right song are worse, so every test must pass:
         * same title outside its brackets, same words naming another version (live, remix…), a shared artist, and a
         * length within 3 seconds.
         */
        fun bestHit(hits: JSONArray, title: String, artist: String, durationSec: Long): String? {
            return (0 until hits.length()).map { hits.getJSONObject(it) }.filter { h ->
                val name = h.optString("title").ifEmpty { return@filter false }
                Regex("[A-Z]{2}[A-Z0-9]{3}\\d{7}").matches(h.optString("isrc")) &&
                    sameRecording(name, h.optString("artist"), h.optDouble("duration").takeIf { h.has("duration") }, title, artist, durationSec)
            }.minByOrNull { if (it.has("duration")) abs(it.optDouble("duration") - durationSec) else 0.0 }?.getString("isrc")
        }

        /** The one test every lyrics source's hit must pass: same title outside its brackets, same version words, a shared artist, length within 3 seconds. */
        fun sameRecording(hitTitle: String, hitArtists: String, hitSec: Double?, title: String, artist: String, durationSec: Long): Boolean {
            val artists = artistsOf(artist)
            return coreOf(hitTitle) == coreOf(title) && versionOf(hitTitle) == versionOf(title) &&
                (artists.isEmpty() || artistsOf(hitArtists).any { it in artists }) &&
                (hitSec == null || durationSec <= 0 || abs(hitSec - durationSec) <= 3)
        }

        /** The id of the NetEase search hit that is this recording (nearest in length), or null. Hits give "name", "artists", "duration" in ms. */
        fun neteaseId(hits: JSONArray, title: String, artist: String, durationSec: Long): Long? =
            (0 until hits.length()).map { hits.getJSONObject(it) }.filter { h ->
                val names = h.optJSONArray("artists")?.let { a -> (0 until a.length()).joinToString(",") { a.getJSONObject(it).optString("name") } }.orEmpty()
                sameRecording(h.optString("name"), names, h.optDouble("duration").takeIf { h.has("duration") }?.div(1000), title, artist, durationSec)
            }.minByOrNull { abs(it.optDouble("duration") / 1000 - durationSec) }?.optLong("id")?.takeIf { it > 0 }

        /** The id of the Deezer search hit that is this recording (nearest in length), or null. Hits give "title", "title_short", "artist.name", "duration" in seconds. */
        fun deezerId(hits: JSONArray, title: String, artist: String, durationSec: Long): Long? =
            (0 until hits.length()).map { hits.getJSONObject(it) }.filter { h ->
                val by = h.optJSONObject("artist")?.optString("name").orEmpty()
                val sec = h.optDouble("duration").takeIf { h.has("duration") }
                sameRecording(h.optString("title"), by, sec, title, artist, durationSec) || sameRecording(h.optString("title_short"), by, sec, title, artist, durationSec)
            }.minByOrNull { abs(it.optDouble("duration") - durationSec) }?.optLong("id")?.takeIf { it > 0 }

        private val VIDEO_ID = Regex("[A-Za-z0-9_-]{11}")

        private const val YTM = "https://music.youtube.com/youtubei/v1"
        /** The lyrics tab's page id in a "next" answer. */
        private val YTM_LYRICS_PAGE = Regex("\"browseId\":\"(MPLY[^\"]+)\"")
        private const val YTM_WEB = """{"clientName":"WEB_REMIX","clientVersion":"1.20241127.01.00","hl":"en"}"""
        private const val YTM_ANDROID = """{"clientName":"ANDROID_MUSIC","clientVersion":"7.27.52","androidSdkVersion":34,"hl":"en"}"""
        private const val YTM_ANDROID_UA = "com.google.android.apps.youtube.music/7.27.52 (Linux; U; Android 14) gzip"
        private fun ytmBody(client: String, key: String, value: String) =
            JSONObject().put("context", JSONObject().put("client", JSONObject(client))).put(key, value).toString()

        /** The first value under [key] anywhere in [o]. */
        private fun findKey(o: Any?, key: String): Any? = when (o) {
            is JSONObject -> if (o.has(key)) o.get(key) else o.keys().asSequence().firstNotNullOfOrNull { findKey(o.get(it), key) }
            is JSONArray -> (0 until o.length()).firstNotNullOfOrNull { findKey(o.get(it), key) }
            else -> null
        }

        /** The timed lines of YouTube Music's Android lyrics answer, or null when it has none. */
        fun youTubeTimed(json: String): List<LyricLine>? {
            val data = findKey(JSONObject(json), "timedLyricsData") as? JSONArray ?: return null
            return (0 until data.length()).map { data.getJSONObject(it) }.mapNotNull { l ->
                val at = l.optJSONObject("cueRange")?.optString("startTimeMilliseconds")?.toLongOrNull() ?: return@mapNotNull null
                LyricLine(at, l.optString("lyricLine"))
            }.takeIf { it.isNotEmpty() }
        }

        /** The words of YouTube Music's web lyrics page, without the "Source:" line, or null. */
        fun youTubePlain(json: String): List<String>? {
            val shelf = findKey(JSONObject(json), "musicDescriptionShelfRenderer") as? JSONObject ?: return null
            val text = shelf.optJSONObject("description")?.optJSONArray("runs")?.let { r -> (0 until r.length()).joinToString("") { r.getJSONObject(it).optString("text") } }
            return text?.lines()?.takeIf { l -> l.any { it.isNotBlank() } }
        }

        /** A slowed, sped-up or nightcore upload: the same words at another tempo. */
        fun changedTempo(song: Song) = TEMPO.containsMatchIn("${song.title} ${song.artist}")
        private val TEMPO = Regex("""\b(slowed|sped\s*up|speed\s*up|nightcore)\b""", RegexOption.IGNORE_CASE)
        /** The title without its tempo words: "Cinderella (Slowed + Reverb)" is "Cinderella". */
        fun withoutTempo(title: String) = title
            .replace(Regex("""\s*[(\[][^)\]]*\b(slowed|sped|speed|nightcore)\b[^)\]]*[)\]]""", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("""\s*[-–|]?\s*\b(slowed|sped\s*up|speed\s*up|nightcore)\b(\s*(\+|and|&)\s*reverb)?""", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("""\s+"""), " ").trim().trimEnd('-', '–', '|').trim()

        fun Lyrics.untimed(): Lyrics = if (this is Lyrics.Timed) Lyrics.Plain(lines.map { it.text }, from) else this

        /** The word-timed lines of the SimpMusic entry nearest in length (within 3 s), or null when it has none. */
        fun simpMusicLines(entries: JSONArray, durationSec: Long): List<LyricLine>? =
            (0 until entries.length()).map { entries.getJSONObject(it) }
                .filter { durationSec <= 0 || !it.has("durationSeconds") || abs(it.optDouble("durationSeconds") - durationSec) <= 3 }
                .sortedBy { abs(it.optDouble("durationSeconds") - durationSec) }
                .firstNotNullOfOrNull { e -> parseRichSync(e.optString("richSyncLyrics")).takeIf { it.isNotEmpty() } }

        /**
         * SimpMusic's word format, one line each: "[00:27.39] <00:27.39>I <00:27.54>been <00:27.74>tryna <00:28.07>call".
         * A word ends where the next begins (the last, at the next line). Tags like {agent:v1} and {bg} are left out.
         */
        fun parseRichSync(raw: String): List<LyricLine> {
            val timed = raw.lines().mapNotNull { src ->
                val m = Regex("""^\[(\d+):(\d+(?:\.\d+)?)]\s*(.*)$""").find(src.trim()) ?: return@mapNotNull null
                val line = m.groupValues[1].toLong() * 60_000 + (m.groupValues[2].toDouble() * 1000).toLong()
                val words = ArrayList<Pair<Long, String>>()
                Regex("""<(\d+):(\d+(?:\.\d+)?)>([^<]*)""").findAll(m.groupValues[3].replace(Regex("""\{[^}]*}"""), "")).forEach { w ->
                    val text = w.groupValues[3]
                    // some entries give a space as its own blank tag between two words: it belongs to the word before it
                    if (text.isBlank()) { words.lastOrNull()?.let { (at, t) -> if (!t.endsWith(" ")) words[words.lastIndex] = at to "$t " } }
                    else words += (w.groupValues[1].toLong() * 60_000 + (w.groupValues[2].toDouble() * 1000).toLong()) to text
                }
                if (words.isEmpty()) null else line to words
            }.sortedBy { it.first }
            return timed.mapIndexed { i, (line, words) ->
                val ends = words.drop(1).map { it.first } + (timed.getOrNull(i + 1)?.first ?: (words.last().first + 1_000))
                val ws = words.mapIndexed { n, (at, text) -> LyricWord(at, maxOf(at, ends[n]), text) }
                LyricLine(minOf(line, ws.first().startMs), ws.joinToString("") { it.text }.trim(), ws)
            }
        }

        /**
         * NetEase's word format, one line each: "[lineStartMs,lengthMs](wordStartMs,wordLengthMs,0)word (..." Credit lines
         * at the top ("作词 : …", "Lyrics by: …") are dropped; lines that are not in this format (metadata) are skipped.
         */
        fun parseYrc(raw: String): List<LyricLine> {
            val lines = raw.lines().mapNotNull { src ->
                val m = Regex("""^\[(\d+),(\d+)](.*)$""").find(src.trim()) ?: return@mapNotNull null
                val words = Regex("""\((\d+),(\d+),\d+\)([^()]*)""").findAll(m.groupValues[3]).map { w ->
                    val at = w.groupValues[1].toLong()
                    LyricWord(at, at + w.groupValues[2].toLong(), w.groupValues[3])
                }.filter { it.text.isNotBlank() }.toList()
                val text = words.joinToString("") { it.text }.trim()
                if (text.isEmpty()) null else LyricLine(minOf(m.groupValues[1].toLong(), words.first().startMs), text, words)
            }.sortedBy { it.atMs }
            val credits = lines.takeWhile { ":" in it.text || "：" in it.text }.size
            return lines.drop(credits)
        }

        /** Deezer's lines of bare words: the words keep their timing and get their spaces back. A song whose lyrics run well past its length is another version, so it is dropped. */
        fun deezerLines(lines: JSONArray, durationSec: Long): List<LyricLine> {
            val out = (0 until lines.length()).mapNotNull { i ->
                val ws = lines.getJSONObject(i).optJSONArray("words") ?: return@mapNotNull null
                val raw = (0 until ws.length()).map { ws.getJSONObject(it) }.filter { it.optString("word").isNotBlank() }
                if (raw.isEmpty()) return@mapNotNull null
                val words = raw.mapIndexed { n, w ->
                    val text = w.optString("word").trim()
                    LyricWord(w.optLong("start"), w.optLong("end"), if (n < raw.size - 1 && spaceBetween(text, raw[n + 1].optString("word").trim())) "$text " else text)
                }
                LyricLine(words.first().startMs, words.joinToString("") { it.text }, words)
            }.sortedBy { it.atMs }
            val last = out.maxOfOrNull { l -> l.words.maxOf { it.endMs } } ?: return emptyList()
            return if (durationSec > 0 && last > durationSec * 1000 + 3_000) emptyList() else out
        }

        private val NO_SPACE_SCRIPTS = setOf(Character.UnicodeScript.HAN, Character.UnicodeScript.HIRAGANA, Character.UnicodeScript.KATAKANA, Character.UnicodeScript.THAI)

        /** A space between two bare words, except before closing punctuation and between letters of scripts written without spaces. */
        fun spaceBetween(prev: String, next: String): Boolean {
            if (prev.isEmpty() || next.isEmpty()) return false
            if (next.first() in ",.!?;:)]}…%。，！？、；：）」』") return false
            if (prev.last() in "([{「『") return false
            return !(Character.UnicodeScript.of(prev.last().code) in NO_SPACE_SCRIPTS && Character.UnicodeScript.of(next.first().code) in NO_SPACE_SCRIPTS)
        }

        private val BRACKETED = Regex("""[(\[][^)\]]*[)\]]""")
        private val VERSION_WORDS = setOf("live", "remix", "remixed", "mix", "acoustic", "unplugged", "instrumental", "karaoke", "cappella",
            "acapella", "demo", "edit", "version", "cover", "sped", "slowed", "reverb", "nightcore", "lofi", "orchestral", "extended")

        /** Lower case, accents off, only letters and digits. */
        private fun plain(v: String) = java.text.Normalizer.normalize(v, java.text.Normalizer.Form.NFD).replace(Regex("""\p{Mn}+"""), "")
            .lowercase().map { if (it.isLetterOrDigit()) it else ' ' }.joinToString("").replace(Regex("""\s+"""), " ").trim()

        /** "Song (Live) - 2011 Remaster" gives "song". */
        private fun coreOf(t: String) = plain(t.replace(BRACKETED, " ").substringBefore(" - ")).ifEmpty { plain(t) }
        private fun versionOf(t: String) = plain(BRACKETED.findAll(t).joinToString(" ") { it.value } + " " + t.substringAfter(" - ", ""))
            .split(' ').filter { it in VERSION_WORDS }.toSet()
        private fun artistsOf(a: String) = a.split(Regex("""\s*(?:,|&|;|/|\s+and\s+|\s+x\s+|\s+with\s+|\s+feat\.?\s+|\s+ft\.?\s+)\s*""", RegexOption.IGNORE_CASE))
            // a channel's trailing label is not part of the artist: "KALA Music" and "KALA" are one artist
            .map { plain(it).removeSuffix(" music").removeSuffix(" records").removeSuffix(" record").removeSuffix(" official").removeSuffix(" topic").trim() }
            .filter { it.isNotEmpty() }.toSet()

        /**
         * The search hit nearest in length (within 5 s) whose title is ours, spelled a little differently at most: "Satru"
         * must not take "Satru 2" just because the music video is as long as that one. A length of 0
         * means unknown (a live station names the song, not its length): then the artist must share
         * a word with ours instead, so a same-titled song by someone else is not taken.
         */
        fun pickClosest(results: JSONArray, durationSec: Long, title: String, artist: String = ""): Lyrics? =
            (0 until results.length()).map { results.getJSONObject(it) }
                .filter {
                    nearlySameTitle(titleForLyrics(it.optString("trackName")), title) &&
                        if (durationSec > 0) abs(it.optDouble("duration", 0.0) - durationSec) <= 5
                        else words(artist).any { w -> w in words(it.optString("artistName")) }
                }
                .sortedWith(compareByDescending<JSONObject> { it.optBoolean("hasWordSync") }.thenByDescending { !it.isNull("syncedLyrics") })
                .firstNotNullOfOrNull { fromEntry(it)?.takeUnless(::isJunk) }

        /** Untimed text that is one line said over and over (6+ lines, 90%+ the same) is a bad upload; only trusted for an exact match. */
        private fun isJunk(l: Lyrics): Boolean {
            val lines = (l as? Lyrics.Plain)?.lines?.map { it.trim().lowercase() } ?: return false
            return lines.size >= 6 && lines.groupingBy { it }.eachCount().values.max() >= lines.size * 0.9
        }

        fun fromEntry(o: JSONObject): Lyrics? {
            if (o.optBoolean("instrumental")) return null
            // LRCLIB's lyricsfile carries word times when hasWordSync says so; it beats the line-timed LRC
            if (!o.isNull("lyricsfile")) parseLyricsFile(o.optString("lyricsfile")).takeIf { l -> l.any { it.words.isNotEmpty() } }
                ?.let { return Lyrics.Timed(it) }
            val synced = if (o.isNull("syncedLyrics")) "" else o.optString("syncedLyrics")
            parseLrc(synced).takeIf { it.isNotEmpty() }?.let { return Lyrics.Timed(it) }
            val plain = if (o.isNull("plainLyrics")) "" else o.optString("plainLyrics")
            return plain.lineSequence().take(MAX_LRC_LINES).map { it.trim() }.filter { it.isNotEmpty() }.toList().takeIf { it.isNotEmpty() }?.let { Lyrics.Plain(it) }
        }

        /**
         * Apple Music's lyrics format (TTML): a <p> per line with its start, and inside it a <span> per word (or per
         * syllable: spans with no space between are one word, "good" + "bye"). Background singing is left out.
         */
        fun parseTtml(ttml: String): List<LyricLine> {
            val body = ttml.substringAfter("<body", "").ifEmpty { return emptyList() }
                .replace(Regex("""<span[^>]*ttm:role="x-(bg|translation|roman)[^"]*"[^>]*>(?:\s*<span[^>]*>[^<]*</span>)*[^<]*</span>"""), "")
            return Regex("""<p\b([^>]*)>(.*?)</p>""", RegexOption.DOT_MATCHES_ALL).findAll(body).mapNotNull { p ->
                val at = attr(p.groupValues[1], "begin")?.let(::clock) ?: return@mapNotNull null
                val inner = p.groupValues[2]
                val words = Regex("""<span\b([^>]*)>([^<]*)</span>(\s*)""").findAll(inner).mapNotNull { s ->
                    val start = attr(s.groupValues[1], "begin")?.let(::clock) ?: return@mapNotNull null
                    val end = attr(s.groupValues[1], "end")?.let(::clock) ?: start
                    LyricWord(start, end, unescape(s.groupValues[2]) + if (s.groupValues[3].isNotEmpty()) " " else "")
                }.toList()
                val text = (if (words.isNotEmpty()) words.joinToString("") { it.text } else unescape(inner.replace(Regex("<[^>]+>"), ""))).trim()
                if (text.isEmpty()) null else LyricLine(at, text, words)
            }.sortedBy { it.atMs }.toList()
        }

        private fun attr(attrs: String, name: String) = Regex("""\b$name="([^"]*)"""").find(attrs)?.groupValues?.get(1)

        /** "1:02.345", "62.345" or "1:01:02.3" to milliseconds. */
        fun clock(t: String): Long? = runCatching {
            t.split(':').fold(0.0) { acc, part -> acc * 60 + part.toDouble() }.times(1000).toLong()
        }.getOrNull()

        private fun unescape(s: String) = decodeEntities(s)

        private fun words(s: String) = s.lowercase().split(Regex("""[^\p{L}\p{N}]+""")).filter { it.length >= 3 }.toSet()

        /** From a title-only search: the same title, a length within 3 s, and an artist sharing a word with [artist]. */
        fun pickSameTitle(results: JSONArray, title: String, artist: String, durationSec: Long): Lyrics? {
            val ours = words(artist)
            return (0 until results.length()).map { results.getJSONObject(it) }
                .filter { it.optString("trackName").trim().equals(title.trim(), true) && abs(it.optDouble("duration", 0.0) - durationSec) <= 3 &&
                    words(it.optString("artistName")).any { w -> w in ours } }
                .sortedWith(compareByDescending<JSONObject> { it.optBoolean("hasWordSync") }.thenByDescending { !it.isNull("syncedLyrics") })
                .firstNotNullOfOrNull { fromEntry(it)?.takeUnless(::isJunk) }
        }

        private val BRACKETS = Regex("""[(（].*?[)）]""")

        /** Same title after cleaning, allowing two typos, but the numbers must match ("Satru" is not "Satru 2"). */
        internal fun nearlySameTitle(a: String, b: String): Boolean {
            fun plain(x: String) = x.lowercase().filter { it.isLetterOrDigit() }
            val x = plain(a); val y = plain(b)
            if (x.filter { it.isDigit() } != y.filter { it.isDigit() }) return false
            if (x == y) return true
            if (abs(x.length - y.length) > 2 || x.length < 4) return false
            // ponytail: plain edit distance, fine for song titles
            var row = IntArray(y.length + 1) { it }
            for (i in 1..x.length) {
                val next = IntArray(y.length + 1); next[0] = i
                for (j in 1..y.length) next[j] = minOf(row[j] + 1, next[j - 1] + 1, row[j - 1] + if (x[i - 1] == y[j - 1]) 0 else 1)
                row = next
            }
            return row[y.length] <= 2
        }

        private fun same(a: String, b: String) = a.lowercase().filter { it.isLetterOrDigit() } == b.lowercase().filter { it.isLetterOrDigit() }

        /** The file hashes of KuGou song-search hits that are this song (same title, an artist sharing a word, length within 8 s), the nearest first, up to 3. */
        fun kugouHashes(lists: JSONArray, title: String, artist: String, durationSec: Long): List<String> {
            val ours = words(artist)
            fun length(o: JSONObject) = o.optString("Duration").toDoubleOrNull() ?: 0.0
            return (0 until lists.length()).map { lists.getJSONObject(it) }.filter {
                val name = it.optString("OriSongName").ifBlank { it.optString("SongName") }
                same(name.replace(BRACKETS, ""), title.replace(BRACKETS, "")) && words(it.optString("SingerName")).any { w -> w in ours } &&
                    (durationSec <= 0 || abs(length(it) - durationSec) <= 8)
            }.sortedBy { abs(length(it) - durationSec) }.mapNotNull { it.optString("FileHash").takeIf { h -> h.isNotBlank() } }.take(3)
        }

        /** KuGou's lyric-search candidates that are this song (same title, an artist sharing a word, length within 5 s), the nearest in length first, up to 3. */
        fun kugouPick(candidates: JSONArray, title: String, artist: String, durationSec: Long): List<JSONObject> {
            val ours = words(artist)
            return (0 until candidates.length()).map { candidates.getJSONObject(it) }.filter {
                same(it.optString("song").replace(BRACKETS, ""), title.replace(BRACKETS, "")) && words(it.optString("singer")).any { w -> w in ours } &&
                    (durationSec <= 0 || abs(it.optLong("duration") / 1000.0 - durationSec) <= 5)
            }.sortedBy { abs(it.optLong("duration") / 1000.0 - durationSec) }.take(3)
        }

        /** KuGou's karaoke file: "krc1", then XOR with a fixed key, then zlib. */
        fun decodeKrc(base64: String): String? = runCatching {
            val raw = java.util.Base64.getMimeDecoder().decode(base64)
            val key = intArrayOf(0x40, 0x47, 0x61, 0x77, 0x5e, 0x32, 0x74, 0x47, 0x51, 0x36, 0x31, 0x2d, 0xce, 0xd2, 0x6e, 0x69)
            val plain = ByteArray(raw.size - 4) { (raw[it + 4].toInt() xor key[it % 16]).toByte() }
            java.util.zip.InflaterInputStream(plain.inputStream()).readBytes().toString(Charsets.UTF_8).removePrefix("\uFEFF")
        }.getOrNull()

        /** "[lineStart,lineLength]<offset,length,0>word<…>" lines as timed words; the title card and credit lines it opens with are dropped. */
        fun parseKrc(text: String): List<LyricLine>? {
            val lines = text.lines().mapNotNull { src ->
                val m = Regex("""^\[(\d+),(\d+)](.*)$""").find(src.trim()) ?: return@mapNotNull null
                val words = Regex("""<(\d+),(\d+),\d+>([^<]*)""").findAll(m.groupValues[3]).map { w ->
                    val at = m.groupValues[1].toLong() + w.groupValues[1].toLong()
                    LyricWord(at, at + w.groupValues[2].toLong(), w.groupValues[3])
                }.filter { it.text.isNotEmpty() }.toList()
                val line = words.joinToString("") { it.text }.trim()
                if (line.isEmpty()) null else LyricLine(m.groupValues[1].toLong(), line, words)
            }.sortedBy { it.atMs }
            return lines.dropWhile { " - " in it.text && it.atMs < 3_000 }.filter { "：" !in it.text }.takeIf { it.isNotEmpty() }
        }

        /** Lyrics whose own "[ti:…]" title names another edition ("(Live)", "(Remix)"…) than the song's. */
        fun otherEdition(lrc: String, title: String): Boolean {
            val ti = Regex("""\[ti:([^\]]*)]""").find(lrc)?.groupValues?.get(1) ?: return false
            val edition = Regex("""\b(live|remix|acoustic|instrumental|sped up|slowed|radio edit|single version|karaoke|demo)\b""", RegexOption.IGNORE_CASE)
            return edition.findAll(ti).any { e -> !title.contains(e.value, ignoreCase = true) }
        }

        /**
         * KuGou's file as lyric lines: the "Title - Artist" and "Lyricist: …" lines it opens and closes with are dropped
         * (they carry real times and would be sung), and a file that is only its "pure music" notice is no lyrics.
         */
        fun kugouLines(lrc: String): List<LyricLine>? {
            fun credit(l: LyricLine) = Regex("""^.{1,20}[:：]\s*\S""").containsMatchIn(l.text)
            val lines = parseLrc(lrc).dropWhile { credit(it) || (" - " in it.text && it.atMs < 1_000) }.dropLastWhile { credit(it) }
            if (lines.isEmpty() || lines.all { Regex("纯音乐.*欣赏").containsMatchIn(it.text) }) return null
            return lines
        }

        /**
         * "[01:23.45] words" lines; lines with no words are dropped. Broken lines (no tag, a time that
         * cannot be one, an overlong line) are skipped, never fatal, and at most [MAX_LRC_LINES] lines
         * are taken, so a hostile or corrupt file cannot make an unbounded list.
         */
        fun parseLrc(text: String): List<LyricLine> = text.lineSequence().take(MAX_LRC_LINES * 5).mapNotNull { line ->
            if (line.length > 1_000) return@mapNotNull null
            val m = Regex("""^\[(\d+):(\d+(?:\.\d+)?)]\s*(.*)$""").find(line.trim()) ?: return@mapNotNull null
            val minutes = m.groupValues[1].toLongOrNull()?.takeIf { it in 0..600 } ?: return@mapNotNull null
            val seconds = m.groupValues[2].toDoubleOrNull()?.takeIf { it >= 0 && it < 60 } ?: return@mapNotNull null
            val words = m.groupValues[3].trim().ifEmpty { return@mapNotNull null }
            LyricLine(minutes * 60_000 + (seconds * 1000).toLong(), words)
        }.take(MAX_LRC_LINES).sortedBy { it.atMs }.toList()
    }
}

/** Largest lyrics-site answer read into memory; real answers are well under this, a bigger one is a clean miss/failure. */
private const val MAX_LYRICS_BODY_BYTES = 4 * 1024 * 1024

/**
 * This body as text, reading at most [MAX_LYRICS_BODY_BYTES]: an endless or huge answer fails with
 * [IOException] (callers already treat that as a miss or a retryable failure) instead of filling memory.
 * A missing body is an [IOException] too, so LRCLIB's retries and the other sites' miss handling apply.
 */
private fun ResponseBody?.readCapped(): String {
    val body = this ?: throw IOException("lyrics answer had no body")
    val charset = body.contentType()?.charset(Charsets.UTF_8) ?: Charsets.UTF_8
    val out = java.io.ByteArrayOutputStream()
    val buffer = ByteArray(16 * 1024)
    body.byteStream().use { input ->
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            if (out.size() + read > MAX_LYRICS_BODY_BYTES) throw IOException("lyrics answer too large")
            out.write(buffer, 0, read)
        }
    }
    return out.toString(charset.name())
}

/** The line being sung at [positionMs]: the last one that has started. -1 before the first. */
private val ENTITY = Regex("&(#[xX][0-9a-fA-F]{1,6}|#[0-9]{1,7}|amp|lt|gt|quot|apos|nbsp);")

/** Web codes some lyrics sites send ("&#x27;", "&amp;") turned back into their characters, in one pass; unknown ones stay. */
fun decodeEntities(s: String): String = if ('&' !in s) s else ENTITY.replace(s) { m ->
    when (val e = m.groupValues[1]) {
        "amp" -> "&"; "lt" -> "<"; "gt" -> ">"; "quot" -> "\""; "apos" -> "'"; "nbsp" -> " "
        else -> {
            val code = if (e[1] == 'x' || e[1] == 'X') e.drop(2).toIntOrNull(16) else e.drop(1).toIntOrNull()
            code?.takeIf { Character.isValidCodePoint(it) && it != 0 }?.let { String(Character.toChars(it)) } ?: m.value
        }
    }
}

/** The same lyrics with web codes decoded, whichever site they came from. */
fun Lyrics.cleaned(): Lyrics = when (this) {
    is Lyrics.Plain -> copy(lines = lines.map(::decodeEntities))
    is Lyrics.Timed -> copy(lines = lines.map { l -> l.copy(text = decodeEntities(l.text), words = l.words.map { it.copy(text = decodeEntities(it.text)) }) })
}

fun List<LyricLine>.indexAt(positionMs: Long): Int = indexOfLast { it.atMs <= positionMs }
