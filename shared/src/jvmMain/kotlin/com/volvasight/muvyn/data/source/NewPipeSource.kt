package com.volvasight.muvyn.data.source

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.schabi.newpipe.extractor.InfoItem
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.channel.ChannelInfo
import org.schabi.newpipe.extractor.channel.ChannelInfoItem
import org.schabi.newpipe.extractor.channel.tabs.ChannelTabInfo
import org.schabi.newpipe.extractor.ServiceList.YouTube
import org.schabi.newpipe.extractor.services.youtube.linkHandler.YoutubeSearchQueryHandlerFactory
import org.schabi.newpipe.extractor.services.youtube.linkHandler.YoutubeStreamLinkHandlerFactory
import org.schabi.newpipe.extractor.playlist.PlaylistInfo
import org.schabi.newpipe.extractor.playlist.PlaylistInfoItem
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem

/** Looks up songs and audio streams on YouTube through NewPipeExtractor. Needs `NewPipe.init` first. */
class NewPipeSource : MusicSource {
    override suspend fun search(query: String): List<Song> = searchPage(query, SearchType.SONGS, 0).songs

    override suspend fun searchVideos(query: String): List<Song> = searchPage(query, SearchType.VIDEOS, 0).songs

    override suspend fun searchPages(query: String, type: SearchType): List<PageLink> = searchPage(query, type, 0).pages

