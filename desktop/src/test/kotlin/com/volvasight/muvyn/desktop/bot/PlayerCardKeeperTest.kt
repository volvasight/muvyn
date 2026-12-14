package com.volvasight.muvyn.desktop.bot

import com.volvasight.muvyn.data.source.Song
import com.volvasight.muvyn.player.MusicPlayer
import com.volvasight.muvyn.player.PlayerUiState
import com.volvasight.muvyn.player.Trim
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerCardKeeperTest {
    private class Player : MusicPlayer {
        override val state = MutableStateFlow(PlayerUiState())
        override val position = MutableStateFlow(0L)
        override fun playList(songs: List<Song>, startIndex: Int, from: String?) = Unit
        override fun insert(index: Int, song: Song, upcoming: List<Int>?) = Unit
        override fun skipTo(index: Int) = Unit; override fun toggle() = Unit; override fun pause() = Unit; override fun next() = Unit
        override fun previous() = Unit; override fun seekTo(ms: Long) = Unit; override fun cycleShuffle() = Unit
        override fun remove(index: Int, id: String) = Unit; override fun move(from: Int, to: Int) = Unit; override fun cycleRepeat() = Unit
        override fun setTrim(id: String, trim: Trim?, skip: Boolean) = Unit; override fun listen(atMs: Long, forMs: Long?) = Unit
    }

    /** Records what the keeper sends; an id in [deleted] can't be edited any more. */
    private class Chat : ChatOut {
        val posts = mutableListOf<Pair<String, Card>>()
        val edits = mutableListOf<Triple<String, String, Card>>()
        val deleted = mutableSetOf<String>()
        @Synchronized override fun post(channelId: String, card: Card): String { posts += channelId to card; return "m${posts.size}" }
        @Synchronized override fun edit(channelId: String, messageId: String, card: Card): Boolean {
            if (messageId in deleted) return false
            edits += Triple(channelId, messageId, card); return true
        }
        @Synchronized fun editsOf(id: String) = edits.filter { it.second == id }.map { it.third }
    }

    private fun song(i: Int) = Song("s$i", "Song $i", "Artist $i", 200, null)
    private val queue = (0 until 6).map(::song)
    private val player = Player().also { it.state.value = PlayerUiState(current = queue[0], queue = queue, currentIndex = 0, isPlaying = true, wantsPlay = true, durationMs = 200_000) }
    private val chat = Chat()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private fun keeper(tickMs: Long = 60_000) = PlayerCardKeeper(chat, player, scope, info = { "Jamming" to 2 }, addedBy = { null }, tickMs = tickMs)

    private fun eventually(what: () -> Boolean) {
        val end = System.currentTimeMillis() + 3_000
        while (!what()) { check(System.currentTimeMillis() < end) { "timed out" }; Thread.sleep(10) }
    }

    @After fun done() { scope.coroutineContext[kotlinx.coroutines.Job]!!.cancel() }

    @Test fun firstShowPosts() {
        val k = keeper()
        k.showIn("music")
        assertEquals(1, chat.posts.size)
        assertEquals("music", chat.posts[0].first)
        assertEquals("NOW PLAYING", chat.posts[0].second.lines[0])
        assertTrue(chat.posts[0].second.lines.contains("in Jamming · 2 listening"))
    }

    @Test fun secondShowRetiresFirst() {
        val k = keeper()
        k.showIn("music"); k.showIn("general")
        assertEquals(listOf(movedCard()), chat.editsOf("m1"))
        assertEquals(listOf("music", "general"), chat.posts.map { it.first })
        assertFalse(k.isLive("m1")); assertTrue(k.isLive("m2"))
    }

    @Test fun songChangeEditsAtOnce() {
        val k = keeper()
        k.showIn("music")
        player.state.value = player.state.value.copy(current = queue[1], currentIndex = 1)
        eventually { chat.editsOf("m1").isNotEmpty() }
        assertEquals("**Song 1** · Artist 1", chat.editsOf("m1").last().lines[1])
        player.state.value = player.state.value.copy(isPlaying = false, wantsPlay = false)
        eventually { chat.editsOf("m1").lastOrNull()?.lines?.first() == "PAUSED" }
    }

    @Test fun samePlayingStateNoEdit() {
        val k = keeper()
        k.showIn("music")
        player.state.value = player.state.value.copy(wantsPlay = true, durationMs = 200_001) // nothing the card shows at once
        Thread.sleep(200)
        assertEquals(0, chat.editsOf("m1").size)
    }

    @Test fun tickEditsWhilePlayingOnly() {
        val k = keeper(tickMs = 50)
        k.showIn("music")
        eventually { chat.editsOf("m1").size >= 3 }
        player.state.value = player.state.value.copy(isPlaying = false, wantsPlay = false)
        eventually { chat.editsOf("m1").lastOrNull()?.lines?.first() == "PAUSED" }
        val paused = chat.editsOf("m1").size
        Thread.sleep(300)
        assertEquals(paused, chat.editsOf("m1").size)
    }

    @Test fun stopEndsIt() {
        val k = keeper()
        k.showIn("music")
        k.stop()
        assertEquals(listOf(stoppedCard("Song 0")), chat.editsOf("m1"))
        assertFalse(k.isLive("m1"))
        player.state.value = player.state.value.copy(current = queue[1], currentIndex = 1)
        Thread.sleep(200)
        assertEquals(1, chat.edits.size)
        assertEquals(1, chat.posts.size)
    }

    @Test fun stopWinsOverTick() {
        val k = keeper(tickMs = 20)
        k.showIn("music")
        eventually { chat.editsOf("m1").isNotEmpty() }
        k.stop()
        Thread.sleep(200)
        assertEquals(stoppedCard("Song 0"), chat.editsOf("m1").last())
    }

    @Test fun deletedCardIsReposted() {
        val k = keeper()
        k.showIn("music")
        chat.deleted += "m1"
        player.state.value = player.state.value.copy(current = queue[1], currentIndex = 1)
        eventually { !k.isLive("m1") }
        player.state.value = player.state.value.copy(current = queue[2], currentIndex = 2)
        eventually { chat.posts.size == 2 }
        assertEquals("music", chat.posts[1].first)
        assertTrue(k.isLive("m2"))
        Thread.sleep(200)
        assertEquals(2, chat.posts.size) // no loop
    }

    @Test fun isLiveOnlyForCurrent() {
        val k = keeper()
        assertFalse(k.isLive("m1"))
        k.showIn("music")
        assertTrue(k.isLive("m1"))
        assertFalse(k.isLive("other"))
        assertTrue(k.live)
    }

    /** A song loading (playing, but not yet heard) is no change on the card. */
    @Test fun loadingIsNoChange() {
        val k = keeper()
        k.showIn("music")
        player.state.value = player.state.value.copy(isPlaying = false)
        Thread.sleep(200)
        assertEquals(0, chat.editsOf("m1").size)
    }

    /** Asking whether a card is live never waits for Discord (a button press asks it on Discord's own thread). */
    @Test fun isLiveDoesNotWaitForDiscord() {
        val gate = java.util.concurrent.CountDownLatch(1)
        val slow = object : ChatOut {
            override fun post(channelId: String, card: Card): String { gate.await(); return "m1" }
            override fun edit(channelId: String, messageId: String, card: Card) = true
        }
        val k = PlayerCardKeeper(slow, player, scope, info = { "Jamming" to 2 }, addedBy = { null })
        val t = Thread { k.showIn("music") }.apply { start() }
        Thread.sleep(100)
        val started = System.currentTimeMillis()
        assertFalse(k.isLive("m1")); assertFalse(k.live)
        assertTrue(System.currentTimeMillis() - started < 500)
        gate.countDown(); t.join(2_000)
        assertTrue(k.isLive("m1"))
    }

    /** A card that can't be posted (no permission there) leaves the working one as it was. */
    @Test fun failedPostKeepsOldCard() {
        val picky = object : ChatOut {
            override fun post(channelId: String, card: Card): String = if (channelId == "locked") throw IllegalStateException("Missing permission") else chat.post(channelId, card)
            override fun edit(channelId: String, messageId: String, card: Card) = chat.edit(channelId, messageId, card)
        }
        val k = PlayerCardKeeper(picky, player, scope, info = { "Jamming" to 2 }, addedBy = { null })
        assertTrue(k.showIn("music"))
        assertFalse(k.showIn("locked"))
        assertTrue(k.isLive("m1"))
        assertEquals(0, chat.editsOf("m1").size)
    }
}
