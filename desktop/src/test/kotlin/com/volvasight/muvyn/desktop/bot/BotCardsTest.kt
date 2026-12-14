package com.volvasight.muvyn.desktop.bot

import com.volvasight.muvyn.data.source.Song
import com.volvasight.muvyn.player.PlayerUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BotCardsTest {
    private fun song(i: Int, sec: Long = 200) = Song("s$i", "Song $i", "Artist $i", sec, "https://img/$i.jpg")
    private val smile = Song("smile", "Die With A Smile", "Lady Gaga", 251, "https://img/smile.jpg")

    private fun state(queue: List<Song>, index: Int = 0, playing: Boolean = true) =
        PlayerUiState(current = queue.getOrNull(index), queue = queue, currentIndex = index, isPlaying = playing, wantsPlay = playing,
            durationMs = (queue.getOrNull(index)?.durationSec ?: 0) * 1000L)

    @Test fun timeBarStartMiddleEnd() {
        assertEquals("0:00 ●─────────── 4:11", timeBar(0, 251_000))
        assertEquals("1:15 ▬▬▬●──────── 4:11", timeBar(75_000, 251_000))
        assertEquals("4:11 ▬▬▬▬▬▬▬▬▬▬▬● 4:11", timeBar(251_000, 251_000))
        assertEquals("0:00 ●─────────── 0:00", timeBar(5_000, 0)) // no length known
    }

    @Test fun playerCardLines() {
        val card = playerCard(state(listOf(smile) + (1..4).map(::song)), 75_000, "Ali's Channel", 3) { if (it == "smile") "Al!" else null }
        assertEquals(listOf(
            "NOW PLAYING",
            "**Die With A Smile** · Lady Gaga",
            "1:15 ▬▬▬●──────── 4:11",
            "added by Al! · in Ali's Channel · 3 listening",
            "Up next",
            "1. Song 1 · Artist 1",
            "2. Song 2 · Artist 2",
            "3. Song 3 · Artist 3",
        ), card.lines)
        assertEquals("https://img/smile.jpg", card.thumbnail)
        assertEquals(listOf("mb:pause", "mb:skip", "mb:queue", "mb:leave"), card.buttons.map { it.id })
        assertEquals(listOf("Pause", "Skip", "Queue", "Leave"), card.buttons.map { it.label })
        assertTrue(card.buttons.single { it.id == "mb:leave" }.danger)
    }

    @Test fun pausedKickerAndPlayButton() {
        val card = playerCard(state(listOf(smile), playing = false), 0, "Jam", 1) { null }
        assertEquals("PAUSED", card.lines[0])
        assertEquals("in Jam · 1 listening", card.lines[3])
        assertEquals(CardButton("mb:play", "Play"), card.buttons[0])
    }

    @Test fun upNextZeroToThree() {
        fun next(n: Int) = playerCard(state(listOf(smile) + (1..n).map(::song)), 0, "Jam", 1) { null }.lines.drop(4)
        assertEquals(emptyList<String>(), next(0))
        assertEquals(listOf("Up next", "1. Song 1 · Artist 1"), next(1))
        assertEquals(4, next(3).size)
        assertEquals(4, next(9).size)
    }

    @Test fun upNextFollowsShuffleOrder() {
        val q = listOf(smile) + (1..4).map(::song)
        val s = state(q).copy(shuffle = true, order = listOf(0, 3, 1, 4, 2))
        assertEquals(listOf("Up next", "1. Song 3 · Artist 3", "2. Song 1 · Artist 1", "3. Song 4 · Artist 4"), playerCard(s, 0, "Jam", 1) { null }.lines.drop(4))
    }

    @Test fun noCoverNoThumbnail() {
        assertNull(playerCard(state(listOf(smile.copy(thumbnailUrl = null))), 0, "Jam", 1) { null }.thumbnail)
        // a local file's cover is a path on this computer, which Discord can't show
        assertNull(playerCard(state(listOf(smile.copy(thumbnailUrl = "/home/ali/Music/cover.jpg"))), 0, "Jam", 1) { null }.thumbnail)
        assertNull(addedCard(smile.copy(thumbnailUrl = null), 2, "Al!").thumbnail)
    }

    @Test fun queuePages() {
        val s = state(listOf(smile) + (1..25).map { song(it, 180) })
        val first = queueCard(s, 1)
        assertEquals("Queue · 25 songs · 1 h 15 min", first.lines[0])
        assertEquals(11, first.lines.size)
        assertEquals("1. Song 1 · Artist 1 · 3:00", first.lines[1])
        assertEquals(listOf(CardButton("mb:page:0", "◀ Previous", disabled = true), CardButton("mb:page", "1 / 3", disabled = true), CardButton("mb:page:2", "Next ▶")), first.buttons)
        val last = queueCard(s, 3)
        assertEquals(6, last.lines.size)
        assertEquals("21. Song 21 · Artist 21 · 3:00", last.lines[1])
        assertEquals(listOf(CardButton("mb:page:2", "◀ Previous"), CardButton("mb:page", "3 / 3", disabled = true), CardButton("mb:page:4", "Next ▶", disabled = true)), last.buttons)
    }

    @Test fun queueTotalUnderAnHour() {
        assertEquals("Queue · 2 songs · 7 min", queueCard(state(listOf(smile, song(1, 200), song(2, 220))), 1).lines[0])
        assertEquals("Queue · 1 song · 3 min", queueCard(state(listOf(smile, song(1, 200))), 1).lines[0])
    }

    @Test fun emptyQueue() {
        val c = queueCard(state(listOf(smile)), 1)
        assertEquals(listOf("Queue · 0 songs", "Nothing up next."), c.lines)
        assertEquals("1 / 1", c.buttons[1].label)
    }

    @Test fun pageClampsWhenQueueShrinks() {
        val c = queueCard(state(listOf(smile) + (1..12).map(::song)), 5)
        assertEquals("2 / 2", c.buttons[1].label)
        assertEquals("11. Song 11 · Artist 11 · 3:20", c.lines[1])
        assertEquals("1 / 1", queueCard(state(listOf(smile) + (1..3).map(::song)), 0).buttons[1].label)
    }

    @Test fun addedCardTexts() {
        val added = addedCard(smile, 14, "Al!")
        assertEquals(listOf("Added **Die With A Smile** · Lady Gaga", "14th in queue · added by Al!"), added.lines)
        assertEquals("https://img/smile.jpg", added.thumbnail)
        assertEquals(listOf("Playing **Die With A Smile** · Lady Gaga"), addedCard(smile, null, "Al!").lines)
        assertEquals(listOf("Added **Die With A Smile** · Lady Gaga", "2nd in queue"), addedCard(smile, 2, "").lines)
    }

    @Test fun playlistCardText() {
        val c = playlistCard("Gym", listOf(song(1), song(2)))
        assertEquals(listOf("Playing **Gym** · 2 songs"), c.lines)
        assertEquals("https://img/1.jpg", c.thumbnail)
    }

    @Test fun stoppedAndMoved() {
        assertEquals(Card(null, listOf("Stopped · Die With A Smile")), stoppedCard("Die With A Smile"))
        assertEquals(Card(null, listOf("Stopped")), stoppedCard(null))
        assertEquals(Card(null, listOf("The player moved down ↓")), movedCard())
    }

    @Test fun longTitlesAreCut() {
        val long = smile.copy(title = "P!nk - Just Give Me a Reason (Official Video) ft. Nate Ruess " + "x".repeat(60), artist = "a".repeat(100))
        val line = addedCard(long, null, "Al!").lines[0]
        val title = line.removePrefix("Playing **").substringBefore("**")
        assertEquals(80, title.length); assertTrue(title.endsWith("…"))
        assertEquals(80, line.substringAfter("** · ").length)
        assertTrue(playerCard(state(listOf(long)), 0, "Jam", 1) { null }.lines[1].length < 200)
    }

    /** While a song loads the player isn't "playing" yet, but it is meant to: the card says so, and offers Pause. */
    @Test fun loadingShowsPlaying() {
        val card = playerCard(state(listOf(smile)).copy(isPlaying = false, wantsPlay = true), 0, "Jam", 1) { null }
        assertEquals("NOW PLAYING", card.lines[0])
        assertEquals(CardButton("mb:pause", "Pause"), card.buttons[0])
    }
}
