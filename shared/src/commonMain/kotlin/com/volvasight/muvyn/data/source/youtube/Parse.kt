package com.volvasight.muvyn.data.source.youtube

import com.volvasight.muvyn.data.source.ResolvedStream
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