    /**
     * Kept search sessions, newest last: switching tabs or coming back to the same words reuses what was
     * already fetched, including every extra page loaded, instead of asking YouTube again.
     */
    private val sessions = object : LinkedHashMap<String, SearchSession>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, SearchSession>) = size > MAX_SEARCH_SESSIONS
    }

    override suspend fun searchPage(query: String, type: SearchType, page: Int, fresh: Boolean): SearchResultsPage =
        withContext(Dispatchers.IO) {
            val key = "$type\u0000${query.trim().lowercase()}"
            val session = synchronized(sessions) {
                if (fresh) sessions.remove(key)
                sessions.getOrPut(key) { SearchSession(query.trim(), type) }
            }
            try {
                synchronized(session) { session.loadUpTo(page); session.results() }
            } catch (e: Exception) {
                // a failed first page keeps nothing, so a retry really retries; later pages keep what loaded
                if (!session.started) synchronized(sessions) { if (sessions[key] === session) sessions.remove(key) }
                throw e
            }
        }

    /** One query on one tab: its extractor, everything fetched so far, and where the next page starts. */
    private class SearchSession(val query: String, val type: SearchType) {
        private val extractor = YouTube.getSearchExtractor(query, listOf(filterOf(type)), "")
        private val items = mutableListOf<InfoItem>()
        private var next: Page? = null
        private var pagesFetched = 0
        var started = false
            private set

        fun loadUpTo(page: Int) {
            if (!started) {
                extractor.fetchPage()
                items += extractor.initialPage.items
                next = extractor.initialPage.nextPage
                pagesFetched = 1
                started = true
            }
            while (pagesFetched <= page && Page.isValid(next)) {
                val more = extractor.getPage(next)
                items += more.items
                next = more.nextPage
                pagesFetched++
            }
        }

        fun results(): SearchResultsPage {
            val maxSeconds = if (type == SearchType.VIDEOS) MAX_VIDEO_SECONDS else MAX_SECONDS
            return SearchResultsPage(
                songs = items.toSongs(maxSeconds).distinctBy { it.id },
                pages = items.mapNotNull { linkOf(it, type) }.distinctBy { it.url },
                hasMore = Page.isValid(next),
            )
        }
    }

    /**
     * An album or playlist with all its songs, or an artist. YouTube Music artists come through as "Topic" channels,
     * which NewPipe opens with no songs or albums in them, so an artist's page is made of two searches for their
     * name, kept to what that channel put out.
     */
    override suspend fun page(link: PageLink): PageContent = withContext(Dispatchers.IO) {
        if (link.type == SearchType.ARTISTS) {
            val name = link.name.removeSuffix(" - Topic")
            // the channel's own uploads first: a small channel never surfaces in a name search for a
            // generic name, so searching and filtering by channel comes back empty (or worse, wrong)
            val channel = runCatching { channelUploads(link.url) }.getOrNull()
            var songs = channel?.second.orEmpty()
            if (songs.isEmpty()) {
                songs = find(name, SearchType.SONGS).from(link.url).toSongs()
                if (songs.isEmpty()) songs = find(name, SearchType.VIDEOS).from(link.url).toSongs(MAX_VIDEO_SECONDS)
            }
            val albums = runCatching { find(name, SearchType.ALBUMS).from(link.url).mapNotNull { linkOf(it, SearchType.ALBUMS) } }.getOrDefault(emptyList())
            val shown = channel?.first?.takeIf { it.isNotBlank() }?.removeSuffix(" - Topic") ?: name
            return@withContext PageContent(shown, "", "Artist", link.thumbnailUrl ?: channel?.third, songs, albums)
        }
        val info = PlaylistInfo.getInfo(YouTube, link.url)
        // every page until YouTube says there is no next one (a high cap only guards a runaway
        // continuation); a page that fails is retried once, then what loaded so far is shown
        // instead of the whole playlist failing over one bad page
        val items = paginate(info.relatedItems, info.nextPage, { Page.isValid(it) }, MAX_PLAYLIST_PAGES, MAX_PLAYLIST_ITEMS) { page ->
            PlaylistInfo.getMoreItems(YouTube, link.url, page).let { it.items to it.nextPage }
        }
        val (kind, name) = if (link.type == SearchType.ALBUMS) albumKind(info.name) else "Playlist" to info.name
        PageContent(
            link.name.ifBlank { name }, link.by.ifBlank { info.uploaderName.orEmpty() }, kind,
            link.thumbnailUrl ?: info.thumbnails.maxByOrNull { it.height }?.url, items.toSongs(),
        )
    }

    /** Only the first page, a single request. Mixes hours long count for nothing here, as they do in [toSongs]. */
    override suspend fun playableSongs(link: PageLink): Int = withContext(Dispatchers.IO) {
        PlaylistInfo.getInfo(YouTube, link.url).relatedItems.toSongs().size
    }

    /** A channel's own name, uploads and avatar, read from the channel itself; null when it has no videos tab. */
    private fun channelUploads(url: String): Triple<String, List<Song>, String?>? {
        val info = ChannelInfo.getInfo(YouTube, url)
        val tab = info.tabs.firstOrNull { t -> t.contentFilters.any { it.equals("videos", ignoreCase = true) } }
            ?: info.tabs.firstOrNull() ?: return null
        val page = ChannelTabInfo.getInfo(YouTube, tab)
        val items = page.relatedItems.toMutableList()
        var next: Page? = page.nextPage
        // one more page when the first is thin, so a small channel still shows more than a handful
        if (items.size < 10 && next != null && Page.isValid(next)) {
            // a failed second page keeps the first instead of losing the channel entirely
            runCatching { ChannelTabInfo.getMoreItems(YouTube, tab, next) }.getOrNull()?.let { more ->
                items += more.items; next = more.nextPage
            }
        }
        val songs = items.toSongs(MAX_VIDEO_SECONDS).distinctBy { it.id }
            .map { if (it.artistUrl == null) it.copy(artistUrl = url) else it }
        return Triple(info.name.orEmpty(), songs, info.avatars.maxByOrNull { it.height }?.url)
    }

    private fun find(query: String, type: SearchType): List<InfoItem> {
        val ex = YouTube.getSearchExtractor(query, listOf(filterOf(type)), "")
        ex.fetchPage()
        return ex.initialPage.items
    }

    /** A video YouTube has since removed is swapped for a working upload of the same song, found by name; YouTube Music does the same itself. */
    override suspend fun resolve(song: Song, low: Boolean): ResolvedStream = try {
        resolveId(song, low)
    } catch (e: NoAudioException) {
        // ponytail: the swap is looked up again each time the song loads, not saved into the playlist; save it if that gets slow
        val copy = if (song.isLocal) null else runCatching { copyOf(song, withContext(Dispatchers.IO) { find("${song.title} ${song.artist}", SearchType.SONGS).toSongs() }) }.getOrNull()
        if (copy == null) throw e
        // the copy is another upload: its channel must not be saved onto the original song
        runCatching { resolveId(copy, low).copy(artistUrl = null, artistName = null) }.getOrElse { throw e }
    }

    private suspend fun resolveId(song: Song, low: Boolean): ResolvedStream = withContext(Dispatchers.IO) {
        val info = try { StreamInfo.getInfo(YouTube, song.url) } catch (e: org.schabi.newpipe.extractor.exceptions.ContentNotAvailableException) {
            throw NoAudioException("${song.id}: ${e.message}")
        }
        val known = info.audioStreams.filter { it.averageBitrate > 0 }.ifEmpty { info.audioStreams }
        val a = (if (low) known.minByOrNull { it.averageBitrate } else known.maxByOrNull { it.averageBitrate }) ?: throw NoAudioException("no audio stream for ${song.id}")
        val url = a.content
        ResolvedStream(url, a.format?.mimeType ?: "audio/mp4", a.averageBitrate, expiryOf(url),
            artistUrl = info.uploaderUrl?.takeIf { it.isNotBlank() }, artistName = info.uploaderName?.takeIf { it.isNotBlank() })
    }

    /**
     * The song's own video, fetched on the side for Now playing's muted video (the Sonora way: asking for it
     * can never break or delay the audio). Light only, at most 480p; any failure is quietly no video.
     */
    override suspend fun videoStream(song: Song): String? {
        if (song.isLocal || song.isRadio) return null
        return withContext(Dispatchers.IO) {
            runCatching {
                val info = StreamInfo.getInfo(YouTube, song.url)
                val candidates = (info.videoOnlyStreams.map { it to true } + info.videoStreams.map { it to false })
                    .map { (s, only) ->
                        VideoCandidate(
                            url = s.content,
                            height = s.height.takeIf { it > 0 }
                                ?: Regex("(\\d+)p").find(s.resolution.orEmpty())?.groupValues?.get(1)?.toIntOrNull() ?: 0,
                            videoOnly = only,
                        )
                    }
                pickVideoCandidate(candidates)?.url
            }.getOrNull()
        }
    }

    /**
     * YouTube Music's mix for the song (the "RDAMVM" list), which holds only music. YouTube's plain related videos
     * also hold talks and podcasts, so they are only the fallback when the mix can't be loaded.
     */
    override suspend fun related(song: Song): List<Song> = withContext(Dispatchers.IO) {
        // a file on the phone has no YouTube id: find the song on YouTube by name and artist, then its similar songs
        if (song.isLocal) return@withContext find("${song.title} ${song.artist}", SearchType.SONGS).toSongs().firstOrNull()?.let { related(it) }.orEmpty()
        val mix = runCatching { PlaylistInfo.getInfo(YouTube, "${song.url}&list=RDAMVM${song.id}").relatedItems.toSongs() }.getOrNull()
        val found = (mix?.takeIf { it.size > 1 } ?: StreamInfo.getInfo(YouTube, song.url).relatedItems.toSongs()).filter { it.id != song.id }
        cleanSongsFor(found).filter { it.id != song.id }
    }

    /** The uploader of the song's own video: the one channel that cannot be a same-named stranger. */
    override suspend fun artistLinkFor(song: Song): PageLink? {
        if (song.isLocal || song.isRadio) return null
        return withContext(Dispatchers.IO) {
            val info = StreamInfo.getInfo(YouTube, song.url)
            val url = info.uploaderUrl?.takeIf { it.isNotBlank() } ?: return@withContext null
            val name = info.uploaderName?.takeIf { it.isNotBlank() }?.removeSuffix(" - Topic")
                ?: song.artist.removeSuffix(" - Topic")
            PageLink(SearchType.ARTISTS, url, name, "", null)
        }
    }

    /**
     * Music video uploads ("Artist X Artist - Song (Official Music Video)") swapped for the plain song, found in YouTube
     * Music's songs: a clean name, the song's own length and no video intro, so lyrics match too. A video with no song
     * version, or a search that fails or takes over 4 s, stays as it was.
     */
    private suspend fun cleanSongsFor(songs: List<Song>): List<Song> = kotlinx.coroutines.coroutineScope {
        val gate = kotlinx.coroutines.sync.Semaphore(4)
        val swapped = songs.map { s ->
            async {
                if (!looksLikeVideo(s)) return@async s
                gate.withPermit {
                    kotlinx.coroutines.withTimeoutOrNull(4_000) {
                        runCatching { songVersionOf(s, find(songQuery(s), SearchType.SONGS).toSongs()) }.getOrNull()
                    }
                } ?: s
            }
        }.awaitAll()
        swapped.distinctBy { it.id }
    }

    private fun expiryOf(url: String): Long {
        val seconds = Regex("[?&]expire=(\\d+)").find(url)?.groupValues?.get(1)?.toLongOrNull()
        return if (seconds != null) seconds * 1000 else System.currentTimeMillis() + FALLBACK_TTL_MS
    }

    private companion object {
        const val FALLBACK_TTL_MS = 5 * 60 * 60 * 1000L
        const val MAX_SEARCH_SESSIONS = 20
        /** Pages/items a playlist or album page will load: far past any real playlist, only a runaway guard. */
        const val MAX_PLAYLIST_PAGES = 50
        const val MAX_PLAYLIST_ITEMS = 10_000
    }
}

