package com.volvasight.muvyn.data.source

import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AddOnUrlPolicyTest {
    private val public = "https://addon.example.com".toHttpUrl()
    private val home = "http://192.168.1.20:8080".toHttpUrl()

    @Test fun aPublicAddOnMayPointAtPublicHttps() {
        assertTrue(addOnUrlAllowed(public, "https://cdn.example.com/song.flac"))
        assertTrue(addOnUrlAllowed(public, "/song.flac".let { public.resolve(it)!! }))
    }

    @Test fun aPublicAddOnMayNotPointIntoTheHomeNetwork() {
        for (link in listOf(
            "https://192.168.1.1/admin", "https://10.0.0.5/x", "https://172.16.0.9/x", "https://127.0.0.1/x",
            "https://localhost/x", "https://169.254.1.1/x", "https://[::1]/x", "https://[fe80::1]/x",
            "https://[fd00::1]/x", "https://nas.local/x", "https://100.64.0.1/x",
        )) assertFalse(link, addOnUrlAllowed(public, link))
    }

    @Test fun plainHttpOnlyBackToAHomeAddOnItself() {
        assertTrue(addOnUrlAllowed(home, "http://192.168.1.20:9000/song.flac"))
        assertFalse(addOnUrlAllowed(home, "http://192.168.1.21/song.flac"))
        assertFalse(addOnUrlAllowed(home, "http://cdn.example.com/song.flac"))
        assertFalse(addOnUrlAllowed(public, "http://addon.example.com/song.flac"))
        // a home add-on may still hand out a public https copy
        assertTrue(addOnUrlAllowed(home, "https://cdn.example.com/song.flac"))
    }

    @Test fun otherSchemesAreRefused() {
        for (link in listOf("file:///etc/passwd", "content://media/external/audio/1", "ftp://example.com/x", "javascript:alert(1)"))
            assertFalse(link, addOnUrlAllowed(public, link))
    }

    @Test fun privateHostsAreKnown() {
        for (host in listOf("192.168.0.1", "10.1.2.3", "172.31.255.1", "127.0.0.1", "169.254.0.1", "localhost", "x.local", "::1", "fe80::1", "fd12::1", "::ffff:192.168.1.1"))
            assertTrue(host, isPrivateOrLocalHost(host))
        for (host in listOf("8.8.8.8", "172.32.0.1", "cdn.example.com", "2606:4700:4700::1111", "::ffff:8.8.8.8"))
            assertFalse(host, isPrivateOrLocalHost(host))
    }

    @Test fun aPublicPlaylistMayNotSendItsPartsIntoTheHomeNetwork() {
        assertNull(parseDash(mpd("https://192.168.1.1/x"), "https://addon.example.com/m.mpd"))
        assertNull(parseDash(mpd("http://192.168.1.1/x"), "https://addon.example.com/m.mpd"))
        assertNull(parseDash(mpd("file:///etc"), "https://addon.example.com/m.mpd"))
        // the same parts from a home playlist, and public parts from a public one, are fine
        assertTrue(parseDash(mpd("http://192.168.1.20/x"), "http://192.168.1.20/m.mpd") != null)
        assertTrue(parseDash(mpd("https://cdn.example.com/x"), "https://addon.example.com/m.mpd") != null)
    }

    /** A redirect is the add-on's word too: http to another host than the home add-on's own is not followed. */
    @Test fun aRedirectToAnotherHostIsNotFollowed() = runBlocking {
        val other = MockWebServer().apply { enqueue(MockResponse().setBody("""{"tracks":[]}""")); start() }
        val server = MockWebServer().apply {
            enqueue(MockResponse().setResponseCode(302).setHeader("Location", "http://127.0.0.1:${other.port}/search"))
            start()
        }
        try {
            val source = AddOnSource(OkHttpClient(), AddOn("home-box", server.url("/").toString().trimEnd('/'), "Home Box"))
            assertNull(source.find(Song("yt1", "Midnight Ferry", "The Low Tides", 200, null)))
            assertEquals(0, other.requestCount)
        } finally {
            server.shutdown(); other.shutdown()
        }
    }
}
