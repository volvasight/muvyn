package com.volvasight.muvyn.data.source.youtube

import com.volvasight.muvyn.data.source.PageContent
import com.volvasight.muvyn.data.source.PageLink
import com.volvasight.muvyn.data.source.ResolvedStream
import com.volvasight.muvyn.data.source.SearchType
import com.volvasight.muvyn.data.source.Song
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

// The responses are huge and change often, so these walk the tree instead of using data classes.

private operator fun JsonElement?.get(key: String): JsonElement? = (this as? JsonObject)?.get(key)
private operator fun JsonElement?.get(i: Int): JsonElement? = (this as? JsonArray)?.getOrNull(i)
private val JsonElement?.text: String? get() = (this as? JsonPrimitive)?.contentOrNull
private val JsonElement?.list: List<JsonElement> get() = (this as? JsonArray) ?: emptyList()

private fun runs(e: JsonElement?): List<String> = e["runs"].list.mapNotNull { it["text"].text }

/** "6:10" or "1:02:03" to seconds; 0 when it isn't a time. */
internal fun parseClock(s: String): Long {
    val parts = s.split(":").map { it.toLongOrNull() ?: return 0 }
    return parts.fold(0L) { acc, n -> acc * 60 + n }
}

private fun songOf(id: String?, title: String?, artist: String, duration: Long, thumb: String?): Song? {
    if (id.isNullOrBlank() || title.isNullOrBlank()) return null
    return Song(id, title, artist, duration, thumb ?: "https://i.ytimg.com/vi/$id/mqdefault.jpg")
}

private fun lastThumb(e: JsonElement?): String? = e.list.lastOrNull()["url"].text

internal fun parseSearch(root: JsonElement): List<Song> {
    val sections = root["contents"]["tabbedSearchResultsRenderer"]["tabs"][0]["tabRenderer"]["content"]["sectionListRenderer"]["contents"]
    return sections.list.flatMap { it["musicShelfRenderer"]["contents"].list }.mapNotNull { row ->
        val r = row["musicResponsiveListItemRenderer"] ?: return@mapNotNull null
        val cols = r["flexColumns"].list.map { runs(it["musicResponsiveListItemFlexColumnRenderer"]["text"]) }
        val sub = cols.getOrNull(1).orEmpty()
        songOf(
            r["playlistItemData"]["videoId"].text, cols.getOrNull(0)?.firstOrNull(),
            sub.takeWhile { it != " • " }.joinToString(""),
            sub.lastOrNull()?.let(::parseClock) ?: 0,
            lastThumb(r["thumbnail"]["musicThumbnailRenderer"]["thumbnail"]["thumbnails"]),
        )
    }
}

internal fun parseNext(root: JsonElement): List<Song> {
    val items = root["contents"]["singleColumnMusicWatchNextResultsRenderer"]["tabbedRenderer"]["watchNextTabbedResultsRenderer"]["tabs"][0]["tabRenderer"]["content"]["musicQueueRenderer"]["content"]["playlistPanelRenderer"]["contents"]
    return items.list.mapNotNull { item ->
        val r = item["playlistPanelVideoRenderer"] ?: return@mapNotNull null
        songOf(
            r["videoId"].text, runs(r["title"]).firstOrNull(),
            runs(r["longBylineText"]).takeWhile { it != " • " }.joinToString(""),
            runs(r["lengthText"]).firstOrNull()?.let(::parseClock) ?: 0,
            lastThumb(r["thumbnail"]["thumbnails"]),
        )
    }
}

private val EXPIRE = Regex("[?&/]expire[=/](\\d+)")

/**
 * The best stream a player response offers, or null when it has no usable audio (a format counts only with a `url`).
 * A refusal throws with YouTube's reason, so the "no audio" error says why (a bot check, for example).
 */
