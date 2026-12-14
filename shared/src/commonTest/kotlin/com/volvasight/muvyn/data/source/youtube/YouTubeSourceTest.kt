package com.volvasight.muvyn.data.source.youtube

import com.volvasight.muvyn.data.source.NoAudioException
import com.volvasight.muvyn.data.source.Song
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class YouTubeSourceTest {
    private val json = headersOf(HttpHeaders.ContentType, "application/json")
    private val song = Song("4D7u5KF7SP8", "Get Lucky", "Daft Punk", 370, null)

    private fun fmt(mime: String, bitrate: Int, url: String? = "https://x.example/v?expire=1796810468&itag=$bitrate") =
        """{"mimeType":"$mime; codecs=\"x\"","bitrate":$bitrate${if (url != null) ""","url":"$url"""" else ""}}"""

    private fun player(formats: List<String>, hls: String? = null) =
        """{"playabilityStatus":{"status":"OK"},"streamingData":{"adaptiveFormats":[${formats.joinToString(",")}]${if (hls != null) ""","hlsManifestUrl":"$hls"""" else ""}}}"""

    private fun source(clients: List<YtClient> = YT_CLIENTS, handler: (HttpRequestData) -> String): Pair<YouTubeSource, MutableList<HttpRequestData>> {
        val seen = mutableListOf<HttpRequestData>()
        val engine = MockEngine { req -> seen += req; respond(handler(req), HttpStatusCode.OK, json) }
        return YouTubeSource(HttpClient(engine), clients) to seen
    }

    @Test fun search_parsesSongRows() = runTest {
        val (src, _) = source { SEARCH_JSON }
        val first = src.search("daft punk get lucky").first()
        assertEquals("4D7u5KF7SP8", first.id)
        assertTrue(first.title.isNotBlank() && first.artist.isNotBlank())
        assertEquals("Daft Punk, Pharrell Williams & Nile Rodgers", first.artist)
        assertEquals(370, first.durationSec)
        assertTrue(first.thumbnailUrl!!.startsWith("https://"))
    }

    @Test fun resolve_picksBestM4a() = runTest {
        val body = player(listOf(fmt("audio/mp4", 128000), fmt("audio/webm", 160000), fmt("audio/mp4", 48000)))
        val (src, _) = source { body }
        val best = src.resolve(song, low = false)
        assertTrue(best.mimeType.startsWith("audio/mp4"))
        assertEquals(128, best.bitrateKbps)
        assertEquals(48, src.resolve(song, low = true).bitrateKbps)
    }

    @Test fun resolve_ignoresFormatsWithoutUrl() = runTest {
        val (src, _) = source { player(listOf(fmt("audio/mp4", 128000, url = null), fmt("audio/mp4", 48000))) }
        assertEquals(48, src.resolve(song).bitrateKbps)
    }

    @Test fun resolve_fallsBackToNextClient() = runTest {
        val (src, seen) = source { req ->
            if (req.headers["X-YouTube-Client-Name"] == YT_CLIENTS[0].id.toString()) PLAYER_REFUSED_JSON
            else player(listOf(fmt("audio/mp4", 128000)))
        }
        val s = src.resolve(song)
        assertEquals(128, s.bitrateKbps)
        assertEquals(2, seen.count { it.url.encodedPath.endsWith("/player") })
    }

    @Test fun resolve_acceptsHlsWhenNoM4a() = runTest {
        val hls = "https://manifest.example/api/manifest/hls_variant/expire/1796810468/file/index.m3u8"
        val (src, _) = source { player(listOf(fmt("audio/webm", 160000)), hls) }
        val s = src.resolve(song)
        assertEquals(hls, s.url)
        assertEquals("application/x-mpegURL", s.mimeType)
    }

    @Test fun allClientsFail_throwsNoAudio() = runTest {
        val (src, seen) = source { PLAYER_REFUSED_JSON }
        assertFailsWith<NoAudioException> { src.resolve(song) }
        assertEquals(YT_CLIENTS.size, seen.count { it.url.encodedPath.endsWith("/player") })
    }

    @Test fun resolve_realFixture() = runTest {
        val (src, _) = source { PLAYER_OK_JSON }
        val s = src.resolve(song)
        assertEquals(137, s.bitrateKbps)
        assertEquals(1796810468L * 1000, s.expiresAtMs)
    }

    @Test fun resolve_expiry() = runTest {
        val (src, _) = source { player(listOf(fmt("audio/mp4", 128000, "https://x.example/v?a=1&expire=1234567&b=2"))) }
        assertEquals(1234567L * 1000, src.resolve(song).expiresAtMs)
    }

    @Test fun related_parsesNextQueue() = runTest {
        val (src, seen) = source { NEXT_JSON }
        val list = src.related(song)
        assertTrue(list.isNotEmpty())
        assertFalse(list.any { it.id == song.id })
        assertTrue(seen.single().body.toString().isNotEmpty())
    }

    @Test fun search_networkError_throws() = runTest {
        val src = YouTubeSource(HttpClient(MockEngine { throw IllegalStateException("offline") }))
        assertFailsWith<IllegalStateException> { src.search("x") }
    }
    @Test fun resolve_sendsVisitorIdBack() = runTest {
        val ok = player(listOf(fmt("audio/mp4", 128000)))
        val (src, seen) = source { req -> if (req.url.encodedPath.endsWith("/visitor_id")) """{"responseContext":{"visitorData":"VID1"}}""" else ok }
        src.resolve(song)
        src.resolve(song)
        assertEquals(1, seen.count { it.url.encodedPath.endsWith("/visitor_id") })
        assertTrue(seen.filter { it.url.encodedPath.endsWith("/player") }.all { it.headers["X-Goog-Visitor-Id"] == "VID1" })
    }
}
