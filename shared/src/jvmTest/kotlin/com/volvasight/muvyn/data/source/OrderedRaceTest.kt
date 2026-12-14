package com.volvasight.muvyn.data.source

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class OrderedRaceTest {
    private fun copy(name: String) = ResolvedStream("https://$name/x.flac", "audio/flac", 900, Long.MAX_VALUE, addOn = name)

    /** Asks named by letter; each answers [name]'s copy (or null) after [ms], noting when it was cancelled. */
    private class Asks(val scope: TestScope) {
        val cancelledAt = mutableMapOf<String, Long>()
        fun ask(name: String, ms: Long, answer: ResolvedStream?): suspend () -> ResolvedStream? = {
            try { delay(ms); answer } catch (e: CancellationException) { cancelledAt[name] = scope.testScheduler.currentTime; throw e }
        }
    }

    @Test fun theApprovedExample() = runTest {
        val a = Asks(this)
        val race = OrderedRace(backgroundScope, listOf(
            a.ask("M", 20_000, null), a.ask("A", 2_000, copy("a")), a.ask("B", 30_000, copy("b")),
            a.ask("C", 1_000, copy("c")), a.ask("D", 30_000, copy("d")), a.ask("E", 30_000, copy("e")),
        ))
        advanceTimeBy(1_000); runCurrent()
        assertEquals(1_000L, a.cancelledAt["D"]); assertEquals(1_000L, a.cancelledAt["E"])
        assertEquals(copy("c"), race.first.await())
        assertFalse(race.winner.isCompleted)
        advanceTimeBy(1_000); runCurrent()
        assertEquals(2_000L, a.cancelledAt["B"])
        assertFalse("C answered, it wasn't cancelled", "C" in a.cancelledAt)
        assertFalse(race.winner.isCompleted)
        advanceTimeBy(18_000); runCurrent()
        assertEquals(copy("a"), race.winner.await())
        assertEquals(20_000L, testScheduler.currentTime)
    }

    @Test fun topAnswersFirstCancelsAll() = runTest {
        val a = Asks(this)
        val race = OrderedRace(backgroundScope, listOf(a.ask("M", 1_000, copy("m")), a.ask("A", 5_000, copy("a")), a.ask("B", 9_000, null)))
        assertEquals(copy("m"), race.winner.await())
        assertEquals(1_000L, testScheduler.currentTime)
        runCurrent()
        assertEquals(mapOf("A" to 1_000L, "B" to 1_000L), a.cancelledAt)
    }

    @Test fun sameMomentTopWins() = runTest {
        val a = Asks(this)
        val race = OrderedRace(backgroundScope, listOf(a.ask("A", 1_000, copy("a")), a.ask("C", 1_000, copy("c"))))
        assertEquals(copy("a"), race.winner.await())
    }

    @Test fun deadTopGivesUpAt25s() = runTest {
        val dead: suspend () -> ResolvedStream? = { withTimeoutOrNull(25_000) { awaitCancellation() } }
        val race = OrderedRace(backgroundScope, listOf(dead, Asks(this).ask("C", 1_000, copy("c"))))
        assertEquals(copy("c"), race.winner.await())
        assertEquals(25_000L, testScheduler.currentTime)
    }

    @Test fun bestSoFarAtFiveSeconds() = runTest {
        val a = Asks(this)
        val race = OrderedRace(backgroundScope, listOf(a.ask("M", 30_000, null), a.ask("A", 8_000, copy("a")), a.ask("C", 1_000, copy("c"))))
        advanceTimeBy(5_000)
        assertEquals(copy("c"), race.bestSoFar())
        assertFalse(race.winner.isCompleted)
    }

    @Test fun nobodyHasItIsNull() = runTest {
        val a = Asks(this)
        val race = OrderedRace(backgroundScope, listOf(a.ask("M", 1_000, null), a.ask("A", 2_000, null)))
        assertNull(race.winner.await()); assertNull(race.first.await())
        assertNull(OrderedRace(backgroundScope, emptyList()).winner.await())
    }

    // ChoosingSource with the list

    private val song = Song("s", "Song", "Artist", 200, null)
    private val yt = object : MusicSource {
        override suspend fun search(query: String) = emptyList<Song>()
        override suspend fun resolve(song: Song, low: Boolean) = ResolvedStream("https://yt/x", "audio/webm", 160, Long.MAX_VALUE)
        override suspend fun related(song: Song) = emptyList<Song>()
    }
    private val aac = ResolvedStream("https://jio/x", "audio/mp4", 320, Long.MAX_VALUE, fromSaavn = true)

    @Test fun aLookupAheadTakesTheHighestInTheList() = runBlocking {
        val list = listOf(Lossless("monochrome") { null }, Lossless("addon-a") { copy("a") })
        assertEquals(copy("a"), ChoosingSource(yt, { aac }, { true }, { list }).resolve(song, false, true, null))
        assertEquals(aac, ChoosingSource(yt, { aac }, { true }, { emptyList() }).resolve(song, false, true, null))
        assertEquals("youtube", ChoosingSource(yt, { null }, { false }, { emptyList() }).resolve(song, false, true, null).origin)
        assertEquals(1, ChoosingSource(yt, { null }, { false }, { emptyList() }).bestRank())
        assertEquals(3, ChoosingSource(yt, { null }, { false }, { list }).bestRank())
    }

    @Test fun carryOnStaysOnItsAddOn() = runBlocking {
        val asked = mutableListOf<String>()
        val list = listOf(Lossless("monochrome") { asked += "m"; copy("m") }, Lossless("addon-a") { asked += "a"; copy("a") })
        assertEquals(copy("a"), ChoosingSource(yt, { aac }, { true }, { list }).resolve(song, false, false, "addon-a"))
        assertEquals(listOf("a"), asked)
        // an add-on turned off or removed since: down to JioSaavn, never another lossless source
        assertEquals(aac, ChoosingSource(yt, { aac }, { true }, { list.take(1) }).resolve(song, false, false, "addon-a"))
    }

    @Test fun addOnsDontWaitForMonochromesCheck() = runBlocking {
        var waited = false
        val list = listOf(Lossless("addon-a") { copy("a") })
        val src = ChoosingSource(yt, { null }, { false }, { list }, losslessReady = { waited = true; delay(6_000) })
        assertEquals(copy("a"), src.resolve(song, false, true, null))
        assertFalse(waited)
    }
}