internal fun parsePlayer(root: JsonElement, low: Boolean): ResolvedStream? {
    val status = root["playabilityStatus"]
    if (status["status"].text != "OK") throw IllegalStateException("${status["status"].text}: ${status["reason"].text}")
    val data = root["streamingData"]
    val m4a = data["adaptiveFormats"].list.mapNotNull { f ->
        val url = f["url"].text ?: return@mapNotNull null
        val mime = f["mimeType"].text ?: return@mapNotNull null
        if (!mime.startsWith("audio/mp4")) return@mapNotNull null
        Triple(url, mime.substringBefore(';'), (f["bitrate"] as? JsonPrimitive)?.intOrNull ?: 0)
    }
    val pick = if (low) m4a.minByOrNull { it.third } else m4a.maxByOrNull { it.third }
    if (pick != null) return ResolvedStream(pick.first, pick.second, pick.third / 1000, expiryOf(pick.first))
    val hls = data["hlsManifestUrl"].text ?: return null
    return ResolvedStream(hls, "application/x-mpegURL", 0, expiryOf(hls))
}

/** shortcut: no `expire` in the URL gives 0, which callers treat as already expired, so it is looked up again. */
private fun expiryOf(url: String): Long = (EXPIRE.find(url)?.groupValues?.get(1)?.toLongOrNull() ?: 0) * 1000

/** The runs of a text node joined, or null when there is no text. */
private fun textOf(e: JsonElement?): String? = runs(e).joinToString("").trim().ifBlank { null }

/** A thumbnail at least [minWidth] wide when the list offers one, else the widest it has. */
private fun thumbAtLeast(e: JsonElement?, minWidth: Int): String? {
    val thumbs = e.list.mapNotNull { t -> t["url"].text?.let { it to ((t["width"] as? JsonPrimitive)?.intOrNull ?: 0) } }
    return thumbs.filter { it.second >= minWidth }.minByOrNull { it.second }?.first ?: thumbs.maxByOrNull { it.second }?.first
}

/** "23,837,129,931 views" as "23.8B views"; text that isn't a plain count passes through. */
internal fun compactViews(s: String): String {
    val n = s.substringBefore(' ').replace(",", "").toLongOrNull() ?: return s
    val word = s.substringAfter(' ', "views")
    val (v, suffix) = when {
        n >= 1_000_000_000 -> n / 1e9 to "B"
        n >= 1_000_000 -> n / 1e6 to "M"
        n >= 1_000 -> n / 1e3 to "K"
        else -> return s
    }
    val shown = if (v >= 100) v.toLong().toString() else (kotlin.math.round(v * 10) / 10).toString().removeSuffix(".0")
    return "$shown$suffix $word"
}

/**
 * One shelf item of an artist page (an album, a single/EP, or a similar artist) as a [PageLink]. An album opens
 * through the playlist id its own menu carries, which the existing album page already reads; the browse id is only
 * the fallback when the menu has none. [subtitle] is "2024", "Single • 2026" or "7.46M monthly audience".
 */
private fun shelfLink(item: JsonElement?, type: SearchType, by: String, shelfKind: String?): PageLink? {
    val r = item["musicTwoRowItemRenderer"] ?: return null
    val name = textOf(r["title"]) ?: return null
    val subtitle = textOf(r["subtitle"])
    val browseId = r["navigationEndpoint"]["browseEndpoint"]["browseId"].text
    // the menu's shuffle entry carries the album's own OLAK playlist; the mix entry after it is a radio, not the album
    val playlistIds = r["menu"]["menuRenderer"]["items"].list.mapNotNull {
        it["menuNavigationItemRenderer"]["navigationEndpoint"]["watchPlaylistEndpoint"]["playlistId"].text
    }
    val playlistId = playlistIds.firstOrNull { it.startsWith("OLAK5uy_") } ?: playlistIds.firstOrNull()
    val url = when (type) {
        SearchType.ARTISTS -> browseId?.let { "https://music.youtube.com/channel/$it" }
        else -> playlistId?.let { "https://music.youtube.com/playlist?list=$it" } ?: browseId?.let { "https://music.youtube.com/browse/$it" }
    } ?: return null
    val year = subtitle?.let { Regex("""\b(19|20)\d\d\b""").find(it)?.value?.toIntOrNull() }
    val kind = subtitle?.substringBefore(" • ")?.takeIf { it in setOf("Album", "Single", "EP") } ?: shelfKind
    return PageLink(
        type, url, name,
        // a similar artist's line is its monthly audience; a release's is the artist it belongs to
        by = if (type == SearchType.ARTISTS) subtitle?.replace("monthly audience", "monthly listeners").orEmpty() else by,
        thumbnailUrl = thumbAtLeast(r["thumbnailRenderer"]["musicThumbnailRenderer"]["thumbnail"]["thumbnails"], 544),
        year = year, releaseKind = kind,
    )
}

