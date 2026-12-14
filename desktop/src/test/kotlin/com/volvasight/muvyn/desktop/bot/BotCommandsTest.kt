package com.volvasight.muvyn.desktop.bot

import com.volvasight.muvyn.player.Trim
import com.volvasight.muvyn.data.source.Song
import com.volvasight.muvyn.player.MusicPlayer
import com.volvasight.muvyn.player.PlayerUiState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BotCommandsTest {
    /** Keeps a queue the way the desktop player does: insert shifts, skipTo plays, the shuffle order gets new songs at its end. */
    private class Player : MusicPlayer {
        override val state = MutableStateFlow(PlayerUiState())
        override val position = MutableStateFlow(0L)
        fun set(queue: List<Song>, index: Int = 0, playing: Boolean, order: List<Int>? = null) {
            state.value = PlayerUiState(current = queue.getOrNull(index), queue = queue, currentIndex = index, isPlaying = playing, wantsPlay = playing,
                shuffle = order != null, order = order, durationMs = (queue.getOrNull(index)?.durationSec ?: 0) * 1000L)
        }
        override fun playList(songs: List<Song>, startIndex: Int, from: String?) = set(songs, startIndex, true)
        override fun insert(index: Int, song: Song, upcoming: List<Int>?) {
            val s = state.value
            val q = s.queue.toMutableList().also { it.add(index, song) }
            val cur = if (index <= s.currentIndex && s.queue.isNotEmpty()) s.currentIndex + 1 else s.currentIndex
            state.value = s.copy(queue = q, currentIndex = cur, current = q[cur], order = s.order?.map { if (it >= index) it + 1 else it }?.plus(index))
        }
        override fun skipTo(index: Int) { val s = state.value; state.value = s.copy(currentIndex = index, current = s.queue[index], isPlaying = true, wantsPlay = true, order = s.order?.let { o -> o.drop(o.indexOf(index).coerceAtLeast(0)) }) }
        override fun toggle() { val s = state.value; state.value = s.copy(isPlaying = !s.isPlaying, wantsPlay = !s.wantsPlay) }
        override fun pause() { state.value = state.value.copy(isPlaying = false, wantsPlay = false) }
        var nexts = 0
        override fun next() { nexts++ }
        override fun previous() = Unit; override fun seekTo(ms: Long) = Unit; override fun cycleShuffle() = Unit
        override fun remove(index: Int, id: String) = Unit; override fun move(from: Int, to: Int) = Unit; override fun cycleRepeat() = Unit
        override fun setTrim(id: String, trim: Trim?, skip: Boolean) = Unit; override fun listen(atMs: Long, forMs: Long?) = Unit
    }

    private fun song(i: Int) = Song("s$i", "Song $i", "Artist $i", 200L + i, null)
    private val found = Song("f", "Hujan Pagi", "Kala Biru", 211, null)
    private val player = Player()
    private var place: BotPlace? = BotPlace("srv", "MUVYN Kitchen", "jam", "Jamming")
    private val gym = (1..5).map(::song)
    private val commands = BotCommands(
        player,
        search = { q -> if (q == "nothing") emptyList() else listOf(found, song(99)) },
        playlists = { listOf<Pair<String, suspend () -> List<Song>>>("Saved songs" to { listOf(song(7)) }, "Gym" to { gym }, "Gym slow" to { emptyList() }) },
        place = { place },
        isLive = { it == "live" },
        rules = { if (it == "srv") rules else ServerRules() },
        owners = { setOf("owner") },
        channels = { setOf("music", "general", "jam", "lobby") },
        voiceName = { _, id -> mapOf("jam" to "Jamming", "lobby" to "Lobby")[id] },
    )
    private var rules = ServerRules(djRoles = listOf(Named("dj", "DJ")), djPeople = listOf(Named("budi", "Budi")))
    private val inJam = Caller("srv", "jam", "Jamming", userId = "owner")
    private val friend = Caller("srv", "jam", "Jamming", userId = "sari", roleIds = setOf("member"), channelId = "general", channelName = "general")

    /** A reply's words: a text, or a card's lines. */
    private fun text(r: Reply) = when (r) { is Reply.Text -> r.text; is Reply.Card -> r.card.lines.joinToString("\n"); else -> error("$r") }

    @Test fun notInVoice() = runBlocking {
        assertEquals("Join a voice channel first.", text(commands.play(Caller("srv", null, null), "x")))
    }

    @Test fun wrongChannel() = runBlocking {
        assertEquals("Join Jamming first.", text(commands.play(Caller("srv", "lobby", "Lobby"), "x")))
        assertEquals("Join Jamming first.", text(commands.skip(Caller("srv", "lobby", "Lobby", userId = "owner"))))
    }

    @Test fun otherServer() = runBlocking {
        assertEquals("Playing in MUVYN Kitchen right now.", text(commands.play(Caller("other", "v", "Voice"), "x")))
    }

    @Test fun playBringsBot() = runBlocking {
        place = null
        player.set(emptyList(), playing = false)
        val r = commands.play(Caller("srv", "lobby", "Lobby"), "hujan pagi")
        assertEquals(Reply.Join("srv", "lobby", Reply.Card(addedCard(found, null, ""))), r)
        assertEquals("I'm not in a voice channel. Use /play or /playlist.", text(commands.skip(Caller("srv", "lobby", "Lobby", userId = "owner"))))
    }

    @Test fun playAddsToEndWhilePlaying() = runBlocking {
        player.set((0 until 12).map(::song), index = 0, playing = true)
        assertEquals("Added **Hujan Pagi** · Kala Biru\n12th in queue", text(commands.play(inJam, "hujan pagi")))
        assertEquals(found, player.state.value.queue.last())
        assertEquals(0, player.state.value.currentIndex)
    }

    @Test fun playAddsToEndOfShuffleOrder() = runBlocking {
        player.set((0 until 4).map(::song), index = 2, playing = true, order = listOf(2, 0, 3, 1))
        assertEquals("Added **Hujan Pagi** · Kala Biru\n4th in queue", text(commands.play(inJam, "hujan pagi")))
        assertEquals(4, player.state.value.order!!.last())
    }

    @Test fun playStartsNowWhenPaused() = runBlocking {
        val q = (0 until 300).map(::song)
        player.set(q, index = 40, playing = false)
        assertEquals("Playing **Hujan Pagi** · Kala Biru", text(commands.play(inJam, "hujan pagi")))
        val s = player.state.value
        assertEquals(found, s.current); assertEquals(41, s.currentIndex); assertTrue(s.isPlaying)
        assertEquals(301, s.queue.size); assertEquals(song(41), s.queue[42])
    }

    @Test fun playIntoEmptyQueue() = runBlocking {
        player.set(emptyList(), playing = false)
        assertEquals("Playing **Hujan Pagi** · Kala Biru", text(commands.play(inJam, "hujan pagi")))
        assertEquals(listOf(found), player.state.value.queue)
        assertTrue(player.state.value.isPlaying)
    }

    @Test fun nothingFound() = runBlocking {
        assertEquals("Nothing found for \"nothing\".", text(commands.play(inJam, "nothing")))
    }

    @Test fun unknownPlaylist() = runBlocking {
        assertEquals("No playlist called \"Chill\".", text(commands.playlist(inJam, "Chill")))
    }

    @Test fun playlistReplacesQueue() = runBlocking {
        player.set((0 until 3).map(::song), playing = true)
        assertEquals("Playing **Gym** · 5 songs", text(commands.playlist(inJam, "gym")))
        assertEquals(gym, player.state.value.queue)
    }

    @Test fun queueAnswersWithPages() = runBlocking {
        player.set((0 until 30).map(::song), index = 5, playing = true)
        assertEquals(Reply.Card(queueCard(player.state.value, 1)), commands.queue(inJam))
        assertEquals("Queue · 24 songs · 1 h 27 min", text(commands.queue(inJam)).lines()[0])
        assertEquals(Reply.Card(queueCard(player.state.value, 3)), commands.queue(inJam, page = 3))
    }

    @Test fun nowPlayingShowsPlayer() = runBlocking {
        player.set(listOf(found), playing = true)
        assertEquals(Reply.ShowPlayer, commands.nowPlaying(inJam))
        player.set(emptyList(), playing = false)
        assertEquals("Nothing playing.", text(commands.nowPlaying(inJam)))
    }

    @Test fun pauseResumeSkip() = runBlocking {
        player.set(listOf(found, song(1)), playing = true)
        assertEquals("Paused.", text(commands.pause(inJam))); assertTrue(!player.state.value.isPlaying)
        assertEquals("Playing.", text(commands.resume(inJam))); assertTrue(player.state.value.isPlaying)
        assertEquals("Playing.", text(commands.resume(inJam))); assertTrue(player.state.value.isPlaying) // already playing: no toggle off
        assertEquals("Skipped.", text(commands.skip(inJam))); assertEquals(1, player.nexts)
    }

    @Test fun autocompleteFilters() = runBlocking {
        assertEquals(listOf("Gym", "Gym slow"), commands.playlistNames("gy"))
        assertEquals(listOf("Saved songs", "Gym", "Gym slow"), commands.playlistNames(""))
    }

    private fun refused(r: Reply, words: String) {
        assertEquals(Reply.Text("You don't have permission to $words.", private = true), r)
    }

    @Test fun nonDjCantSkip() { player.set(listOf(found, song(1)), playing = true); refused(commands.skip(friend), "skip"); assertEquals(0, player.nexts) }
    @Test fun nonDjCantPause() { player.set(listOf(found), playing = true); refused(commands.pause(friend), "pause"); assertTrue(player.state.value.isPlaying) }
    @Test fun nonDjCantResume() { refused(commands.resume(friend), "resume") }
    @Test fun nonDjCantPlaylist() = runBlocking { refused(commands.playlist(friend, "gym"), "play a playlist") }
    @Test fun nonDjCantLeave() { refused(commands.leave(friend), "make me leave") }

    @Test fun everyoneCanPlay() = runBlocking {
        player.set(emptyList(), playing = false)
        assertEquals(Reply.Card(addedCard(found, null, "")), commands.play(friend, "hujan pagi"))
        assertEquals("Queue · 0 songs\nNothing up next.", text(commands.queue(friend)))
    }

    @Test fun roleDjCanSkip() { assertEquals(Reply.Text("Skipped."), commands.skip(friend.copy(roleIds = setOf("dj")))) }
    @Test fun personDjCanSkip() { assertEquals(Reply.Text("Skipped."), commands.skip(friend.copy(userId = "budi"))) }
    @Test fun ownerCanSkip() { rules = ServerRules(); assertEquals(Reply.Text("Skipped."), commands.skip(friend.copy(userId = "owner"))) }

    @Test fun onlyTheseRefusesElsewhere() {
        rules = rules.copy(onlyChannels = listOf(Named("gone", "old"), Named("music", "music")))
        assertEquals(Reply.Text("I only answer in #music.", private = true), commands.queue(friend))
        assertEquals("Nothing in the queue.", text(commands.queue(friend.copy(channelId = "music"))))
    }

    @Test fun ownerSkipsWhere() {
        rules = rules.copy(onlyChannels = listOf(Named("music", "music")))
        assertEquals("Nothing in the queue.", text(commands.queue(friend.copy(userId = "owner"))))
    }

    @Test fun cantPlayInUnlistedVoice() = runBlocking {
        rules = rules.copy(onlyChannels = listOf(Named("general", "general"), Named("lobby", "Lobby")))
        place = null
        assertEquals(Reply.Text("I can't play in Jamming.", private = true), commands.play(friend, "hujan pagi"))
        assertEquals(Reply.Text("I can't play in Jamming.", private = true), commands.playlist(friend.copy(roleIds = setOf("dj")), "gym"))
        assertTrue(commands.play(friend.copy(voiceChannelId = "lobby", voiceChannelName = "Lobby"), "hujan pagi") is Reply.Join)
    }

    @Test fun nothingFoundIsPrivate() = runBlocking {
        assertEquals(Reply.Text("Nothing found for \"nothing\".", private = true), commands.play(friend, "nothing"))
        assertEquals(Reply.Text("No playlist called \"Chill\".", private = true), commands.playlist(inJam, "Chill"))
    }

    @Test fun voiceRefusalsArePrivate() {
        assertEquals(Reply.Text("Join Jamming first.", private = true), commands.queue(friend.copy(voiceChannelId = "lobby", voiceChannelName = "Lobby")))
    }

    @Test fun checkComesBeforeTheCommand() {
        assertEquals(Reply.Text("You don't have permission to skip.", private = true), commands.check(friend, Act.SKIP))
        assertEquals(null, commands.check(friend, Act.PLAY))
        assertEquals(Reply.Text("Join a voice channel first.", private = true), commands.check(friend.copy(voiceChannelId = null, voiceChannelName = null), Act.QUEUE))
    }

    @Test fun noMemberRefused() = runBlocking {
        val nobody = Caller("srv", "jam", "Jamming")
        refused(commands.skip(nobody), "skip")
        refused(commands.leave(nobody), "make me leave")
        player.set(emptyList(), playing = false)
        assertEquals(Reply.Card(addedCard(found, null, "")), commands.play(nobody, "hujan pagi"))
    }

    @Test fun playRemembersWhoAdded() = runBlocking {
        player.set(listOf(song(1)), playing = true)
        assertEquals(Reply.Card(addedCard(found, 1, "Sari")), commands.play(friend.copy(userName = "Sari"), "hujan pagi"))
        assertEquals("Sari", commands.addedBy("f"))
    }

    /** The voice list only limits where /play brings the bot: next to it, friends can always add songs. */
    @Test fun unlistedVoiceAllowedWhereTheBotIs() = runBlocking {
        rules = rules.copy(onlyChannels = listOf(Named("general", "general"), Named("lobby", "Lobby")))
        player.set(emptyList(), playing = false)
        assertEquals(Reply.Card(addedCard(found, null, "")), commands.play(friend, "hujan pagi"))
    }

    /** A thread counts as its parent channel: a thread under #music answers when only #music is listed. */
    @Test fun threadUnderListedChannelAnswers() {
        rules = rules.copy(onlyChannels = listOf(Named("music", "music")))
        assertEquals("Nothing in the queue.", text(commands.queue(friend.copy(channelId = "thread-1", channelName = "song ideas", parentChannelId = "music"))))
        assertEquals(Reply.Text("I only answer in #music.", private = true), commands.queue(friend.copy(channelId = "thread-2", parentChannelId = "general")))
    }

    @Test fun playAnswersWithCard() = runBlocking {
        player.set(listOf(song(1)), playing = true)
        val r = commands.play(friend.copy(userName = "Sari"), "hujan pagi") as Reply.Card
        assertEquals(listOf("Added **Hujan Pagi** · Kala Biru", "1st in queue · added by Sari"), r.card.lines)
        assertTrue(!r.private)
    }

    @Test fun playlistAnswersWithCard() = runBlocking {
        assertEquals(Reply.Card(playlistCard("Gym", gym)), commands.playlist(inJam, "gym"))
    }

    @Test fun nonDjSkipButtonRefusedPrivately() {
        player.set(listOf(found, song(1)), playing = true)
        assertEquals(Reply.Text("You don't have permission to skip.", private = true), commands.button(friend, "mb:skip", "live"))
        assertEquals(Reply.Text("You don't have permission to make me leave.", private = true), commands.button(friend, "mb:leave", "live"))
        assertEquals(Reply.Text("You don't have permission to pause.", private = true), commands.button(friend, "mb:pause", "live"))
        assertEquals(Reply.Text("You don't have permission to resume.", private = true), commands.button(friend, "mb:play", "live"))
        assertEquals(0, player.nexts); assertTrue(player.state.value.isPlaying)
    }

    @Test fun djSkipButtonSkips() {
        player.set(listOf(found, song(1)), playing = true)
        assertEquals(Reply.Done, commands.button(friend.copy(roleIds = setOf("dj")), "mb:skip", "live"))
        assertEquals(1, player.nexts)
        assertEquals(Reply.Done, commands.button(inJam, "mb:pause", "live")); assertTrue(!player.state.value.isPlaying)
        assertEquals(Reply.Done, commands.button(inJam, "mb:play", "live")); assertTrue(player.state.value.isPlaying)
        assertEquals(Reply.Done, commands.button(inJam, "mb:leave", "live"))
    }

    /** The card sits in a channel the bot chose, so "Only these" doesn't stop its buttons. */
    @Test fun buttonsSkipWhere() {
        rules = rules.copy(onlyChannels = listOf(Named("music", "music")))
        player.set(listOf(found, song(1)), playing = true)
        assertEquals(Reply.Done, commands.button(friend.copy(channelId = "jam", roleIds = setOf("dj")), "mb:skip", "live"))
    }

    @Test fun queueButtonIsPrivate() {
        player.set((0 until 15).map(::song), playing = true)
        assertEquals(Reply.Card(queueCard(player.state.value, 1), private = true), commands.button(friend, "mb:queue", "live"))
    }

    @Test fun pageButtonsTurnPages() {
        player.set((0 until 25).map(::song), playing = true)
        assertEquals(Reply.EditCard(queueCard(player.state.value, 2)), commands.button(friend, "mb:page:2", "an-old-queue-card"))
    }

    @Test fun pressOnOldPlayerSaysStopped() {
        player.set(listOf(found, song(1)), playing = true)
        assertEquals(Reply.Text("This player has stopped.", private = true), commands.button(inJam, "mb:skip", "old"))
        assertEquals(0, player.nexts)
    }

    /** Play pressed while a song loads must not pause it. */
    @Test fun resumeWhileLoadingKeepsPlaying() {
        player.set(listOf(found, song(1)), playing = true)
        player.state.value = player.state.value.copy(isPlaying = false)
        assertEquals(Reply.Done, commands.button(inJam, "mb:play", "live"))
        assertTrue(player.state.value.wantsPlay)
        assertEquals("Playing.", text(commands.resume(inJam)))
        assertTrue(player.state.value.wantsPlay)
    }
}
