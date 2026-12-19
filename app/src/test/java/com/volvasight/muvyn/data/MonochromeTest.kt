package com.volvasight.muvyn.data

import com.volvasight.muvyn.data.source.ChoosingSource
import com.volvasight.muvyn.data.source.Lossless
import com.volvasight.muvyn.data.source.MonochromeSource
import com.volvasight.muvyn.data.source.MusicSource
import com.volvasight.muvyn.data.source.PlaybackSession
import com.volvasight.muvyn.data.source.ResolvedStream
import com.volvasight.muvyn.data.source.Song
import com.volvasight.muvyn.data.source.parseMonochromeResults
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private val creep = Song("yt", "Creep", "Radiohead", 238, null)
private fun track(id: String, title: String, ms: Long, playable: Boolean = true) =
    """{"trackId":"$id","title":"$title","artistNames":["Radiohead"],"duration":$ms,"playable":$playable}"""
private fun answer(vararg tracks: String) = """{"tracks":[${tracks.joinToString(",")}]}"""

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MonochromeTest {
    private fun file(body: String = "fLaC....", code: Int = 206, total: Long = 29_390_678) =
        MockResponse().setResponseCode(code).setHeader("Content-Range", "bytes 0-3/$total").setBody(Buffer().writeUtf8(body))

    private fun source(server: MockWebServer, now: () -> Long = { 1_000L }) = MonochromeSource(OkHttpClient(), server.url("/").toString().trimEnd('/'), now)

    @Test fun readsTheSearchAnswer() {
        val r = parseMonochromeResults(answer(track("1", "Creep", 238640), track("2", "Creep - Acoustic", 258640, playable = false))).first()
        assertEquals(listOf("1", "Creep", 238640L, true), listOf(r.id, r.title, r.durationMs, r.playable))
        assertEquals(emptyList<Any>(), parseMonochromeResults("{}"))
    }

    @Test fun findsTheFlacAndWorksOutItsBitrate() = runBlocking {
        val server = MockWebServer().apply { enqueue(MockResponse().setBody(answer(track("9", "Creep", 238640)))); enqueue(file()); start() }
        val found = source(server).find(creep)!!
        assertTrue(found.url, found.url.endsWith("/track/9"))
        assertEquals("audio/flac", found.mimeType)
        assertEquals(985, found.bitrateKbps) // 29,390,678 bytes over 238.64 s
        assertTrue(found.fromMonochrome)
        assertEquals("monochrome", found.origin)
        assertEquals("creep Radiohead", server.takeRequest().requestUrl!!.queryParameter("q"))
        server.shutdown()
    }

    @Test fun onlyASureMatchCounts() = runBlocking {
        // another version, a different length, and one that can't play: none is the song
        val server = MockWebServer().apply {
            enqueue(MockResponse().setBody(answer(track("1", "Creep - Acoustic", 238640), track("2", "Creep", 258000), track("3", "Creep", 238640, playable = false))))
            start()
        }
        assertNull(source(server).find(creep))
        assertEquals(1, server.requestCount)
        server.shutdown()
    }

    @Test fun theNextCandidateIsTriedWhenTheFirstIsNotFlac() = runBlocking {
        val server = MockWebServer().apply {
            enqueue(MockResponse().setBody(answer(track("8", "Creep", 238640), track("9", "Creep", 238640))))
            enqueue(file(body = "<htm")); enqueue(file()); start()
        }
        val found = source(server).find(creep)!!
        assertTrue(found.url, found.url.endsWith("/track/9"))
        server.shutdown()
    }

    @Test fun aFileThatIsNotFlacIsNoMatch() = runBlocking {
        val server = MockWebServer().apply { enqueue(MockResponse().setBody(answer(track("9", "Creep", 238640)))); enqueue(file(body = "<htm")); start() }
        assertNull(source(server).find(creep))
        server.shutdown()
    }

    @Test fun aFileCheckTheServerTurnsDownIsAskedAgain() = runBlocking {
        val server = MockWebServer().apply {
            enqueue(MockResponse().setBody(answer(track("9", "Creep", 238640)))); enqueue(MockResponse().setResponseCode(502))
            enqueue(MockResponse().setBody(answer(track("9", "Creep", 238640)))); enqueue(file()); start()
        }
        val s = source(server)
        assertNull(s.find(creep))
        assertTrue("not kept as no match", s.find(creep) != null)
        server.shutdown()
    }

    @Test fun theSameSongIsLookedUpOnce() = runBlocking {
        val server = MockWebServer().apply { enqueue(MockResponse().setBody(answer(track("9", "Creep", 238640)))); enqueue(file()); start() }
        val s = source(server)
        val both = listOf(async { s.find(creep) }, async { s.find(creep) }).map { it.await() }
        assertTrue(both.all { it != null })
        assertTrue(s.find(creep) != null)
        assertEquals(2, server.requestCount) // one search and one look at the file, for all three callers
        server.shutdown()
    }

    @Test fun aRefusalForAskingTooOftenOnlyPausesForAMinute() = runBlocking {
        var now = 1_000L
        val server = MockWebServer().apply { enqueue(MockResponse().setResponseCode(429)); start() }
        val s = source(server) { now }
        assertNull(s.find(creep))
        now += 30_000L
        assertNull(s.find(creep)) // still pausing, not asked
        assertEquals(1, server.requestCount)
        now += 40_000L
        server.enqueue(MockResponse().setBody(answer(track("9", "Creep", 238640)))); server.enqueue(file())
        assertTrue(s.find(creep) != null) // a minute later it is asked again, not five
        server.shutdown()
    }

    @Test fun aSearchThatFailsOnceIsAskedAgainAtOnce() = runBlocking {
        val server = MockWebServer().apply {
            enqueue(MockResponse().setResponseCode(502)); enqueue(MockResponse().setBody(answer(track("9", "Creep", 238640)))); enqueue(file()); start()
        }
        assertTrue(source(server).find(creep) != null)
        server.shutdown()
    }

    private fun passed(endpoint: MockWebServer? = null, pass: String = "p1") = PlaybackSession(
        OkHttpClient(), MemoryPrefs().also { it.edit().putString("session", pass).putLong("expires", System.currentTimeMillis() / 1000 + 7200).apply() },
        { "t" }, endpoint?.url("/session")?.toString() ?: "http://127.0.0.1:1/session",
    )
    private fun withPass(server: MockWebServer, session: PlaybackSession) =
        MonochromeSource(OkHttpClient(), server.url("/").toString().trimEnd('/'), session = session)

    @Test fun thePassGoesOnEveryRequest() = runBlocking {
        val server = MockWebServer().apply { enqueue(MockResponse().setBody(answer(track("9", "Creep", 238640)))); enqueue(file()); start() }
        val found = withPass(server, passed()).find(creep)!!
        assertEquals("p1", server.takeRequest().requestUrl!!.queryParameter("s"))
        assertEquals("p1", server.takeRequest().requestUrl!!.queryParameter("s"))
        assertTrue(found.url, found.url.contains("s=p1"))
        server.shutdown()
    }

    @Test fun noPassMeansNoParameter() = runBlocking {
        val server = MockWebServer().apply { enqueue(MockResponse().setBody(answer(track("9", "Creep", 238640)))); enqueue(file()); start() }
        assertFalse(source(server).find(creep)!!.url.contains("s="))
        assertNull(server.takeRequest().requestUrl!!.queryParameter("s"))
        server.shutdown()
    }

    @Test fun aRefusedPassIsRenewedOnce() = runBlocking {
        val server = MockWebServer().apply {
            enqueue(MockResponse().setBody(answer(track("9", "Creep", 238640)))); enqueue(MockResponse().setResponseCode(401)); enqueue(file()); start()
        }
        val issuer = MockWebServer().apply { enqueue(MockResponse().setBody("""{"session":"p2","expires":${System.currentTimeMillis() / 1000 + 10_800}}""")); start() }
        val prefs = MemoryPrefs().also { it.edit().putString("session", "p1").putLong("expires", System.currentTimeMillis() / 1000 + 7200).apply() }
        val session = PlaybackSession(OkHttpClient(), prefs, { "t" }, issuer.url("/session").toString())
        val found = withPass(server, session).find(creep)!!
        assertTrue(found.url, found.url.contains("s=p2"))
        assertEquals("p2", prefs.getString("session", null))
        assertEquals(3, server.requestCount)
        server.shutdown(); issuer.shutdown()
    }

    @Test fun aSecondRefusalIsAMissAskedAgainNextTime() = runBlocking {
        val server = MockWebServer().apply {
            enqueue(MockResponse().setBody(answer(track("9", "Creep", 238640)))); enqueue(MockResponse().setResponseCode(401)); enqueue(MockResponse().setResponseCode(401)); start()
        }
        val issuer = MockWebServer().apply { enqueue(MockResponse().setBody("""{"session":"p2","expires":${System.currentTimeMillis() / 1000 + 10_800}}""")); start() }
        val s = withPass(server, passed(issuer))
        assertNull(s.find(creep))
        assertEquals("a search and exactly two file checks", 3, server.requestCount)
        server.enqueue(MockResponse().setBody(answer(track("9", "Creep", 238640)))); server.enqueue(file())
        assertTrue("not remembered as not found", s.find(creep) != null)
        server.shutdown(); issuer.shutdown()
    }

    @Test fun aRefusedSearchIsRenewedOnceWithoutAPause() = runBlocking {
        val server = MockWebServer().apply {
            enqueue(MockResponse().setResponseCode(401)); enqueue(MockResponse().setBody(answer(track("9", "Creep", 238640)))); enqueue(file()); start()
        }
        val issuer = MockWebServer().apply { enqueue(MockResponse().setBody("""{"session":"p2","expires":${System.currentTimeMillis() / 1000 + 10_800}}""")); start() }
        val found = withPass(server, passed(issuer)).find(creep)!!
        assertTrue(found.url, found.url.contains("s=p2"))
        assertEquals("p2", server.takeRequest().requestUrl!!.queryParameter("s").let { server.takeRequest().requestUrl!!.queryParameter("s") })
        server.shutdown(); issuer.shutdown()
    }

    @Test fun aSecondSearchRefusalIsAMissAndTheServerIsNotLeftAlone() = runBlocking {
        val server = MockWebServer().apply { repeat(2) { enqueue(MockResponse().setResponseCode(401)) }; start() }
        val issuer = MockWebServer().apply { enqueue(MockResponse().setBody("""{"session":"p2","expires":${System.currentTimeMillis() / 1000 + 10_800}}""")); start() }
        val s = withPass(server, passed(issuer))
        assertNull(s.find(creep))
        server.enqueue(MockResponse().setBody(answer(track("9", "Creep", 238640)))); server.enqueue(file())
        assertTrue(s.find(creep) != null)
        server.shutdown(); issuer.shutdown()
    }

    @Test fun aLinkDiesWithItsPass() = runBlocking {
        val server = MockWebServer().apply { repeat(2) { enqueue(MockResponse().setBody(answer(track("9", "Creep", 238640)))); enqueue(file()) }; start() }
        val passEnds = System.currentTimeMillis() / 1000 + 600
        val prefs = MemoryPrefs().also { it.edit().putString("session", "p1").putLong("expires", passEnds).apply() }
        val s = withPass(server, PlaybackSession(OkHttpClient(), prefs, { null }, "http://127.0.0.1:1/session"))
        val first = s.find(creep)!!
        assertTrue("capped at the pass's end", first.expiresAtMs <= passEnds * 1000)
        prefs.edit().putString("session", "p2").putLong("expires", passEnds + 7200).apply()
        val second = s.find(creep)!!
        assertTrue("the old link is not reused with a new pass", second.url.contains("s=p2"))
        assertEquals(4, server.requestCount)
        server.shutdown()
    }

    @Test fun aRefusedSearchWithNoPassToBeHadLeavesTheServerAlone() = runBlocking {
        var now = 1_000L
        val server = MockWebServer().apply { enqueue(MockResponse().setResponseCode(401)); start() }
        val s = source(server) { now }
        assertNull(s.find(creep))
        assertNull(s.find(creep))
        assertEquals("asked once, then left alone", 1, server.requestCount)
        now += 6 * 60_000L
        server.enqueue(MockResponse().setBody(answer(track("9", "Creep", 238640)))); server.enqueue(file())
        assertTrue(s.find(creep) != null)
        server.shutdown()
    }

    @Test fun aDeadServerIsLeftAloneForAFewMinutes() = runBlocking {
        var now = 1_000L
        val server = MockWebServer().apply { repeat(2) { enqueue(MockResponse().setResponseCode(502)) }; start() }
        val s = source(server) { now }
        assertNull(s.find(creep))
        assertNull(s.find(creep))
        assertEquals("asked twice, then left alone", 2, server.requestCount)
        now += 6 * 60_000L
        server.enqueue(MockResponse().setBody(answer(track("9", "Creep", 238640)))); server.enqueue(file())
        assertTrue(s.find(creep) != null)
        server.shutdown()
    }
}

