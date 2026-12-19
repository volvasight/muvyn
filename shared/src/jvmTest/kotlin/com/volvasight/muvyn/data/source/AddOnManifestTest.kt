package com.volvasight.muvyn.data.source

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class AddOnManifestTest {
    @Test fun baseIsTheSameWhateverThePastedForm() {
        listOf(" https://a.example/x/manifest.json ", "https://a.example/x/", "https://a.example/x", "https://a.example/x/manifest.json/").forEach {
            assertEquals(it, "https://a.example/x", addOnBase(it))
        }
    }

    @Test fun plainHttpOnlyAtHome() {
        assertNotNull(addOnBase("http://192.168.1.20:8080"))
        assertNotNull(addOnBase("http://localhost:9000"))
        assertNotNull(addOnBase("http://10.0.0.2"))
        assertNotNull(addOnBase("http://172.20.1.1"))
        assertNotNull(addOnBase("http://box.local"))
        assertNull(addOnBase("http://172.32.1.1"))
        assertNull(addOnBase("http://music.example.com"))
        assertNull(addOnBase("ftp://x"))
        assertNull(addOnBase("not a link"))
        assertNull(addOnBase("https://user:secret@a.example"))
        assertNull(addOnBase("https://a.example/?token=1"))
    }

    @Test fun aStoredAddOnIsCheckedAgain() {
        assertEquals("https://a.example/x", AddOn("box", "https://a.example/x/", " Box ").validated()?.base)
        assertEquals("Box", AddOn("box", "https://a.example", " Box ").validated()?.name)
        assertEquals("box", AddOn("box", "https://a.example", " ").validated()?.name)
        assertNull(AddOn("box", "http://music.example.com", "Plain").validated())
        assertNull(AddOn("Bad Key!", "https://a.example", "Bad").validated())
        assertNull(AddOn("", "https://a.example", "None").validated())
        assertEquals("a.example", AddOn("box", "https://a.example", "Box").host)
        assertEquals("192.168.1.20:8080", AddOn("box", "http://192.168.1.20:8080", "Box").host)
    }

    @Test fun keyIsSafeAndUnique() {
        assertEquals("com-hi-fi-box", addOnKey("com.Hi-Fi.Box!", emptySet()))
        assertEquals("box-2", addOnKey("box", setOf("box")))
        assertEquals("box-3", addOnKey("box", setOf("box", "box-2")))
        val long = addOnKey("a".repeat(60), emptySet())
        assertTrue(long.length <= 24)
        assertTrue(addOnKey("a".repeat(60), setOf(long)).length <= 24)
        assertTrue(Regex("[a-z0-9-]+").matches(addOnKey("ÄÖ  ??", emptySet())))
    }

    private fun serve(vararg answers: MockResponse) = MockWebServer().apply { answers.forEach(::enqueue); start() }
    private fun MockWebServer.base() = url("/").toString().trimEnd('/')

    @Test fun readsAManifest() = runBlocking {
        val s = serve(MockResponse().setBody("""{"id":"hifi.box","name":"Hi-Fi Box","version":"1.2","resources":["search","stream"]}"""))
        assertEquals(AddOn(key = "hifi-box", base = s.base(), name = "Hi-Fi Box", version = "1.2"), readAddOn(OkHttpClient(), s.base() + "/manifest.json", emptySet()))
        assertEquals("/manifest.json", s.takeRequest().path)
        val q = serve(MockResponse().setBody("{\"id\":\"citrus\",\"name\":\"Citrus\",\"resources\":[\"search\",\"stream\"],\"qualities\":[\"FLAC\",\"Lossless\",\"Hi-Res\"]}"))
        assertEquals(listOf("FLAC", "Lossless", "Hi-Res"), readAddOn(OkHttpClient(), q.base(), emptySet()).qualities)
        q.shutdown()
        s.shutdown()
        val o = serve(MockResponse().setBody("""{"id":"lab","name":"Lab","resources":[{"name":"search"},{"name":"stream"},{"name":"lyrics"}]}"""))
        assertEquals("lab-2", readAddOn(OkHttpClient(), o.base(), setOf("lab")).key)
        o.shutdown()
    }

    private suspend fun refusal(answer: MockResponse?): AddOnProblem {
        val s = if (answer != null) serve(answer) else null
        val link = s?.base() ?: "https://127.0.0.1:1"
        try { readAddOn(OkHttpClient(), link, emptySet()); fail("added") } catch (e: AddOnRefused) { return e.problem } finally { s?.shutdown() }
        error("unreachable")
    }

    @Test fun refusesWithTheRightWords() = runBlocking {
        assertEquals(AddOnProblem.NOT_AN_ADD_ON, refusal(MockResponse().setBody("<html><body>Log in to the Wi-Fi</body></html>")))
        assertEquals(AddOnProblem.MISSING, refusal(MockResponse().setBody("""{"id":"x","name":"X","resources":["search"]}""")))
        // an add-on needing BitChord's own sign-in is refused with those words, not added to fail quietly
        assertEquals(AddOnProblem.BITCHORD_ONLY, refusal(MockResponse().setBody("""{"id":"x","name":"X","resources":["search","stream"],"bitchordAuth":true}""")))
        assertEquals(AddOnProblem.BITCHORD_ONLY, refusal(MockResponse().setBody("""{"id":"x","name":"X","resources":["search","stream"],"behaviorHints":{"bitchordAuth":true}}""")))
        assertEquals(AddOnProblem.NOT_AN_ADD_ON, refusal(MockResponse().setResponseCode(404)))
        assertEquals(AddOnProblem.UNREACHABLE, refusal(null))
        try { readAddOn(OkHttpClient(), "http://music.example.com/addon", emptySet()); fail("added") } catch (e: AddOnRefused) { assertEquals(AddOnProblem.NOT_SAFE, e.problem) }
    }
}
