package com.volvasight.muvyn.data

import com.volvasight.muvyn.data.source.MusicSource
import com.volvasight.muvyn.data.source.PageLink
import com.volvasight.muvyn.data.source.SearchType
import com.volvasight.muvyn.data.source.Song
import com.volvasight.muvyn.data.source.isLocal
import com.volvasight.muvyn.data.source.isRadio
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import org.json.JSONArray
import org.json.JSONObject

/** How long each Home shelf's answer is kept before it is asked for again. */
const val BECAUSE_MAX_AGE_MS = 24 * 3_600_000L
const val RELEASES_MAX_AGE_MS = 24 * 3_600_000L
const val TRENDING_MAX_AGE_MS = 12 * 3_600_000L
/** A shelf that failed (or came back too thin to show) isn't asked for again this soon, in the same run. */
const val SHELF_RETRY_MS = 30 * 60_000L
/** Home is on screen this long before any shelf asks the network, so starting the app never waits on them. */
const val SHELF_DELAY_MS = 800L

private const val BECAUSE_SONGS = 12
private const val BECAUSE_MIN = 4
private const val BECAUSE_FANS = 3
private const val BECAUSE_PER_FAN = 4
private const val RELEASE_ARTISTS = 8
private const val TRENDING_SONGS = 10
private const val TRENDING_MIN = 4
private const val PARALLEL = 3

/** What Home's browse shelves show. An empty list hides its row; there is no loading or error state to show. */
data class HomeShelvesState(
    /** The artist the because row is named for ("Because you listened to …"); blank hides the row. */
    val becauseArtist: String = "",
    val because: List<Song> = emptyList(),
    /** The newest release of each starred artist that has one, newest year first. */
    val releases: List<PageLink> = emptyList(),
    /** Indonesia's chart, for a listener with no history yet. */
    val trending: List<Song> = emptyList(),
)

/**
 * Home's recommendation shelves, from the InnerTube browse alone ([MusicSource.browseArtist] and
 * [MusicSource.trendingSongs] — no search, nothing on the play path):
 *
 * - "Because you listened to X": X is the artist of the most recent song that carries its channel; the songs are
 *   the top songs of the artists X's page says fans also like, topped up with X's own top songs. A recent song
 *   with no channel to ask with is skipped, never searched for by name.
 * - "New from your artists": the latest release on each starred artist's browse page.
 * - "Trending in Indonesia": the Indonesia chart, asked for only while the history is empty.
 *
 * Nothing is asked until Home has been on screen for [SHELF_DELAY_MS], and then only for a shelf whose kept
 * answer ([Settings.HOME_SHELVES] in [prefs]) is missing, stale, or no longer about the same seed/starred list.
 * A kept answer shows at once, stale or not, and a refresh that fails or comes back too thin leaves it standing;
 * with nothing kept, the shelf simply stays hidden. With [low] (data saver on a metered connection) only the
 * kept answers show and nothing is asked.
 */