class ChoosingLosslessTest {
    private val song = Song("a", "A", "B", 100, null)
    private val flac = ResolvedStream("https://x/flac", "audio/flac", 900, Long.MAX_VALUE, fromMonochrome = true)
    private val aac = ResolvedStream("https://x/aac", "audio/mp4", 320, Long.MAX_VALUE, fromSaavn = true)
    private val yt = FakeMusicSource()
    private fun mono(find: suspend (Song) -> ResolvedStream?): () -> List<Lossless> = { listOf(Lossless("monochrome", find)) }

    @Test fun losslessComesFirst() = runBlocking {
        assertEquals(flac, ChoosingSource(yt, { aac }, { true }, mono { flac }).resolve(song, false, true, null))
    }
    @Test fun aMissFallsToSaavnThenYoutube() = runBlocking {
        assertEquals(aac, ChoosingSource(yt, { aac }, { true }, mono { null }).resolve(song, false, true, null))
        assertEquals("youtube", ChoosingSource(yt, { null }, { true }, mono { error("down") }).resolve(song, false, true, null).origin)
    }
    @Test fun switchedOffLowAndPhoneFilesNeverAsk() = runBlocking {
        val asked = mutableListOf<String>()
        val lossless: suspend (Song) -> ResolvedStream? = { asked += it.id; flac }
        ChoosingSource(yt, { null }, { false }, { emptyList() }).resolve(song)
        ChoosingSource(yt, { null }, { false }, mono(lossless)).resolve(song, low = true)
        ChoosingSource(yt, { null }, { false }, mono(lossless)).resolve(song.copy(id = "local:5"))
        assertEquals(emptyList<String>(), asked)
        assertFalse(flac.fromSaavn)
    }

