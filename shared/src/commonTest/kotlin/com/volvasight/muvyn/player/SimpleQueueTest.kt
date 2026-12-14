package com.volvasight.muvyn.player

import com.volvasight.muvyn.data.source.Song
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SimpleQueueTest {
    private fun s(id: String) = Song(id, id, "artist", 100, null)
    private val a = s("a")
    private val b = s("b")
    private val c = s("c")
    private val d = s("d")
    private fun ids(q: SimpleQueue) = q.songs.value.map { it.id }

    private fun queue(related: List<Song> = emptyList()) = SimpleQueue { related }

    @Test
    fun playNext_insertsAfterCurrent() {
        val q = queue()
        q.playNow(a, listOf(a, b))
        q.playNext(c)
        assertEquals(listOf("a", "c", "b"), ids(q))
    }

    @Test
    fun add_appendsToEnd() {
        val q = queue()
        q.playNow(a, listOf(a, b))
        q.add(c)
        assertEquals(listOf("a", "b", "c"), ids(q))
    }

    @Test
    fun next_movesForward() = runTest {
        val q = queue()
        q.playNow(a, listOf(a, b))
        assertEquals(b, q.next())
        assertEquals(1, q.index.value)
        assertEquals(b, q.current)
    }

    @Test
    fun previous_atStart_staysAtStart() {
        val q = queue()
        q.playNow(a, listOf(a, b))
        assertEquals(a, q.previous())
        assertEquals(0, q.index.value)
    }

    @Test
    fun endOfQueue_addsRelatedWithoutDuplicates() = runTest {
        val q = queue(listOf(a, c, d))
        q.playNow(a)
        assertEquals(c, q.next())
        assertEquals(listOf("a", "c", "d"), ids(q))
        val empty = queue()
        empty.playNow(a)
        assertNull(empty.next())
        assertEquals(listOf("a"), ids(empty))
    }

    @Test
    fun next_whenRelatedThrows_returnsNull() = runTest {
        val q = SimpleQueue { error("offline") }
        q.playNow(a)
        assertNull(q.next())
        assertEquals(listOf("a"), ids(q))
    }

    @Test
    fun remove_beforeCurrent_keepsCurrentSong() = runTest {
        val q = queue()
        q.playNow(c, listOf(a, b, c))
        q.remove(0)
        assertEquals(c, q.current)
        assertEquals(1, q.index.value)
    }
}
