package com.volvasight.muvyn.ios

import com.volvasight.muvyn.data.source.NoAudioException
import com.volvasight.muvyn.data.source.MusicSource
import com.volvasight.muvyn.data.source.ResolvedStream
import com.volvasight.muvyn.data.source.Song
import com.volvasight.muvyn.player.SimpleQueue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

private fun song(id: String) = Song(id, "t$id", "a", 200, null)

private class FakeOut : AudioOut {
    val calls = mutableListOf<String>()
    override var positionMs = 0L
    override var onEnded: () -> Unit = {}
    override var onFailed: (String) -> Unit = {}
    override fun load(url: String, startMs: Long) { calls += "load $url $startMs" }
    override fun play() { calls += "play" }
    override fun pause() { calls += "pause" }
    override fun seek(ms: Long) { calls += "seek $ms" }
}

private class FakeSource(val bad: Set<String> = emptySet(), val expiresAtMs: Long = 0) : MusicSource {
    var resolves = 0
    override suspend fun search(query: String) = emptyList<Song>()
    override suspend fun resolve(song: Song, low: Boolean): ResolvedStream {
        if (song.id in bad) throw NoAudioException("no audio")
        resolves++
        return ResolvedStream("url-${song.id}-$resolves", "audio/mp4", 128, expiresAtMs)
    }
    override suspend fun related(song: Song) = emptyList<Song>()
}

/** Song "a" takes a second to look up, and a cancelled lookup comes back as "no audio", as a careless source would. */
private class SlowSource : MusicSource {
    override suspend fun search(query: String) = emptyList<Song>()
    override suspend fun resolve(song: Song, low: Boolean): ResolvedStream {
        if (song.id == "a") try { delay(1_000) } catch (e: CancellationException) { throw NoAudioException("gave up") }
        return ResolvedStream("url-${song.id}", "audio/mp4", 128, 0)
    }
    override suspend fun related(song: Song) = emptyList<Song>()
}

@OptIn(ExperimentalCoroutinesApi::class)
class PlayerTest {
    @Test fun secondTapWhileFirstLoads_playsSecond() = runTest {
        val out = FakeOut()
        val list = listOf(song("a"), song("b"), song("c"))
        val p = Player(SlowSource(), SimpleQueue { emptyList() }, backgroundScope, out)
        p.play(song("a"), list)
        runCurrent()
        p.play(song("b"), list)
        advanceTimeBy(2_000)
        runCurrent()
        assertEquals("b", p.state.value.song?.id)
        assertEquals("load url-b 0", out.calls.last { it.startsWith("load") })
        assertTrue(p.state.value.playing)
    }

    @Test fun streamsThatNeverPlay_stopAfterFiveSongs() = runTest {
        val out = FakeOut()
        val list = ('a'..'j').map { song(it.toString()) }
        val p = Player(FakeSource(), SimpleQueue { emptyList() }, backgroundScope, out)
        p.play(list[0], list)
        runCurrent()
        // each song resolves, then the sound engine refuses it: once at first, once more after the retry
        repeat(40) { if (p.state.value.playing) { out.onFailed("403"); runCurrent() } }
        assertEquals(false, p.state.value.playing)
        assertEquals("403", p.state.value.error)
        assertEquals(12, out.calls.count { it.startsWith("load") })
    }

    @Test fun play_resolvesAndStarts() = runTest {
        val out = FakeOut()
        val p = Player(FakeSource(), SimpleQueue { emptyList() }, backgroundScope, out)
        p.play(song("a"), listOf(song("a")))
        runCurrent()
        assertEquals(listOf("load url-a-1 0", "play"), out.calls)
        assertTrue(p.state.value.playing)
    }

    @Test fun songEnds_playsNext() = runTest {
        val out = FakeOut()
        val p = Player(FakeSource(), SimpleQueue { emptyList() }, backgroundScope, out)
        p.play(song("a"), listOf(song("a"), song("b")))
        runCurrent()
        out.onEnded()
        runCurrent()
        assertEquals("load url-b-2 0", out.calls.last { it.startsWith("load") })
        assertEquals("b", p.state.value.song?.id)
    }

    @Test fun failedSong_skipsToNext() = runTest {
        val out = FakeOut()
        val p = Player(FakeSource(bad = setOf("a")), SimpleQueue { emptyList() }, backgroundScope, out)
        p.play(song("a"), listOf(song("a"), song("b")))
        runCurrent()
        assertEquals(listOf("load url-b-1 0", "play"), out.calls)
        assertNull(p.state.value.error)
        assertTrue(p.state.value.playing)
    }

    @Test fun expiredLink_resolvesAgainAtSamePosition() = runTest {
        val out = FakeOut()
        val p = Player(FakeSource(expiresAtMs = 1_000), SimpleQueue { emptyList() }, backgroundScope, out, now = { 5_000 })
        p.play(song("a"), listOf(song("a")))
        runCurrent()
        p.toggle()
        out.positionMs = 90_000
        p.toggle()
        runCurrent()
        assertEquals("load url-a-2 90000", out.calls.last { it.startsWith("load") })
    }

    @Test fun unknownExpiry_resumesWithoutResolving() = runTest {
        val out = FakeOut()
        val src = FakeSource(expiresAtMs = 0)
        val p = Player(src, SimpleQueue { emptyList() }, backgroundScope, out, now = { 5_000 })
        p.play(song("a"), listOf(song("a")))
        runCurrent()
        p.toggle(); p.toggle()
        runCurrent()
        assertEquals(1, src.resolves)
    }

    @Test fun previous_after3s_restartsSong() = runTest {
        val out = FakeOut()
        val p = Player(FakeSource(), SimpleQueue { emptyList() }, backgroundScope, out)
        p.play(song("b"), listOf(song("a"), song("b")))
        runCurrent()
        out.positionMs = 4_000
        p.previous()
        runCurrent()
        assertEquals("seek 0", out.calls.last())
        assertEquals("b", p.state.value.song?.id)
    }
}
