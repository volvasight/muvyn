package com.volvasight.muvyn.data

import com.volvasight.muvyn.data.source.Song
import java.io.IOException
import java.net.InetAddress
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.util.concurrent.TimeUnit

class PlaylistLinkTest {
    private lateinit var server: MockWebServer
    private val client = OkHttpClient()

    @Before fun start() { server = MockWebServer().apply { start(InetAddress.getByName("127.0.0.1"), 0) } }
    @After fun stop() { server.shutdown() }

    private val base get() = server.url("").toString().trimEnd('/')
    private fun song(id: String, title: String = "T", artist: String = "A") = Song(id, title, artist, 0, null)

    @Test fun makePostsNameAndNonLocalSongsAndReturnsBaseSlashCode() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(201).setBody("""{"code":"x7Kq2ab"}"""))
        val made = PlaylistLink.make(client, "chill", listOf(song("aaaaaaaaaaa", "One", "Me"), song("local:1")), base)
        assertEquals("$base/x7Kq2ab", made.link)
        val sent = server.takeRequest()
        assertEquals("POST", sent.method)
        assertEquals("/api/lists", sent.path)
        assertEquals("""{"name":"chill","songs":[{"id":"aaaaaaaaaaa","title":"One","artist":"Me"}]}""", sent.body.readUtf8())
    }

    @Test fun makeCountsPhoneFilesInLeft() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"code":"x7Kq2ab"}"""))
        val made = PlaylistLink.make(client, "c", listOf(song("aaaaaaaaaaa"), song("local:1"), song("local:2")), base)
        assertEquals(2, made.left)
    }

    @Test fun makeTrimsNameTitleAndArtistToTheServerLimits() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"code":"x7Kq2ab"}"""))
        PlaylistLink.make(client, "  " + "n".repeat(150), listOf(song("aaaaaaaaaaa", "t".repeat(300), "a".repeat(300))), base)
        val sent = Json.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject
        assertEquals(100, sent["name"]!!.jsonPrimitive.content.length)
        val s = sent["songs"]!!.jsonArray[0].jsonObject
        assertEquals(200, s["title"]!!.jsonPrimitive.content.length)
        assertEquals(200, s["artist"]!!.jsonPrimitive.content.length)
    }

    @Test fun makeDropsSongsBeyond2000AndCountsThemInLeft() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"code":"x7Kq2ab"}"""))
        val made = PlaylistLink.make(client, "c", List(2003) { song("aaaaaaaaaaa") } + song("local:1"), base)
        assertEquals(4, made.left)
        val sent = Json.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject
        assertEquals(2000, sent["songs"]!!.jsonArray.size)
    }

    @Test fun makeTurnsAnHtmlAnswerIntoIOException() = runBlocking {
        server.enqueue(MockResponse().setBody("<html>Wi-Fi login</html>"))
        try { PlaylistLink.make(client, "c", listOf(song("aaaaaaaaaaa")), base); fail() } catch (e: IOException) {}
    }

    @Test fun makeRejectsWrongShapeAndBadCode() = runBlocking {
        for (body in listOf("""{"x":1}""", """{"code":"short"}""", """{"code":"abc/../x"}""", """[1]""")) {
            server.enqueue(MockResponse().setBody(body))
            try { PlaylistLink.make(client, "c", listOf(song("aaaaaaaaaaa")), base); fail(body) } catch (e: IOException) {}
        }
    }

    @Test fun makeWithOnlyPhoneFilesThrows() = runBlocking {
        try {
            PlaylistLink.make(client, "c", listOf(song("local:1")), base)
            fail()
        } catch (e: IllegalArgumentException) {
            assertEquals("None of these songs have a link.", e.message)
        }
    }

    @Test fun makeThrowsIOExceptionOn500() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(500))
        try {
            PlaylistLink.make(client, "c", listOf(song("aaaaaaaaaaa")), base)
            fail()
        } catch (e: IOException) {
            assertEquals("The share server answered 500.", e.message)
        }
    }

    @Test fun openReadsNameAndSongs() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"name":"chill","songs":[{"id":"aaaaaaaaaaa","title":"One","artist":"Me"}]}"""))
        val shared = PlaylistLink.open(client, "x7Kq2ab", base)!!
        assertEquals("/api/lists/x7Kq2ab", server.takeRequest().path)
        assertEquals("chill", shared.name)
        assertEquals(0, shared.phoneFiles)
        assertEquals(Song("aaaaaaaaaaa", "One", "Me", 0, "https://i.ytimg.com/vi/aaaaaaaaaaa/mqdefault.jpg"), shared.songs.single())
    }

    @Test fun openReturnsNullOn404AndOnADroppedConnection() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(404))
        assertNull(PlaylistLink.open(client, "x7Kq2ab", base))
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST))
        assertNull(PlaylistLink.open(client, "x7Kq2ab", base))
    }

    @Test fun openKeepsCancellation() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"name":"c","songs":[]}""").setBodyDelay(300, TimeUnit.MILLISECONDS))
        var outcome: Any? = "not finished"
        val job = launch(Dispatchers.IO) {
            outcome = try { PlaylistLink.open(client, "x7Kq2ab", base) } catch (e: CancellationException) { e }
        }
        server.takeRequest()
        job.cancel()
        job.join()
        assertTrue("open returned instead of throwing: $outcome", outcome is CancellationException)
    }

    @Test fun codeInFindsTheCodeInsideAMessage() {
        val host = PlaylistLink.BASE
        assertEquals("x7Kq2ab", PlaylistLink.codeIn("chill · 450 songs\n$host/x7Kq2ab"))
        assertEquals("x7Kq2ab", PlaylistLink.codeIn("look $host/x7Kq2ab/ ok"))
        assertEquals("x7Kq2ab", PlaylistLink.codeIn("http://muvyn.volvasight.workers.dev/x7Kq2ab"))
        assertEquals("x7Kq2ab", PlaylistLink.codeIn("muvyn.volvasight.workers.dev/x7Kq2ab"))
    }

    @Test fun codeInIgnoresOtherLinks() {
        assertNull(PlaylistLink.codeIn("https://youtu.be/dQw4w9WgXcQ"))
        assertNull(PlaylistLink.codeIn("https://example.com/x7Kq2ab"))
        assertNull(PlaylistLink.codeIn("${PlaylistLink.BASE}/x7Kq2abc"))
        assertNull(PlaylistLink.codeIn("${PlaylistLink.BASE}/short"))
    }

    @Test fun placeholderAndExampleHostsAreNeverFetched() = runBlocking {
        // the placeholder default, example hosts, plain http and junk are all refused before any request
        for (base in listOf(PlaylistLink.BASE, "https://example.com", "https://sub.example.org",
            "https://share.example", "https://placeholder.example.com", "http://share.example.net",
            "not a url", "https://user:pass@share.test", "https://share.test/some/path")) {
            assertFalse(base, PlaylistLink.fetchableBase(base))
            assertNull(base, PlaylistLink.open(client, "x7Kq2ab", base))
        }
        assertEquals(0, server.requestCount)
        // a real https origin and a loopback dev/test server are fine
        assertTrue(PlaylistLink.fetchableBase("https://share.volvasight.dev"))
        assertTrue(PlaylistLink.fetchableBase(base))
        // making a link on the placeholder is refused too
        try {
            PlaylistLink.make(client, "c", listOf(song("aaaaaaaaaaa")))
            fail("make on the placeholder host must be refused")
        } catch (e: IllegalArgumentException) { }
        assertEquals(0, server.requestCount)
    }

    @Test fun openRefusesAnUncheckedCodeWithoutFetching() = runBlocking {
        for (code in listOf("../x", "short", "x7Kq2abc", "x7Kq2a!", "")) {
            assertNull(code, PlaylistLink.open(client, code, base))
        }
        assertEquals(0, server.requestCount)
    }

    @Test fun messageReadsNameCountLinkAndPhoneFilesNote() {
        assertEquals("chill · 450 songs\nL", PlaylistLink.message("chill", 450, PlaylistLink.Made("L", 0)))
        assertEquals("chill · 1 song\nL", PlaylistLink.message("chill", 1, PlaylistLink.Made("L", 0)))
        assertEquals("chill · 2 songs\nL\n1 song on your phone isn't in the link.", PlaylistLink.message("chill", 2, PlaylistLink.Made("L", 1)))
        assertEquals("chill · 2 songs\nL\n3 songs on your phone aren't in the link.", PlaylistLink.message("chill", 2, PlaylistLink.Made("L", 3)))
    }
}
