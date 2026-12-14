package com.volvasight.muvyn.data

import com.volvasight.muvyn.data.source.Song
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

class BulkSaveTest {
    private fun song(id: String, sec: Long = 60) = Song(id, "t$id", "a", sec, null)
    private val saves = CopyOnWriteArrayList<String>()
    private val waited = CopyOnWriteArrayList<String>()
    private val exports = CopyOnWriteArrayList<String>()
    // how each song's save ends: Saved unless set
    private val ends = java.util.concurrent.ConcurrentHashMap<String, DownloadState>()
    private fun bulk() = BulkSave(
        CoroutineScope(Job() + Dispatchers.Default),
        { s, _ -> saves.add(s.id) }, { waited.add(it); ends[it] ?: DownloadState.Saved }, { exports.add(it.id); "Copied" },
    )
    private fun done(b: BulkSave, songs: List<Song>, savedIds: Set<String> = emptySet(), export: Boolean = false): BatchDone? = runBlocking {
        val got = kotlinx.coroutines.CompletableDeferred<BatchDone>()
        val job = launch(Dispatchers.Unconfined) { b.batchDone.collect { got.complete(it) } }
        b.start(songs, savedIds, export, normalQuality = false)
        kotlinx.coroutines.withTimeoutOrNull(1000) { got.await() }.also { job.cancel() }
    }

    @Test fun savedBatchSaysHowMany() {
        assertEquals(BatchDone("2 songs saved"), done(bulk(), listOf(song("1"), song("2"))))
        assertEquals(BatchDone("1 song saved"), done(bulk(), listOf(song("3"))))
    }

    @Test fun exportBatchSaysHowManyCopied() {
        // the already-saved one is copied too
        assertEquals(BatchDone("3 songs copied to your Music folder"), done(bulk(), listOf(song("1"), song("2"), song("3")), setOf("3"), export = true))
    }

    @Test fun failuresWinAndOfferTryAgain() {
        ends["2"] = DownloadState.Failed("x")
        val d = done(bulk(), listOf(song("1"), song("2")), export = true)
        assertEquals("1 song didn’t save", d?.text)
        assertEquals(listOf("2"), d?.retry?.map { it.id })
        assertEquals(listOf("1"), exports.toList()) // a failed save is not copied
    }

    @Test fun allCancelledSaysNothing() {
        ends["1"] = DownloadState.Idle
        ends["2"] = DownloadState.Idle
        assertEquals(null, done(bulk(), listOf(song("1"), song("2"))))
    }

    @Test fun allAlreadySavedWithExportSaysAlreadySaved() {
        assertEquals("2 already saved.", bulk().start(listOf(song("1"), song("2")), setOf("1", "2"), export = true, normalQuality = false))
    }

    @Test fun estimateRoundsToTenMb() {
        val songs = listOf(song("a", 27 * 60L))
        assertEquals(200, estimateMb(songs, lossless = true))
        assertEquals(30, estimateMb(songs, lossless = false))
        assertEquals(10, estimateMb(listOf(song("b", 60)), lossless = false))
    }

    @Test fun allAlreadySavedStartsNothing() {
        val msg = bulk().start(listOf(song("1"), song("2"), song("3")), setOf("1", "2", "3"), export = false, normalQuality = false)
        assertEquals("3 already saved.", msg)
        Thread.sleep(100)
        assertEquals(emptyList<String>(), saves.toList())
    }

    @Test fun localSongsAreSkipped() {
        val b = bulk()
        val msg = b.start(listOf(song("local:1"), song("x")), emptySet(), export = true, normalQuality = false)
        assertEquals("Saving 1 song.", msg)
        runBlocking { withTimeout(5000) { while (exports.isEmpty()) kotlinx.coroutines.delay(10) } }
        assertEquals(listOf("x"), saves.toList())
        assertEquals(listOf("x"), exports.toList())
    }

    @Test fun summaryMessage() {
        val msg = bulk().start(listOf(song("1"), song("2"), song("3")), setOf("3"), export = false, normalQuality = false)
        assertEquals("Saving 2 songs. 1 was already saved.", msg)
    }

    @Test fun exportWaitsForTheSaveToEnd() {
        exports.clear()
        bulk().start(listOf(song("x")), emptySet(), export = true, normalQuality = false)
        runBlocking { withTimeout(5000) { while (exports.isEmpty()) kotlinx.coroutines.delay(10) } }
        assertEquals(listOf("x"), waited.toList())
    }
}
