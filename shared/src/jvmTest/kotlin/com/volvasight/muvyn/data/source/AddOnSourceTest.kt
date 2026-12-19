package com.volvasight.muvyn.data.source

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

class AddOnSourceTest {
    private val song = Song("yt1", "Midnight Ferry", "The Low Tides", 200, null)
    private var search: () -> MockResponse = { MockResponse().setBody("""{"tracks":[{"id":"t1","title":"Midnight Ferry","artist":"The Low Tides","duration":201}]}""") }
    private var stream: (RecordedRequest) -> MockResponse = { MockResponse().setBody("""{"url":"${server.url("/file/t1")}","codec":"flac"}""") }
    private var file: (RecordedRequest) -> MockResponse = { MockResponse().setResponseCode(206).setHeader("Content-Range", "bytes 0-3/40000000").setBody(Buffer().writeUtf8("fLaC")) }
    private val asked = CopyOnWriteArrayList<RecordedRequest>()
    private val server = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                asked += request
                val p = request.path.orEmpty()
                return when {
                    p.startsWith("/search") -> search()
                    p.startsWith("/stream/") -> stream(request)
                    p.startsWith("/file/") -> file(request)
                    p.startsWith("/m.mpd") -> MockResponse().setBody(playlist)
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        start()
    }
    private var clock = 1_000L
    private val hifi = AddOn("hifi-box", server.url("/").toString().trimEnd('/'), "Hi-Fi Box")
    private val source = AddOnSource(OkHttpClient(), hifi, { clock })

    @After fun stop() = server.shutdown()

    private fun paths() = asked.map { it.path.orEmpty().substringBefore('?') }

    @Test fun findsALosslessCopy() = runBlocking {
        val found = source.find(song)!!
        assertEquals("addon-hifi-box", found.origin)
        assertEquals("audio/flac", found.mimeType)
        assertEquals(1592, found.bitrateKbps)
        assertEquals(AddOnStatus.Working, source.status.value)
        assertEquals("HI_RES_LOSSLESS", asked.first { it.path!!.startsWith("/stream/t1") }.requestUrl!!.queryParameter("quality"))
        assertEquals("bytes=0-3", asked.first { it.path!!.startsWith("/file/") }.getHeader("Range"))
    }

    @Test fun highestQualityFirstWithFallback() = runBlocking {
        stream = { r ->
            when (r.requestUrl!!.queryParameter("quality")) {
                "HI_RES_LOSSLESS" -> MockResponse().setBody("{\"url\":\"${server.url("/file/t1")}\",\"encrypted\":true}")
                "max" -> MockResponse().setResponseCode(404)
                else -> MockResponse().setBody("{\"url\":\"${server.url("/file/t1")}\",\"codec\":\"flac\"}")
            }
        }
        assertNotNull(source.find(song))
        assertEquals(listOf("HI_RES_LOSSLESS", "max", "LOSSLESS"),
            asked.filter { it.path!!.startsWith("/stream/") }.map { it.requestUrl!!.queryParameter("quality") })
    }

    @Test fun manifestQualitiesAreAskedHighestFirstAsWritten() = runBlocking {
        val named = AddOnSource(OkHttpClient(), hifi.copy(qualities = listOf("FLAC", "Lossless", "Hi-Res")), { clock })
        stream = { r ->
            if (r.requestUrl!!.queryParameter("quality") == "Hi-Res") MockResponse().setBody("{\"url\":\"${server.url("/file/t1")}\"}")
            else MockResponse().setBody("{\"url\":\"${server.url("/file/t1")}\",\"encrypted\":true}")
        }
        assertNotNull(named.find(song))
        assertEquals(listOf("Hi-Res"), asked.filter { it.path!!.startsWith("/stream/") }.map { it.requestUrl!!.queryParameter("quality") })
        assertEquals(listOf("Hi-Res", "Lossless", "FLAC"), addOnQualityOrder(listOf("FLAC", "Lossless", "Hi-Res")))
        assertEquals(listOf("max", "lossless"), addOnQualityOrder(listOf("lossless", "max")))
    }

    @Test fun theNextCandidateIsTriedWhenTheFirstIsNotFlac() = runBlocking {
        search = { MockResponse().setBody("{\"tracks\":[{\"id\":\"t1\",\"title\":\"Midnight Ferry\",\"artist\":\"The Low Tides\",\"duration\":201},{\"id\":\"t2\",\"title\":\"Midnight Ferry\",\"artist\":\"The Low Tides\",\"duration\":200}]}") }
        stream = { r -> MockResponse().setBody("{\"url\":\"${server.url("/file/" + r.path!!.substringAfter("/stream/").substringBefore("?"))}\"}") }
        file = { r ->
            if (r.path!!.startsWith("/file/t1")) MockResponse().setResponseCode(206).setBody(Buffer().writeUtf8("ID3\u0003...."))
            else MockResponse().setResponseCode(206).setHeader("Content-Range", "bytes 0-3/40000000").setBody(Buffer().writeUtf8("fLaC"))
        }
        val found = source.find(song)!!
        assertTrue(found.url.endsWith("/file/t2"))
    }

    private var playlist = ""