class HomeShelves(
    private val source: MusicSource,
    private val prefs: Prefs,
    private val settings: Settings,
    private val notSuggested: () -> Set<String> = { emptySet() },
    private val low: () -> Boolean = { false },
    private val scope: CoroutineScope,
    private val clock: () -> Long = System::currentTimeMillis,
    private val delayMs: Long = SHELF_DELAY_MS,
) {
    private val _state = MutableStateFlow(HomeShelvesState())
    val state: StateFlow<HomeShelvesState> = _state
    private val gate = Semaphore(PARALLEL)
    private val loading = Mutex()
    private var visible = false
    /** One check per visit to Home: playing a song from a shelf must not rebuild the shelves under the listener. */
    private var askedThisVisit = false
    private var recent: List<Song>? = null
    private val failedAt = HashMap<String, Long>()

    /** Home came on screen (or left it). The first time the history is known too, the shelves may load. */
    fun homeVisible(v: Boolean) {
        visible = v
        if (v) maybeLoad() else askedThisVisit = false
    }

    /** The history as Home read it, newest first; null until it has been read, so nothing is guessed. */
    fun recentKnown(songs: List<Song>) {
        recent = songs
        // a listener who has played something is not new: the trending row goes, and is never asked for again
        if (songs.isNotEmpty() && _state.value.trending.isNotEmpty()) _state.value = _state.value.copy(trending = emptyList())
        if (visible) maybeLoad()
    }

    private fun maybeLoad() {
        val songs = recent ?: return
        if (askedThisVisit) return
        askedThisVisit = true
        scope.launch {
            try { load(songs) } catch (e: CancellationException) { throw e } catch (_: Exception) { /* a shelf must never take Home down */ }
        }
    }

    /** Shows what is kept, waits [delayMs], then refreshes the shelves that are due. One load at a time. */
    suspend fun load(recentSongs: List<Song>) = loading.withLock {
        val seed = seedOf(recentSongs)
        val starred = settings.artists.value.filter { channelOf(it.url) != null }.take(RELEASE_ARTISTS)
        val isNew = recentSongs.isEmpty()
        val kept = readKept()
        show(kept, seed, starred, isNew)
        if (low()) return@withLock
        val now = clock()
        val dueBecause = seed != null && due(kept.because, seedKey(seed), now, BECAUSE_MAX_AGE_MS, "because")
        val dueReleases = starred.isNotEmpty() && due(kept.releases, releasesKey(starred), now, RELEASES_MAX_AGE_MS, "releases")
        val dueTrending = isNew && due(kept.trending, "", now, TRENDING_MAX_AGE_MS, "trending")
        if (!dueBecause && !dueReleases && !dueTrending) return@withLock
        delay(delayMs)
        // Home may have been left, or the history may have filled in, while waiting
        if (!visible && delayMs > 0) return@withLock
        coroutineScope {
            val because = if (dueBecause) async { fetchBecause(seed!!, recentSongs) } else null
            val releases = if (dueReleases) async { fetchReleases(starred) } else null
            val trending = if (dueTrending) async { fetchTrending() } else null
            var next = kept
            because?.await()?.let { next = next.copy(because = it) } ?: run { if (dueBecause) failedAt["because"] = clock() }
            releases?.await()?.let { next = next.copy(releases = it) } ?: run { if (dueReleases) failedAt["releases"] = clock() }
            trending?.await()?.let { next = next.copy(trending = it) } ?: run { if (dueTrending) failedAt["trending"] = clock() }
            if (next != kept) writeKept(next)
            show(next, seed, starred, recent?.isEmpty() ?: isNew)
        }
    }

    /** A shelf is due when nothing is kept for this key, the kept answer is stale, and it didn't just fail. */
    private fun due(kept: Kept<*>?, key: String, now: Long, maxAge: Long, name: String): Boolean {
        if (kept != null && kept.key == key && now - kept.at < maxAge) return false
        val failed = failedAt[name]
        return failed == null || now - failed >= SHELF_RETRY_MS
    }

    private fun show(kept: KeptAll, seed: Song?, starred: List<PickedArtist>, isNew: Boolean) {
        val because = kept.because?.takeIf { seed != null && it.key == seedKey(seed) }
        val releases = kept.releases?.takeIf { it.key == releasesKey(starred) }
        _state.value = HomeShelvesState(
            becauseArtist = if (because != null && because.value.isNotEmpty()) seed!!.artist.removeSuffix(" - Topic") else "",
            because = because?.value.orEmpty(),
            releases = releases?.value.orEmpty(),
            trending = if (isNew) kept.trending?.value.orEmpty() else emptyList(),
        )
    }

    /** The most recent song whose artist channel can be browsed; local files and radio have none to ask with. */
    private fun seedOf(recentSongs: List<Song>): Song? =
        recentSongs.take(10).firstOrNull { !it.isLocal && !it.isRadio && channelOf(it.artistUrl) != null }

    private fun seedKey(seed: Song) = channelOf(seed.artistUrl).orEmpty()
    private fun releasesKey(starred: List<PickedArtist>) = starred.joinToString(",") { channelOf(it.url).orEmpty() }

    private suspend fun browse(link: PageLink) = gate.withPermit {
        try { source.browseArtist(link) } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
    }

    /**
     * The top songs of the artists fans of [seed]'s artist also like, a few from each in turn, topped up with the
     * seed artist's own top songs. Songs already in the recent history and "Not this song" songs stay out.
     * Null when the browse fails or too little comes back: the kept answer (if any) stands, else the row hides.
     */
    private suspend fun fetchBecause(seed: Song, recentSongs: List<Song>): Kept<List<Song>>? {
        val page = browse(PageLink(SearchType.ARTISTS, seed.artistUrl!!, seed.artist, "", null)) ?: return null
        val fans = page.fansAlsoLike.take(BECAUSE_FANS)
        val fanSongs = coroutineScope {
            fans.map { fan -> async { browse(fan)?.songs.orEmpty().take(BECAUSE_PER_FAN) } }.awaitAll()
        }
        val heard = recentSongs.map { it.id }.toSet() + notSuggested()
        val mixed = (0 until BECAUSE_PER_FAN).flatMap { i -> fanSongs.mapNotNull { it.getOrNull(i) } }
        val songs = (mixed + page.songs).filterNot { it.id in heard }.distinctBy { it.id }.take(BECAUSE_SONGS)
        if (songs.size < BECAUSE_MIN) return null
        return Kept(seedKey(seed), clock(), songs)
    }

    /** Each starred artist's latest release, newest year first. Null when none of them answered with one. */
    private suspend fun fetchReleases(starred: List<PickedArtist>): Kept<List<PageLink>>? {
        val found = coroutineScope {
            starred.map { a -> async { browse(a.link)?.latestRelease } }.awaitAll()
        }.filterNotNull().distinctBy { it.url }
            .sortedWith(compareByDescending<PageLink> { it.year ?: 0 }.thenBy { it.name.lowercase() })
        if (found.isEmpty()) return null
        return Kept(releasesKey(starred), clock(), found)
    }

    private suspend fun fetchTrending(): Kept<List<Song>>? {
        val songs = try {
            gate.withPermit { source.trendingSongs() }
        } catch (e: CancellationException) { throw e } catch (_: Exception) { return null }
        val kept = songs.filterNot { it.id in notSuggested() }.distinctBy { it.id }.take(TRENDING_SONGS)
        if (kept.size < TRENDING_MIN) return null
        return Kept("", clock(), kept)
    }

    // ---- what is kept between runs: one JSON entry, a shelf at a time, each with its key and when it was asked ----

    private data class Kept<T>(val key: String, val at: Long, val value: T)
    private data class KeptAll(
        val because: Kept<List<Song>>? = null,
        val releases: Kept<List<PageLink>>? = null,
        val trending: Kept<List<Song>>? = null,
    )

    private fun readKept(): KeptAll = try {
        val root = JSONObject(prefs.getString(Settings.HOME_SHELVES, null) ?: return KeptAll())
        KeptAll(
            because = root.optJSONObject("because")?.let { Kept(it.optString("key"), it.optLong("at"), songsOf(it.optJSONArray("songs"))) },
            releases = root.optJSONObject("releases")?.let { Kept(it.optString("key"), it.optLong("at"), linksOf(it.optJSONArray("links"))) },
            trending = root.optJSONObject("trending")?.let { Kept(it.optString("key"), it.optLong("at"), songsOf(it.optJSONArray("songs"))) },
        )
    } catch (_: Exception) {
        KeptAll() // a kept answer that can't be read is no answer; the shelves ask again
    }

    private fun writeKept(kept: KeptAll) {
        fun shelf(key: String, at: Long, items: JSONArray, field: String) =
            JSONObject().put("key", key).put("at", at).put(field, items)
        val root = JSONObject()
        kept.because?.let { root.put("because", shelf(it.key, it.at, JSONArray(it.value.map(::songJson)), "songs")) }
        kept.releases?.let { root.put("releases", shelf(it.key, it.at, JSONArray(it.value.map(::linkJson)), "links")) }
        kept.trending?.let { root.put("trending", shelf(it.key, it.at, JSONArray(it.value.map(::songJson)), "songs")) }
        prefs.edit().putString(Settings.HOME_SHELVES, root.toString()).apply()
    }

    private fun songJson(s: Song) = JSONObject()
        .put("id", s.id).put("title", s.title).put("artist", s.artist).put("durationSec", s.durationSec)
        .put("thumbnailUrl", s.thumbnailUrl ?: JSONObject.NULL).put("artistUrl", s.artistUrl ?: JSONObject.NULL)

    private fun songsOf(a: JSONArray?): List<Song> = (0 until (a?.length() ?: 0)).mapNotNull { i ->
        val o = a!!.optJSONObject(i) ?: return@mapNotNull null
        val id = o.optString("id"); val title = o.optString("title")
        if (id.isBlank() || title.isBlank()) null else Song(
            id, title, o.optString("artist"), o.optLong("durationSec"),
            o.optString("thumbnailUrl").ifEmpty { null }, artistUrl = o.optString("artistUrl").ifEmpty { null },
        )
    }

    private fun linkJson(l: PageLink) = JSONObject()
        .put("type", l.type.name).put("url", l.url).put("name", l.name).put("by", l.by)
        .put("thumbnailUrl", l.thumbnailUrl ?: JSONObject.NULL)
        .put("year", l.year ?: JSONObject.NULL).put("releaseKind", l.releaseKind ?: JSONObject.NULL)

    private fun linksOf(a: JSONArray?): List<PageLink> = (0 until (a?.length() ?: 0)).mapNotNull { i ->
        val o = a!!.optJSONObject(i) ?: return@mapNotNull null
        val url = o.optString("url"); val name = o.optString("name")
        if (url.isBlank() || name.isBlank()) null else PageLink(
            SearchType.entries.firstOrNull { it.name == o.optString("type") } ?: SearchType.ALBUMS,
            url, name, o.optString("by"), o.optString("thumbnailUrl").ifEmpty { null },
            year = o.optInt("year").takeIf { it > 0 }, releaseKind = o.optString("releaseKind").ifEmpty { null },
        )
    }
}

/** The channel id a link carries (`…/channel/UC…` or `…/browse/UC…`); null for an @handle or anything else. */
internal fun channelOf(url: String?): String? =
    url?.let { Regex("""(?:channel|browse)/(UC[A-Za-z0-9_-]+)""").find(it)?.groupValues?.get(1) }
