package com.volvasight.muvyn.data.source.youtube

import com.volvasight.muvyn.data.source.MusicSource
import com.volvasight.muvyn.data.source.NoAudioException
import com.volvasight.muvyn.data.source.PageContent
import com.volvasight.muvyn.data.source.PageLink
import com.volvasight.muvyn.data.source.SearchType
import com.volvasight.muvyn.data.source.ResolvedStream
import com.volvasight.muvyn.data.source.Song
import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** YouTube's own app API (InnerTube), no account needed. Network errors are thrown, not turned into empty results. */
class YouTubeSource(private val client: HttpClient, private val clients: List<YtClient> = YT_CLIENTS) : MusicSource {
    private val webRemix = YtClient("WEB_REMIX", "1.20260707.12.00", 67, "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140.0.0.0 Safari/537.36", emptyMap())

    override suspend fun search(query: String): List<Song> =
        parseSearch(call("https://music.youtube.com/youtubei/v1/search?prettyPrint=false", webRemix) {
            put("query", query); put("params", SONGS_FILTER)
        })

    /**
     * An artist page from one browse call. Browse is the only InnerTube call the app makes for pages and shelves:
     * search and playback stay with the source they already use, so a browse that fails can fall back (the artist
     * screen) or hide its shelf (Home) without touching either. A link with no channel id in it (an @handle)
     * throws, and the caller handles it the same way.
     */
    override suspend fun artistPage(link: PageLink): PageContent {
        if (link.type != SearchType.ARTISTS) error("InnerTube browse is for artist pages only")
        val browseId = artistBrowseId(link.url) ?: error("no channel id in ${link.url}")
        return parseArtistBrowse(call("https://music.youtube.com/youtubei/v1/browse?prettyPrint=false", webRemix) {
            put("browseId", browseId)
        }, link.name.removeSuffix(" - Topic"))
    }

    /** The same browse, asked for Home's shelves: no fallback behind it, so a failure is the caller's to hide. */
    override suspend fun browseArtist(link: PageLink): PageContent = artistPage(link)

    /**
     * Indonesia's top songs from one charts browse call: the country is named both as the client's region and as
     * the charts page's own country choice, so the answer is Indonesia's chart wherever the listener is.
     */
    override suspend fun trendingSongs(): List<Song> =
        parseCharts(call("https://music.youtube.com/youtubei/v1/browse?prettyPrint=false", webRemix, gl = "ID") {
            put("browseId", "FEmusic_charts")
            put("formData", buildJsonObject {
                put("selectedValues", kotlinx.serialization.json.buildJsonArray { add(kotlinx.serialization.json.JsonPrimitive("ID")) })
            })
        })

    override suspend fun related(song: Song): List<Song> =
        parseNext(call("https://music.youtube.com/youtubei/v1/next?prettyPrint=false", webRemix) {
            put("videoId", song.id); put("playlistId", "RDAMVM${song.id}"); put("isAudioOnly", true)
        }).filter { it.id != song.id }

    override suspend fun resolve(song: Song, low: Boolean): ResolvedStream {
        if (visitor == null) try {
            call("https://www.youtube.com/youtubei/v1/visitor_id?prettyPrint=false", clients.first()) {}
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // without a visitor id the player call still works, YouTube just bot-checks more often
        }
        var last = "no client answered"
        for (c in clients) {
            val stream = try {
                parsePlayer(call("https://www.youtube.com/youtubei/v1/player?prettyPrint=false", c) {
                    put("videoId", song.id); put("contentCheckOk", true); put("racyCheckOk", true)
                }, low)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // a refused or broken client is skipped; only when all fail does the song count as having no audio
                last = "${c.name}: ${e.message}"; null
            }
            if (stream != null) return stream
        }
        if ("LOGIN_REQUIRED" in last) visitor = null // a flagged id stays flagged; the next song asks for a fresh one
        throw NoAudioException("no audio for ${song.id} ($last)")
    }

    private suspend fun call(url: String, c: YtClient, gl: String = "US", body: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit): JsonElement {
        val res = client.post(url) {
            header(HttpHeaders.UserAgent, c.userAgent)
            header("X-YouTube-Client-Name", c.id.toString())
            header("X-YouTube-Client-Version", c.version)
            visitor?.let { header("X-Goog-Visitor-Id", it) }
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject {
                put("context", buildJsonObject {
                    put("client", buildJsonObject {
                        put("clientName", c.name); put("clientVersion", c.version); put("hl", "en"); put("gl", gl)
                        visitor?.let { put("visitorData", it) }
                        // numbers stay numbers (androidSdkVersion), the rest is text
                        c.extra.forEach { (k, v) -> put(k, v.toIntOrNull()?.let { JsonPrimitive(it) } ?: JsonPrimitive(v)) }
                    })
                })
                body()
            }.toString())
        }
        if (!res.status.isSuccess()) throw IllegalStateException("YouTube answered ${res.status.value}")
        return Json.parseToJsonElement(res.bodyAsText()).also { r ->
            // YouTube hands out a visitor id in every answer; sending it back (header and body) is what a real app does
            if (visitor == null) visitor = ((r as? JsonObject)?.get("responseContext") as? JsonObject)?.get("visitorData")?.let { (it as? JsonPrimitive)?.content }
        }
    }

    private var visitor: String? = null

    private companion object {
        const val SONGS_FILTER = "EgWKAQIIAWoKEAkQBRAKEAMQBA%3D%3D"
    }
}

/** The channel id an artist link carries (`…/channel/UC…` or `…/browse/UC…`); null for an @handle or anything else. */
internal fun artistBrowseId(url: String): String? =
    Regex("""(?:channel|browse)/(UC[A-Za-z0-9_-]+)""").find(url)?.groupValues?.get(1)
