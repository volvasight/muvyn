package com.volvasight.muvyn.data

import com.volvasight.muvyn.data.source.HifiSource
import com.volvasight.muvyn.data.source.Song
import com.volvasight.muvyn.data.source.parseHifiManifestLink
import com.volvasight.muvyn.data.source.parseHifiResults
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Base64

private val creep = Song("yt", "Creep", "Radiohead", 238, null)

private fun searchAnswer() = """{"version":"2.6","data":{"items":[
    {"id":9,"title":"Creep","duration":238,"allowStreaming":true,"streamReady":true,"audioQuality":"HI_RES_LOSSLESS",
     "artist":{"name":"Radiohead"},"artists":[{"name":"Radiohead"}],"album":{"title":"Pablo Honey"},
     "mediaMetadata":{"tags":["LOSSLESS","HIRES_LOSSLESS"]}}]}}"""

private fun b64(s: String): String = Base64.getEncoder().encodeToString(s.toByteArray())

private fun trackAnswer(server: MockWebServer, presentation: String = "FULL", quality: String = "HI_RES_LOSSLESS"): String {
    val manifest = b64("""{"mimeType":"audio/flac","codecs":"flac","encryptionType":"NONE","urls":["${server.url("/file.flac")}"]}""")
    return """{"version":"2.0","data":{"trackId":9,"assetPresentation":"$presentation","audioQuality":"$quality",
        "manifestMimeType":"application/vnd.tidal.bts","manifest":"$manifest","bitDepth":24,"sampleRate":96000}}"""
}

private fun mpd(server: MockWebServer) = """<?xml version="1.0" encoding="UTF-8"?>
<MPD xmlns="urn:mpeg:dash:schema:mpd:2011" type="static" mediaPresentationDuration="PT3M58S">
<Period id="0"><AdaptationSet id="0" contentType="audio" mimeType="audio/mp4" segmentAlignment="true">
<Representation id="0" codecs="flac" bandwidth="1667553" audioSamplingRate="96000">
<SegmentTemplate timescale="96000" initialization="${server.url("/init.mp4")}" media="${server.url("/part-\$Number\$.mp4")}" startNumber="1">
<SegmentTimeline><S d="384000" r="59"/></SegmentTimeline>
</SegmentTemplate></Representation></AdaptationSet></Period></MPD>"""

/** One instance answering search/track/file (and DASH when [dash]), or failing everything when [dead]. */
private fun instance(dead: Boolean = false, presentation: String = "FULL", dash: Boolean = false, empty: Boolean = false): MockWebServer {
    val server = MockWebServer()
    server.dispatcher = object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse {
            if (dead) return MockResponse().setResponseCode(500)
            val path = request.path.orEmpty()
            return when {
                path.startsWith("/search/") -> MockResponse().setBody(if (empty) """{"data":{"items":[]}}""" else searchAnswer())
                path.startsWith("/trackManifests/") -> MockResponse().setBody(
                    """{"data":{"data":{"id":"9","type":"trackManifests","attributes":{"trackPresentation":"FULL",
                        "uri":"${server.url("/manifest.mpd")}","formats":["FLAC_HIRES","FLAC"]}}}}""",
                )
                path.startsWith("/track/") -> MockResponse().setBody(
                    if (dash) """{"data":{"trackId":9,"assetPresentation":"FULL","audioQuality":"HI_RES_LOSSLESS",
                        "manifestMimeType":"application/dash+xml","manifest":"${b64(mpd(server))}","bitDepth":24,"sampleRate":96000}}"""
                    else trackAnswer(server, presentation),
                )
                path.startsWith("/manifest.mpd") -> MockResponse().setBody(mpd(server))
                path.startsWith("/file.flac") -> MockResponse().setResponseCode(206)
                    .setHeader("Content-Range", "bytes 0-3/29390678").setBody(Buffer().writeUtf8("fLaC...."))
                else -> MockResponse().setResponseCode(404)
            }
        }
    }
    server.start()
    return server
}