    @Test fun aSongPlayedNowStartsFromTheFastestAndHearsOfTheBetterOne() = runBlocking {
        // the lossless answer lands after the tap's head start, so YouTube starts it and the better copy is offered for the next play
        val slowFlac: suspend (Song) -> ResolvedStream? = { delay(300); flac }
        val better = CompletableDeferred<ResolvedStream>()
        val src = ChoosingSource(yt, { null }, { true }, mono(slowFlac), headStartMs = { 100 }).also { it.onBetter = { _, s -> better.complete(s) } }
        assertEquals("youtube", src.resolve(song).origin)
        assertEquals(flac, withTimeout(2_000) { better.await() })
    }
    @Test fun aSongTappedWhileLookedUpAheadDoesNotWaitForTheBestAnswer() = runBlocking {
        // the tap shares the lookup already running and waits only its head start, not the whole patient wait
        val slowFlac: suspend (Song) -> ResolvedStream? = { delay(800); flac }
        val src = ChoosingSource(yt, { null }, { true }, mono(slowFlac), headStartMs = { 100 })
        val ahead = async { src.resolve(song, false, true, null) }
        delay(100)
        val started = System.currentTimeMillis()
        assertEquals("youtube", src.resolve(song).origin)
        assertTrue(System.currentTimeMillis() - started < 500)
        assertEquals(flac, ahead.await())
    }
    @Test fun aSongLookedUpAheadWaitsPastTheOldFiveSecondsForLossless() = runBlocking {
        // nobody is waiting on a lookup ahead, so it stays patient well past the old 5 s and the late FLAC is what plays
        val lateFlac: suspend (Song) -> ResolvedStream? = { delay(6_000); flac }
        assertEquals(flac, ChoosingSource(yt, { null }, { true }, mono(lateFlac)).resolve(song, false, true, null))
    }
    @Test fun aSongLookedUpAheadThatSettledForYoutubeStillHearsOfALateLosslessAnswer() = runBlocking {
        // past the wait a lookup ahead gives the best answer: it settles for YouTube, and that link is what plays
        val lateFlac: suspend (Song) -> ResolvedStream? = { delay(900); flac }
        val better = CompletableDeferred<ResolvedStream>()
        val src = ChoosingSource(yt, { null }, { true }, mono(lateFlac), patientWaitMs = 400).also { it.onBetter = { _, s -> better.complete(s) } }
        assertEquals("youtube", src.resolve(song, false, true, null).origin)
        assertEquals(flac, withTimeout(3_000) { better.await() })
    }
    @Test fun aSaveWaitsForTheCheck() = runBlocking {
        var ready = false
        val src = ChoosingSource(yt, { null }, { true }, mono { if (ready) flac else null }, losslessReady = { delay(6_000); ready = true })
        assertEquals(flac, src.resolve(song, false, true, null))
    }
    @Test fun aTapDoesNotWait() = runBlocking {
        var waited = false
        val src = ChoosingSource(yt, { null }, { true }, mono { flac }, losslessReady = { waited = true; delay(6_000) })
        src.resolve(song)
        assertFalse(waited)
    }
    @Test fun aTapOnASongWithKeptLosslessBytesDoesNotWait() = runBlocking {
        var waited = false
        val src = ChoosingSource(yt, { null }, { true }, mono { flac }, losslessReady = { waited = true; delay(6_000) })
        assertEquals(flac, src.resolve(song, false, false, "monochrome"))
        assertFalse(waited)
    }
    @Test fun aSongLookedUpAheadWaitsForTheBestAnswer() = runBlocking {
        val slowFlac: suspend (Song) -> ResolvedStream? = { delay(300); flac }
        assertEquals(flac, ChoosingSource(yt, { aac }, { true }, mono(slowFlac)).resolve(song, false, true, null))
    }
    @Test fun keptBytesOfOneSourceAreCarriedOnFromThatSource() = runBlocking {
        val asked = mutableListOf<String>()
        val src = ChoosingSource(yt, { asked += "saavn"; aac }, { true }, mono { asked += "lossless"; flac })
        assertEquals("youtube", src.resolve(song, false, false, "youtube").origin)
        assertEquals(emptyList<String>(), asked)
        assertEquals(aac, src.resolve(song, false, false, "saavn"))
        assertEquals(listOf("saavn"), asked)
    }
    @Test fun whenYoutubeFailsTheOtherSourceStillPlaysTheSong() = runBlocking {
        yt.failResolve = true
        assertEquals(aac, ChoosingSource(yt, { aac }, { true }).resolve(song))
    }
    @Test fun whenEveryoneFailsTheSongFails() {
        yt.failResolve = true
        assertTrue(runCatching { runBlocking { ChoosingSource(yt, { null }, { true }, mono { null }).resolve(song) } }.isFailure)
    }
    @Test fun anUpgradeIsLookedForOnlyWhenTheStoredCopyIsNotTheBestAllowed() {
        assertTrue(com.volvasight.muvyn.player.shouldLook("youtube", 3, null, null, 0))
        assertFalse(com.volvasight.muvyn.player.shouldLook("monochrome", 3, null, null, 0))
        assertFalse(com.volvasight.muvyn.player.shouldLook("youtube", 1, null, null, 0))
        assertFalse(com.volvasight.muvyn.player.shouldLook("youtube", 3, "monochrome", null, 0))
        assertFalse(com.volvasight.muvyn.player.shouldLook("youtube", 3, null, 0L, 60_000L))
        assertTrue(com.volvasight.muvyn.player.shouldLook("youtube", 3, null, 0L, 31 * 60_000L))
        assertTrue(com.volvasight.muvyn.player.shouldLook("saavn", 3, "saavn", null, 0))
    }
}