private const val MAX_SECONDS = 1200L

/** The Videos tab keeps longer uploads (live sets, full concerts); songs stay at 20 minutes. */
private const val MAX_VIDEO_SECONDS = 3600L

/** Found videos as songs. Drops live streams (duration -1) and anything over [maxSeconds]. */
fun List<InfoItem>.toSongs(maxSeconds: Long = MAX_SECONDS): List<Song> = filterIsInstance<StreamInfoItem>().mapNotNull { item ->
    if (item.duration !in 1..maxSeconds) return@mapNotNull null
    val id = YoutubeStreamLinkHandlerFactory.getInstance().getId(item.url)
    Song(id, item.name, item.uploaderName.orEmpty(), item.duration, item.thumbnails.maxByOrNull { it.height }?.url,
        artistUrl = item.uploaderUrl?.takeIf { it.isNotBlank() })
}

private fun filterOf(type: SearchType) = when (type) {
    SearchType.SONGS -> YoutubeSearchQueryHandlerFactory.MUSIC_SONGS
    SearchType.VIDEOS -> YoutubeSearchQueryHandlerFactory.MUSIC_VIDEOS
    SearchType.ALBUMS -> YoutubeSearchQueryHandlerFactory.MUSIC_ALBUMS
    SearchType.ARTISTS -> YoutubeSearchQueryHandlerFactory.MUSIC_ARTISTS
    SearchType.PLAYLISTS -> YoutubeSearchQueryHandlerFactory.MUSIC_PLAYLISTS
}