/** One song row of a shelf: title, artist (the line up to the first " • "), a length when a column carries one. */
private fun rowSong(r: JsonElement?): Song? {
    val cols = r["flexColumns"].list.map { runs(it["musicResponsiveListItemFlexColumnRenderer"]["text"]) }
    val fixed = r["fixedColumns"].list.map { runs(it["musicResponsiveListItemFixedColumnRenderer"]["text"]) }
    val id = r["playlistItemData"]["videoId"].text
        ?: r["overlay"]["musicItemThumbnailOverlayRenderer"]["content"]["musicPlayButtonRenderer"]["playNavigationEndpoint"]["watchEndpoint"]["videoId"].text
    return songOf(
        id, cols.getOrNull(0)?.firstOrNull(),
        cols.getOrNull(1).orEmpty().takeWhile { it != " • " }.joinToString(""),
        (cols + fixed).flatten().firstOrNull { Regex("""^\d+:\d\d(:\d\d)?$""").matches(it) }?.let(::parseClock) ?: 0,
        thumbAtLeast(r["thumbnail"]["musicThumbnailRenderer"]["thumbnail"]["thumbnails"], 544),
    )
}

/** Every shelf in the tree, as its title and its song rows, in the order they appear. */
private fun shelvesOf(e: JsonElement?, out: MutableList<Pair<String, List<Song>>>) {
    when (e) {
        is JsonObject -> {
            val shelf = e["musicShelfRenderer"] ?: e["musicCarouselShelfRenderer"]
            if (shelf != null) {
                val title = textOf(shelf["title"])
                    ?: textOf(shelf["header"]["musicCarouselShelfBasicHeaderRenderer"]["title"])
                    ?: ""
                val rows = shelf["contents"].list.mapNotNull { rowSong(it["musicResponsiveListItemRenderer"]) }
                if (rows.isNotEmpty()) out += title to rows
            }
            e.values.forEach { shelvesOf(it, out) }
        }
        is JsonArray -> e.forEach { shelvesOf(it, out) }
        else -> Unit
    }
}

/**
 * The chart's top songs from a charts browse answer: the shelf titled "Top songs" (or its Indonesian wording),
 * never the music-videos or artists shelves beside it. No such shelf, no songs — the caller hides the row
 * rather than showing some other shelf under a trending title.
 */
internal fun parseCharts(root: JsonElement): List<Song> {
    val shelves = mutableListOf<Pair<String, List<Song>>>()
    shelvesOf(root, shelves)
    val pick = shelves.firstOrNull { (title, _) ->
        val t = title.lowercase()
        ("top songs" in t || "lagu teratas" in t) && "video" !in t
    } ?: return emptyList()
    return pick.second.distinctBy { it.id }
}

/**
 * An artist page from a browse answer: the immersive header (the real header photo, subscribers, monthly audience),
 * Top songs (with play counts, no lengths), Albums and Singles & EPs as separate shelves, Fans might also like, and
 * About with the view count. Shelves the page doesn't show (Videos, Featured on…) are skipped. [fallbackName] is the
 * name the page was opened with, kept when the header doesn't answer one.
 */