    @Test fun takesADashPlaylistOfFlac() = runBlocking {
        playlist = mpd("https://cdn.example/t1")
        stream = { MockResponse().setBody("""{"url":"${server.url("/m.mpd")}","format":"dash","manifest":"dash","codec":"flac","encrypted":false}""") }
        val found = source.find(song)!!
        assertTrue(found.isDash)
        assertEquals(DASH_MIME, found.mimeType)
        assertEquals(1011, found.bitrateKbps)
        assertEquals(AddOnStatus.Working, source.status.value)
    }

    @Test fun aPlaylistIsKnownByItsFirstBytesToo() = runBlocking {
        playlist = mpd("https://cdn.example/t1")
        stream = { MockResponse().setBody("""{"url":"${server.url("/m.mpd")}"}""") }
        assertTrue(source.find(song)!!.isDash)
    }

    @Test fun aLossyDashPlaylistIsNoMatch() = runBlocking {
        playlist = mpd("https://cdn.example/t1", codecs = "mp4a.40.2")
        stream = { MockResponse().setBody("""{"url":"${server.url("/m.mpd")}","format":"dash"}""") }
        assertNull(source.find(song))
        assertEquals(AddOnStatus.NoMatch, source.status.value)
    }

    @Test fun previewIsRefused() = runBlocking {
        search = { MockResponse().setBody("""{"tracks":[{"id":"t1","title":"Midnight Ferry","artist":"The Low Tides","duration":30}]}""") }
        assertNull(source.find(song))
        assertEquals(AddOnStatus.NoMatch, source.status.value)
        assertEquals(listOf("/search"), paths())
    }

    @Test fun notFlacIsRefused() = runBlocking {
        file = { MockResponse().setResponseCode(206).setBody(Buffer().writeUtf8("ID3\u0003....")) }
        assertNull(source.find(song))
        val hls = AddOnSource(OkHttpClient(), hifi, { clock })
        file = { MockResponse().setResponseCode(206).setBody("#EXTM3U\n#EXT-X-VERSION:3") }
        assertNull(hls.find(song))
        val noRange = AddOnSource(OkHttpClient(), hifi, { clock })
        file = { MockResponse().setResponseCode(200).setBody(Buffer().writeUtf8("fLaC and the whole file")) }
        assertNull(noRange.find(song))
    }

    @Test fun encryptedIsRefused() = runBlocking {
        stream = { MockResponse().setBody("""{"url":"${server.url("/file/t1")}","encrypted":true}""") }
        assertNull(source.find(song))
        assertFalse(paths().contains("/file/t1"))
    }

    @Test fun emptyCleanTitleIsRefused() = runBlocking {
        assertNull(source.find(song.copy(id = "yt2", title = "【】")))
        assertTrue(asked.isEmpty())
    }

    @Test fun htmlAnswerIsNoMatch() = runBlocking {
        search = { MockResponse().setBody("<html><body>Sign in to the Wi-Fi</body></html>") }
        assertNull(source.find(song))
        assertEquals(AddOnStatus.NoMatch, source.status.value)
    }

    @Test fun threeSongsFailingSkipForThreeMinutes() = runBlocking {
        search = { MockResponse().setResponseCode(500) }
        repeat(3) { assertNull(source.find(song.copy(id = "yt-$it"))) }
        assertEquals(AddOnStatus.NotAnswering(clock + 180_000), source.status.value)
        assertTrue(source.skipped())
        val before = asked.size
        assertNull(source.find(song))
        assertEquals(before, asked.size)
        clock += 180_001
        assertFalse(source.skipped())
        source.find(song)
        assertEquals(before + 1, asked.size)
    }

    @Test fun oneSongFailingAgainIsOneFailure() = runBlocking {
        search = { MockResponse().setResponseCode(500) }
        repeat(5) { assertNull(source.find(song)) }
        assertFalse(source.skipped())
        assertNull(source.find(song.copy(id = "yt-b")))
        assertNull(source.find(song.copy(id = "yt-c")))
        assertTrue(source.skipped())
    }

    @Test fun slowIsNotAFailure() = runBlocking {
        val slow = AddOnSource(OkHttpClient(), hifi, { clock }, limitMs = 100)
        search = { MockResponse().setBody("""{"tracks":[]}""").setHeadersDelay(1, java.util.concurrent.TimeUnit.SECONDS) }
        repeat(3) { assertNull(slow.find(song.copy(id = "yt-$it"))) }
        assertFalse(slow.skipped())
        assertEquals(AddOnStatus.Unknown, slow.status.value)
    }

    @Test fun sendsNothingExtra() = runBlocking {
        source.find(song)
        val r = asked.first()
        val own = r.headers.names().map { it.lowercase() }.toSet() - setOf("host", "connection", "accept-encoding")
        assertEquals(setOf("user-agent"), own)
        assertTrue(r.getHeader("User-Agent")!!.startsWith("MUVYN/"))
        assertEquals("midnight ferry The Low Tides", r.requestUrl!!.queryParameter("q"))
        assertEquals(setOf("q"), r.requestUrl!!.queryParameterNames)
    }

    @Test fun sameSongIsAskedOnce() = runBlocking {
        val both = listOf(async { source.find(song) }, async { source.find(song) }).awaitAll()
        assertNotNull(both[0]); assertEquals(both[0], both[1])
        assertEquals(1, paths().count { it == "/search" })
        source.find(song)
        assertEquals(1, paths().count { it == "/search" })
    }
}