/** A found album, playlist or artist; null for anything else. Artists lose YouTube's " - Topic" ending. */
fun linkOf(item: InfoItem, type: SearchType): PageLink? {
    val art = item.thumbnails.maxByOrNull { it.height }?.url
    return when (item) {
        is PlaylistInfoItem -> PageLink(type, item.url, item.name, item.uploaderName.orEmpty(), art, item.streamCount.takeIf { it > 0 }?.toInt())
        is ChannelInfoItem -> PageLink(type, item.url, item.name.removeSuffix(" - Topic"), "", art)
        else -> null
    }
}

/** Only what the channel at [channelUrl] put out: an artist's own songs and albums in a search for their name. */
fun List<InfoItem>.from(channelUrl: String) = filter {
    channelKey((it as? StreamInfoItem)?.uploaderUrl ?: (it as? PlaylistInfoItem)?.uploaderUrl) == channelKey(channelUrl)
}

/** The same channel can be spelled www/music.youtube.com, /channel/UC… or /@handle; compare the part that names it. */
fun channelKey(url: String?): String? = url?.let {
    Regex("channel/([A-Za-z0-9_-]+)").find(it)?.groupValues?.get(1)
        ?: Regex("@([A-Za-z0-9_.-]+)").find(it)?.groupValues?.get(1)?.lowercase()
        ?: it.trimEnd('/')
}

