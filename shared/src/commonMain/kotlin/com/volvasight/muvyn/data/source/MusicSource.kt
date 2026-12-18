package com.volvasight.muvyn.data.source

data class ResolvedStream(
    val url: String, val mimeType: String, val bitrateKbps: Int, val expiresAtMs: Long,
    val fromSaavn: Boolean = false, val fromMonochrome: Boolean = false,
    /** From the built-in HiFi source (a public hifi-api instance). */
    val fromHifi: Boolean = false,
    /** The key of the add-on the file is from, or null. */
    val addOn: String? = null,
    /** Bits per sample and samples per second when the source says them (a lossless copy); 0 when it doesn't. */
    val bitDepth: Int = 0, val sampleRateHz: Int = 0,
    /** The uploader channel of the exact video resolved, when the source knows it; fills a song that carried none. */
    val artistUrl: String? = null,
    val artistName: String? = null,
) {
    /** Which service the file is from; the song cache keeps one origin per song. */
    val origin get() = when { addOn != null -> "addon-$addOn"; fromSaavn -> "saavn"; fromHifi -> "hifi"; fromMonochrome -> "monochrome"; else -> "youtube" }
    /** The link is a DASH playlist, not a file: the phone plays it as DASH, and a save joins its parts into one FLAC file. */
    val isDash get() = mimeType == DASH_MIME
}

const val DASH_MIME = "application/dash+xml"

/** What a search looks for. The choice lasts while the app is open; recent searches don't keep it. */
enum class SearchType(val label: String) {
    SONGS("Songs"), VIDEOS("Music videos"), ALBUMS("Albums"), ARTISTS("Artists"), PLAYLISTS("Playlists");
    /** The word in messages: "No albums found…". */
    val word get() = label.lowercase()
}

/**
 * An album, artist or playlist in the results: [by] is the artist or the playlist's maker, blank for an artist.
 * [year] and [releaseKind] ("Album", "Single", "EP") are set when the listing itself says them (an artist page's
 * shelves); search results leave them null.
 */
data class PageLink(
    val type: SearchType, val url: String, val name: String, val by: String, val thumbnailUrl: String?, val songs: Int? = null,
    val year: Int? = null, val releaseKind: String? = null,
)

/**
 * An opened album, playlist or artist. [kind] is "Album", "Single", "EP", "Playlist" or "Artist". An artist's [songs]
 * are what one search page finds from its channel (the page shows the first few until asked for all), with its [albums]
 * alongside.
 *
 * The artist extras ([about] through [songPlays]) are filled only by the InnerTube artist browse; every other source
 * leaves them empty and the page simply doesn't show those sections. [subscribers], [monthlyListeners] and [views] are
 * display text as YouTube Music words them ("58.8M subscribers", "354M monthly listeners", "23.8B views"), and
 * [songPlays] is a top song's play count by song id ("2B plays"), which the browse gives instead of a length.
 */
data class PageContent(
    val name: String, val by: String, val kind: String, val thumbnailUrl: String?, val songs: List<Song>, val albums: List<PageLink> = emptyList(),
    val about: String? = null, val subscribers: String? = null, val monthlyListeners: String? = null, val views: String? = null,
    val singlesEps: List<PageLink> = emptyList(), val fansAlsoLike: List<PageLink> = emptyList(),
    /** The newest album or single/EP by release year; null when no listing carried a year. */
    val latestRelease: PageLink? = null, val songPlays: Map<String, String> = emptyMap(),
)

/** One page of search results, cumulative up to that page, and whether another page can be loaded. */
data class SearchResultsPage(val songs: List<Song>, val pages: List<PageLink> = emptyList(), val hasMore: Boolean = false)

interface MusicSource {
    suspend fun search(query: String): List<Song>
    /** [low]: the smallest audio stream instead of the best one (data saver, low-quality saves). */
    suspend fun resolve(song: Song, low: Boolean = false): ResolvedStream
    /** [patient]: nobody waits for this yet (looked up ahead), so the best answer is worth waiting for. [prefer]: the origin of bytes already kept for the song. */
    suspend fun resolve(song: Song, low: Boolean, patient: Boolean, prefer: String?): ResolvedStream = resolve(song, low)
    /** True when a better answer than the fastest may be worth waiting for, so a lookup ahead of time and a tap are not the same lookup. */
    val waitsForBest: Boolean get() = false
    suspend fun related(song: Song): List<Song>
    suspend fun searchVideos(query: String): List<Song> = emptyList()
    /** Albums, artists or playlists, for those [type]s. */
    suspend fun searchPages(query: String, type: SearchType): List<PageLink> = emptyList()
    /**
     * Page [page] (0-based) of a search, cumulative: page 1 holds page 0's results too, so callers just replace
     * what they show. [fresh] drops any kept results for the query first (the search key pressed again).
     * The default has only the first page.
     */
    suspend fun searchPage(query: String, type: SearchType, page: Int, fresh: Boolean = false): SearchResultsPage =
        if (page > 0) SearchResultsPage(emptyList()) else when (type) {
            SearchType.SONGS -> SearchResultsPage(search(query))
            SearchType.VIDEOS -> SearchResultsPage(searchVideos(query))
            else -> SearchResultsPage(emptyList(), searchPages(query, type))
        }
    suspend fun page(link: PageLink): PageContent = error("can't open ${link.url}")
    /**
     * The artist page as the artist screen shows it. Separate from [page] so a richer artist browse can serve that
     * screen only, while everything else that opens an artist for its songs keeps the plainer [page].
     */
    suspend fun artistPage(link: PageLink): PageContent = page(link)
    /**
     * The artist page from the InnerTube browse alone, with no fallback to any other source; null when this source
     * has no browse. Home's recommendation shelves ask this way, so a failed browse hides the shelf instead of
     * quietly turning into searches. Never on the play path.
     */
    suspend fun browseArtist(link: PageLink): PageContent? = null
    /**
     * Indonesia's chart songs from the InnerTube browse alone; empty when this source has no browse. Only asked
     * for a listener with no history yet, and an empty answer hides the shelf. Never on the play path.
     */
    suspend fun trendingSongs(): List<Song> = emptyList()
    /**
     * The artist page of the exact video behind [song], read from the video itself, or null when this source
     * can't tell (a file on the phone, a radio station, another service's copy). Asked only when the listener
     * taps the artist and the song carried no channel, so one request there is fine; never on the play path.
     */
    suspend fun artistLinkFor(song: Song): PageLink? = null
    /** How many of a playlist's songs can play, going by what's quick to read, to check it's worth showing. */
    suspend fun playableSongs(link: PageLink): Int = page(link).songs.size
}