internal fun parseArtistBrowse(root: JsonElement, fallbackName: String): PageContent {
    val header = root["header"]["musicImmersiveHeaderRenderer"] ?: root["header"]["musicVisualHeaderRenderer"]
    val name = textOf(header["title"]) ?: fallbackName
    val photo = thumbAtLeast(header["thumbnail"]["musicThumbnailRenderer"]["thumbnail"]["thumbnails"], 1080)
        ?: thumbAtLeast(header["foregroundThumbnail"]["musicThumbnailRenderer"]["thumbnail"]["thumbnails"], 1080)
    val subscribers = textOf(header["subscriptionButton"]["subscribeButtonRenderer"]["subscriberCountText"])
        ?.let { if (it.endsWith("subscribers")) it else "$it subscribers" }
    val monthly = textOf(header["monthlyListenerCount"])?.replace("monthly audience", "monthly listeners")
    var about = textOf(header["description"])
    var views: String? = null
    var songs = emptyList<Song>()
    var plays = emptyMap<String, String>()
    var albums = emptyList<PageLink>()
    var singlesEps = emptyList<PageLink>()
    var fans = emptyList<PageLink>()

    val sections = root["contents"]["singleColumnBrowseResultsRenderer"]["tabs"][0]["tabRenderer"]["content"]["sectionListRenderer"]["contents"]
    for (section in sections.list) {
        val shelf = section["musicShelfRenderer"]
        if (shelf != null) {
            val title = textOf(shelf["title"])?.lowercase().orEmpty()
            if ("song" in title && songs.isEmpty()) {
                val found = shelf["contents"].list.mapNotNull { row ->
                    val r = row["musicResponsiveListItemRenderer"] ?: return@mapNotNull null
                    val cols = r["flexColumns"].list.map { textOf(it["musicResponsiveListItemFlexColumnRenderer"]["text"]) }
                    val id = r["playlistItemData"]["videoId"].text
                    val song = songOf(
                        id, cols.getOrNull(0), cols.getOrNull(1).orEmpty(),
                        cols.firstNotNullOfOrNull { c -> c?.takeIf { Regex("""^\d+:\d\d(:\d\d)?$""").matches(it) } }?.let(::parseClock) ?: 0,
                        thumbAtLeast(r["thumbnail"]["musicThumbnailRenderer"]["thumbnail"]["thumbnails"], 544),
                    ) ?: return@mapNotNull null
                    song to cols.firstOrNull { it != null && ("plays" in it || "views" in it) }
                }
                songs = found.map { it.first }.distinctBy { it.id }
                plays = found.mapNotNull { (s, p) -> p?.let { s.id to it } }.toMap()
            }
            continue
        }
        val aboutShelf = section["musicDescriptionShelfRenderer"]
        if (aboutShelf != null) {
            textOf(aboutShelf["description"])?.let { about = it }
            views = textOf(aboutShelf["subheader"])?.let(::compactViews)
            continue
        }
        val carousel = section["musicCarouselShelfRenderer"] ?: continue
        val title = textOf(carousel["header"]["musicCarouselShelfBasicHeaderRenderer"]["title"])?.lowercase().orEmpty()
        val items = carousel["contents"].list
        when {
            title == "albums" -> albums = items.mapNotNull { shelfLink(it, SearchType.ALBUMS, name, "Album") }.distinctBy { it.url }
            "single" in title || title == "eps" -> singlesEps = items.mapNotNull { shelfLink(it, SearchType.ALBUMS, name, null) }.distinctBy { it.url }
            "fans might also like" in title -> fans = items.mapNotNull { shelfLink(it, SearchType.ARTISTS, "", null) }.distinctBy { it.url }
        }
    }
    // the newest release by year across both shelves; a single/EP wins a tie, as it is usually the later word that year
    val latest = (singlesEps + albums).filter { it.year != null }.maxByOrNull { it.year!! }
    return PageContent(
        name, "", "Artist", photo, songs, albums,
        about = about, subscribers = subscribers, monthlyListeners = monthly, views = views,
        singlesEps = singlesEps, fansAlsoLike = fans, latestRelease = latest, songPlays = plays,
    )
}
