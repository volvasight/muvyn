package com.volvasight.muvyn.desktop.bot

import com.volvasight.muvyn.data.source.Song
import com.volvasight.muvyn.player.PlayerUiState

/** A button under a card; [id] is what Discord sends back when it is pressed. */
data class CardButton(val id: String, val label: String, val danger: Boolean = false, val disabled: Boolean = false)

/** What one of the bot's messages says, without Discord: a picture beside the text, the lines, the buttons. */
data class Card(val thumbnail: String?, val lines: List<String>, val buttons: List<CardButton> = emptyList())

private const val BAR = 12
private const val QUEUE_PAGE = 10

/** `1:15 ▬▬▬●──────── 4:11`: 12 segments, the dot where the song is. */
fun timeBar(posMs: Long, durMs: Long): String {
    val at = if (durMs <= 0) 0 else ((posMs.coerceIn(0, durMs).toDouble() / durMs) * BAR).toInt().coerceAtMost(BAR - 1)
    val pos = if (durMs <= 0) 0 else posMs.coerceIn(0, durMs)
    return "${clock(pos)} ${"▬".repeat(at)}●${"─".repeat(BAR - 1 - at)} ${clock(durMs.coerceAtLeast(0))}"
}

/** The live player: what plays, how far, who added it, where, and the next three. */
fun playerCard(s: PlayerUiState, posMs: Long, channel: String, listeners: Int, addedBy: (String) -> String?): Card {
    val cur = s.current
    // a song still loading isn't playing yet, but it is meant to
    val playing = s.isPlaying || s.wantsPlay
    val lines = mutableListOf(if (playing) "NOW PLAYING" else "PAUSED")
    if (cur != null) {
        lines += "**${cut(cur.title)}** · ${cut(cur.artist)}"
        lines += timeBar(posMs, s.durationMs)
    } else lines += "Nothing playing"
    val where = "in $channel · $listeners listening"
    lines += cur?.let(Song::id)?.let(addedBy)?.let { "added by $it · $where" } ?: where
    val next = upNext(s).take(3)
    if (next.isNotEmpty()) {
        lines += "Up next"
        next.forEachIndexed { i, song -> lines += "${i + 1}. ${cut(song.title)} · ${cut(song.artist)}" }
    }
    val buttons = listOf(
        if (playing) CardButton("mb:pause", "Pause") else CardButton("mb:play", "Play"),
        CardButton("mb:skip", "Skip"), CardButton("mb:queue", "Queue"), CardButton("mb:leave", "Leave", danger = true),
    )
    return Card(cover(cur), lines, buttons)
}

/** The songs after the playing one, 10 a page; [page] counts from 1 and is kept within the pages there are now. */
fun queueCard(s: PlayerUiState, page: Int): Card {
    val songs = upNext(s)
    val pages = maxOf(1, (songs.size + QUEUE_PAGE - 1) / QUEUE_PAGE)
    val p = page.coerceIn(1, pages)
    val lines = mutableListOf(if (songs.isEmpty()) "Queue · 0 songs" else "Queue · ${songs.size} ${if (songs.size == 1) "song" else "songs"} · ${length(songs.sumOf { it.durationSec })}")
    if (songs.isEmpty()) lines += "Nothing up next."
    songs.withIndex().drop((p - 1) * QUEUE_PAGE).take(QUEUE_PAGE).forEach { (i, song) ->
        lines += "${i + 1}. ${cut(song.title)} · ${cut(song.artist)} · ${clock(song.durationSec * 1000)}"
    }
    return Card(null, lines, listOf(
        CardButton("mb:page:${p - 1}", "◀ Previous", disabled = p == 1),
        CardButton("mb:page", "$p / $pages", disabled = true),
        CardButton("mb:page:${p + 1}", "Next ▶", disabled = p == pages),
    ))
}

/** /play's answer: added to the queue ([nth] its place), or playing now when [nth] is null. */
fun addedCard(song: Song, nth: Int?, by: String): Card {
    val what = "**${cut(song.title)}** · ${cut(song.artist)}"
    val lines = if (nth == null) listOf("Playing $what") else listOf("Added $what", "${ordinal(nth)} in queue" + if (by.isNotEmpty()) " · added by $by" else "")
    return Card(cover(song), lines)
}

fun playlistCard(name: String, songs: List<Song>): Card =
    Card(cover(songs.firstOrNull()), listOf("Playing **${cut(name)}** · ${songs.size} ${if (songs.size == 1) "song" else "songs"}"))

fun stoppedCard(lastTitle: String?): Card = Card(null, listOf(lastTitle?.let { "Stopped · ${cut(it)}" } ?: "Stopped"))

fun movedCard(): Card = Card(null, listOf("The player moved down ↓"))

private fun upNext(s: PlayerUiState): List<Song> = s.upNextIndices().drop(1).mapNotNull { s.queue.getOrNull(it) }

/** Only a picture on the web can be shown in Discord; a local song's cover is a file on this computer. */
private fun cover(song: Song?): String? = song?.thumbnailUrl?.takeIf { it.startsWith("https://") || it.startsWith("http://") }

/** Long titles (some are whole video names) cut to 80 characters. */
private fun cut(text: String): String = if (text.length <= 80) text else text.take(79) + "…"

private fun length(sec: Long): String {
    val min = (sec + 30) / 60
    return if (min >= 60) "${min / 60} h ${min % 60} min" else "$min min"
}
