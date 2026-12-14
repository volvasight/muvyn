package com.volvasight.muvyn.desktop.bot

import com.volvasight.muvyn.player.MusicPlayer
import com.volvasight.muvyn.player.PlayerUiState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Where the cards go: the real one is Discord, tests use their own. */
interface ChatOut {
    /** Posts [card] in a channel; the new message's id. */
    fun post(channelId: String, card: Card): String
    /** False when the message is gone (someone deleted it). */
    fun edit(channelId: String, messageId: String, card: Card): Boolean
}

/**
 * The one live player card in the chat: posted, kept up to date by editing it (at once when the song, play/pause or the
 * next three change; the time bar every [tickMs] while playing), retired when a new one is posted, ended when the bot
 * leaves.
 */
class PlayerCardKeeper(
    private val out: ChatOut,
    private val player: MusicPlayer,
    private val scope: CoroutineScope,
    /** The voice channel's name and how many listen; null when the bot is in none. */
    private val info: () -> Pair<String, Int>?,
    private val addedBy: (String) -> String?,
    private val tickMs: Long = 15_000,
) {
    private val lock = Any()
    // read without the lock: a button press asks on Discord's own thread, which must never wait for a post
    @Volatile private var card: Pair<String, String>? = null
    /** The channel of a card someone deleted: the next change posts a new one there. */
    @Volatile private var lostIn: String? = null
    private var watching: Job? = null

    /** A card is live now, or one someone deleted comes back at the next change. */
    val live: Boolean get() = card != null || lostIn != null

    fun isLive(messageId: String): Boolean = card?.second == messageId

    /** A new card in [channelId]; the old one, if any, says the player moved down. False when it can't be posted there. */
    fun showIn(channelId: String): Boolean = synchronized(lock) {
        val id = runCatching { out.post(channelId, now()) }.onFailure { System.err.println("discord bot: card not posted: ${it.message}") }.getOrNull()
            ?: return false
        card?.let { (ch, old) -> runCatching { out.edit(ch, old, movedCard()) } }
        card = channelId to id
        lostIn = null
        if (watching == null) watching = watch()
        true
    }

    /** The bot left: the card says what played last and loses its buttons; nothing edits it after. */
    fun stop(): Unit = synchronized(lock) {
        watching?.cancel(); watching = null
        lostIn = null
        card?.let { (ch, id) -> runCatching { out.edit(ch, id, stoppedCard(player.state.value.current?.title)) } }
        card = null
    }

    private fun watch(): Job {
        // what the card shows now, taken before the watcher starts: a change in between still counts
        var last = shown(player.state.value)
        return scope.launch(Dispatchers.IO) {
            launch { player.state.map(::shown).collect { if (it != last) { last = it; refresh() } } }
            while (isActive) {
                delay(tickMs)
                if (player.state.value.isPlaying) refresh()
            }
        }
    }

    /** What the card shows that changes at once: the song, playing or paused, the next three. */
    private fun shown(s: PlayerUiState) = Triple(s.current?.id, s.isPlaying || s.wantsPlay, s.upNextIndices().drop(1).take(3).map { s.queue.getOrNull(it)?.id })

    private fun refresh(): Unit = synchronized(lock) {
        // stopped while this was waiting for the lock
        if (watching == null) return
        val c = card
        if (c == null) {
            lostIn?.let { ch -> lostIn = null; card = runCatching { ch to out.post(ch, now()) }.getOrNull() }
            return
        }
        val ok = runCatching { out.edit(c.first, c.second, now()) }.onFailure { System.err.println("discord bot: card not edited: ${it.message}") }.getOrDefault(true)
        if (!ok) { card = null; lostIn = c.first }
    }

    private fun now(): Card {
        val (channel, n) = info() ?: ("voice" to 0)
        return playerCard(player.state.value, player.position.value, channel, n, addedBy)
    }
}
