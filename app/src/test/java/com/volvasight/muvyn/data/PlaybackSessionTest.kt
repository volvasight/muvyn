package com.volvasight.muvyn.data

import com.volvasight.muvyn.data.source.PlaybackSession
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PlaybackSessionTest {
    private val now = 1_000_000_000_000L
    private fun prefs(session: String? = null, expiresIn: Long = 0) = MemoryPrefs().also {
        if (session != null) it.edit().putString("session", session).putLong("expires", now / 1000 + expiresIn).apply()
    }
    private fun session(server: MockWebServer, prefs: Prefs, token: suspend () -> String?) =
        PlaybackSession(OkHttpClient(), prefs, token, server.url("/session").toString(), now = { now })
    private fun reply(session: String, expiresIn: Long = 10_800) =
        MockResponse().setBody("""{"session":"$session","expires":${now / 1000 + expiresIn}}""")

    @Test fun aFreshPassIsUsedWithoutACheck() = runBlocking {
        val server = MockWebServer().apply { start() }
        var asked = 0
        assertEquals("abc", session(server, prefs("abc", 7200)) { asked++; "t" }.get())
        assertEquals(0, asked)
        assertEquals(0, server.requestCount)
        server.shutdown()
    }

    @Test fun anOldPassIsRenewed() = runBlocking {
        val server = MockWebServer().apply { enqueue(reply("new")); start() }
        val p = prefs("abc", 1000)
        assertEquals("new", session(server, p) { "t1" }.get())
        assertEquals("""{"token":"t1"}""", server.takeRequest().body.readUtf8())
        assertEquals("new", p.getString("session", null))
        server.shutdown()
    }

    @Test fun oneCheckForManyCallers() = runBlocking {
        val server = MockWebServer().apply { enqueue(reply("new")); start() }
        val gate = CompletableDeferred<String?>()
        var asked = 0
        val s = session(server, prefs()) { asked++; gate.await() }
        val a = async { s.get() }
        val b = async { s.get() }
        delay(200)
        gate.complete("t")
        assertEquals(listOf("new", "new"), listOf(a.await(), b.await()))
        assertEquals(1, asked)
        server.shutdown()
    }

    @Test fun theCheckOutlivesACallerThatGivesUp() = runBlocking {
        val server = MockWebServer().apply { enqueue(reply("new")); start() }
        val gate = CompletableDeferred<String?>()
        var asked = 0
        val s = session(server, prefs()) { asked++; gate.await() }
        val first = async { s.get() }
        delay(200)
        first.cancel()
        gate.complete("t")
        assertEquals("new", s.get())
        assertEquals(1, asked)
        server.shutdown()
    }

    @Test fun noCheckPossibleMeansNoPass() = runBlocking {
        val server = MockWebServer().apply { start() }
        var asked = 0
        val s = session(server, prefs()) { asked++; null }
        assertNull(s.get())
        assertNull(s.get())
        assertEquals(1, asked)
        assertEquals(0, server.requestCount)
        server.shutdown()
    }

    @Test fun notEnforcedSendsNothing() = runBlocking {
        val server = MockWebServer().apply { enqueue(MockResponse().setBody("""{"session":"","expires":0}""")); start() }
        val s = session(server, prefs()) { "t" }
        assertNull(s.get())
        assertNull(s.get())
        assertEquals(1, server.requestCount)
        server.shutdown()
    }

    @Test fun dropForgetsOnlyThatPass() {
        val s = session(MockWebServer(), prefs("abc", 7200)) { null }
        s.drop("old")
        assertTrue(s.isFresh())
        assertEquals("abc", s.current())
        assertEquals((now / 1000 + 7200) * 1000, s.expiresAtMs())
        s.drop("abc")
        assertFalse(s.isFresh())
        assertNull(s.current())
    }
}