/** YouTube names an album page "Album – Kid A" (or Single, EP): the kind and the bare name. */
fun albumKind(title: String): Pair<String, String> =
    Regex("^(Album|Single|EP) – (.+)$").find(title)?.destructured?.let { (k, n) -> k to n } ?: ("Album" to title)

/** The first search result that is the same song as [song] under another id: same title, about the same length. */
fun copyOf(song: Song, results: List<Song>): Song? = results.firstOrNull {
    it.id != song.id && it.title.trim().equals(song.title.trim(), ignoreCase = true) && kotlin.math.abs(it.durationSec - song.durationSec) <= 3
}

/** A music video upload rather than the song: its name carries packaging ("(Official Music Video)", "Artist - ") a song's doesn't. */
fun looksLikeVideo(song: Song): Boolean =
    !song.isLocal && !song.artist.endsWith(" - Topic") && (" - " in song.title || VIDEO_WORDS.containsMatchIn(song.title))

private val VIDEO_WORDS = Regex("""(?i)\bofficial\b|\bvideo\b|\bm/?v\b|\blyrics?\b|\bvisuali[sz]er\b|[|｜]""")

/** What to search YouTube Music's songs for: the artist and the song's own name. */
fun songQuery(video: Song) =
    "${com.volvasight.muvyn.data.artistForLyrics(video.artist)} ${com.volvasight.muvyn.data.titleForLyrics(video.title, video.artist)}"

/**
 * The song version of a music video among [results]: the same name ("Satru (feat. Happy Asmara)" for "… - SATRU
 * (Official Music Video)", never "Satru 2"), an artist sharing a word with the video's channel or title, and no longer
 * than the video (videos add an intro, songs don't add anything). Null when none fits.
 */
fun songVersionOf(video: Song, results: List<Song>): Song? {
    val name = com.volvasight.muvyn.data.titleForLyrics(video.title, video.artist)
    fun words(s: String) = s.lowercase().split(Regex("""[^\p{L}\p{N}]+""")).filter { it.length >= 3 }.toSet()
    val ours = words(video.artist) + words(video.title.substringBefore(" - ", ""))
    return results.firstOrNull { r ->
        r.id != video.id && com.volvasight.muvyn.data.LyricsSource.nearlySameTitle(com.volvasight.muvyn.data.titleForLyrics(r.title, r.artist), name) &&
            words(r.artist).any { it in ours } && r.durationSec in (video.durationSec - 120)..(video.durationSec + 5)
    }
}

/**
 * [first] plus every following page [fetch] can reach from [firstNext], until there is no valid next
 * page, [maxPages] pages were fetched, or [maxItems] items are held. A page that fails is retried
 * once; if it fails again, what loaded so far is returned (partial results) rather than failing the
 * whole list — there is no token for the page after a failed one, so it cannot be skipped. A next
 * token already seen, or three empty pages in a row, ends the walk instead of looping.
 */
internal fun <T, P> paginate(
    first: List<T>, firstNext: P?, isValid: (P?) -> Boolean, maxPages: Int, maxItems: Int,
    fetch: (P) -> Pair<List<T>, P?>,
): List<T> {
    val items = first.toMutableList()
    var next = firstNext
    val seen = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<P, Boolean>())
    var pages = 0
    var emptyInARow = 0
    while (pages < maxPages && items.size < maxItems && next != null && isValid(next) && seen.add(next)) {
        val page = next ?: break
        val more = try {
            fetch(page)
        } catch (_: Exception) {
            try { fetch(page) } catch (_: Exception) { break }
        }
        pages++
        if (more.first.isEmpty()) { if (++emptyInARow >= 3) break } else emptyInARow = 0
        items += more.first
        next = more.second
    }
    return if (items.size > maxItems) items.take(maxItems) else items
}