private fun source(vararg servers: MockWebServer) =
    HifiSource(OkHttpClient(), servers.map { it.url("/").toString().trimEnd('/') }, now = { 1_000L })

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HifiTest {
    @Test fun readsTheSearchAnswer() {
        val r = parseHifiResults(searchAnswer()).single()
        assertEquals(listOf("9", "Creep", listOf("Radiohead"), 238L, true), listOf(r.id, r.title, r.artists, r.durationSec, r.playable))
        assertEquals(emptyList<Any>(), parseHifiResults("{}"))
        assertNull(parseHifiManifestLink("""{"data":{"data":{"attributes":{"trackPresentation":"PREVIEW","uri":"https://x.example/m.mpd","formats":["FLAC"]}}}}"""))
    }

    @Test fun findsTheFullFlacWithItsBitDepthAndRate() = runBlocking {
        val server = instance()
        val found = source(server).find(creep)!!
        assertEquals("audio/flac", found.mimeType)
        assertEquals("hifi", found.origin)
        assertTrue(found.fromHifi)
        assertEquals(24, found.bitDepth)
        assertEquals(96000, found.sampleRateHz)
        assertEquals(987, found.bitrateKbps) // 29,390,678 bytes over 238 s
        server.shutdown()
    }

    @Test fun aDeadInstanceFailsOverToTheNextAndThenRests() = runBlocking {
        val dead = instance(dead = true)
        val alive = instance()
        val s = source(dead, alive)
        assertTrue(s.find(creep) != null)
        val deadAsked = dead.requestCount
        assertTrue(deadAsked > 0)
        // the dead one is left alone for the next song instead of costing it another timeout
        assertTrue(s.find(Song("yt2", "Creep", "Radiohead", 238, null)) != null)
        assertEquals(deadAsked, dead.requestCount)
        dead.shutdown(); alive.shutdown()
    }

    @Test fun whenEveryInstanceIsDeadItFailsQuietlyAndRests() = runBlocking {
        val a = instance(dead = true)
        val b = instance(dead = true)
        val s = source(a, b)
        assertNull(s.find(creep))
        val asked = a.requestCount + b.requestCount
        assertNull(s.find(Song("yt2", "Creep", "Radiohead", 238, null)))
        assertEquals(asked, a.requestCount + b.requestCount) // resting: not asked again at once
        a.shutdown(); b.shutdown()
    }

    @Test fun theNextCandidateIsTriedWhenTheFirstIsAPreview() = runBlocking {
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                return when {
                    path.startsWith("/search/") -> MockResponse().setBody(
                        "{\"data\":{\"items\":[" +
                            "{\"id\":8,\"title\":\"Creep\",\"duration\":238,\"audioQuality\":\"HI_RES_LOSSLESS\",\"artists\":[{\"name\":\"Radiohead\"}],\"album\":{\"title\":\"Pablo Honey\"}}," +
                            "{\"id\":9,\"title\":\"Creep\",\"duration\":238,\"audioQuality\":\"HI_RES_LOSSLESS\",\"artists\":[{\"name\":\"Radiohead\"}],\"album\":{\"title\":\"Pablo Honey\"}}]}}",
                    )
                    path.startsWith("/track/") -> MockResponse().setBody(
                        trackAnswer(server, if (request.requestUrl!!.queryParameter("id") == "8") "PREVIEW" else "FULL"),
                    )
                    path.startsWith("/file.flac") -> MockResponse().setResponseCode(206)
                        .setHeader("Content-Range", "bytes 0-3/29390678").setBody(Buffer().writeUtf8("fLaC...."))
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
        assertEquals(24, source(server).find(creep)!!.bitDepth)
        server.shutdown()
    }

    @Test fun aPreviewIsNeverTaken() = runBlocking {
        val server = instance(presentation = "PREVIEW")
        assertNull(source(server).find(creep))
        server.shutdown()
    }

    @Test fun aDashHiResCopyComesThroughTheManifestLink() = runBlocking {
        val server = instance(dash = true)
        val found = source(server).find(creep)!!
        assertTrue(found.isDash)
        assertEquals("hifi", found.origin)
        assertEquals(1667, found.bitrateKbps)
        assertEquals(24, found.bitDepth)
        server.shutdown()
    }

    @Test fun noMatchIsRememberedForAWhile() = runBlocking {
        val server = instance(empty = true)
        val s = source(server)
        assertNull(s.find(creep))
        assertNull(s.find(creep))
        assertEquals(1, server.requestCount)
        server.shutdown()
    }
}
