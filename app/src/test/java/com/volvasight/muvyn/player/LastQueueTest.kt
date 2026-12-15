package com.volvasight.muvyn.player

import com.volvasight.muvyn.data.source.Song
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LastQueueTest {
    @Test fun survivesTheRoundTrip() {
        val q = LastQueue(
            listOf(Song("a", "One", "X", 200, "https://i/a.jpg", "/files/a.jpg"), Song("b", "Two", "Y", 180, null)),
            1, 42_000, shuffle = true, repeatMode = 2, from = "chill",
        )
        assertEquals(q, LastQueue.decode(q.encode()))
        assertEquals(null, LastQueue.decode(q.copy(from = null).encode())!!.from)
    }

    @Test fun suggestedSmartAndShuffleOrderSurvive() {
        val q = LastQueue(
            listOf(Song("a", "One", "X", 200, null), Song("b", "Two", "Y", 180, null, suggested = true), Song("c", "Three", "Z", 190, null, suggested = true)),
            0, 1_000, shuffle = true, repeatMode = 0, from = null, smart = true, order = listOf(0, 2, 1),
        )
        val back = LastQueue.decode(q.encode())!!
        assertEquals(q, back)
        assertTrue(back.smart)
        assertEquals(listOf(false, true, true), back.songs.map { it.suggested })
        assertEquals(listOf(0, 2, 1), back.order)
    }

    @Test fun oldFilesWithoutTheNewFieldsStillDecode() {
        val old = """{"index":0,"positionMs":5,"shuffle":true,"repeatMode":1,"from":null,"songs":[{"id":"a","title":"One","artist":"X","durationSec":200,"thumbnailUrl":null,"localThumbPath":null,"streamUrl":null,"artistUrl":null}]}"""
        val back = LastQueue.decode(old)!!
        assertFalse(back.smart)
        assertNull(back.order)
        assertFalse(back.songs.single().suggested)
    }

    @Test fun aStaleOrderThatDoesNotFitIsDropped() {
        val q = LastQueue(listOf(Song("a", "One", "X", 200, null)), 0, 0, shuffle = true, repeatMode = 0, from = null, order = listOf(0, 7))
        assertNull(LastQueue.decode(q.encode())!!.order)
    }

    @Test fun writingIsAtomicAndAnEmptyQueueRemovesTheFile() {
        val dir = java.nio.file.Files.createTempDirectory("lastqueue").toFile()
        try {
            val file = java.io.File(dir, "last_queue.json")
            writeLastQueue(file, "one")
            assertEquals("one", file.readText())
            writeLastQueue(file, "two")
            assertEquals("two", file.readText())
            assertFalse(java.io.File(dir, "last_queue.json.tmp").exists())
            writeLastQueue(file, null) // queue emptied: nothing may resurrect next start
            assertFalse(file.exists())
        } finally { dir.deleteRecursively() }
    }

    @Test fun brokenOrEmptyMeansFreshStart() {
        assertNull(LastQueue.decode("not json"))
        assertNull(LastQueue.decode(LastQueue(emptyList(), 0, 0, false, 0, null).encode()))
    }
}
