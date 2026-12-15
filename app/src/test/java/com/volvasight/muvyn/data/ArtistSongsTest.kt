package com.volvasight.muvyn.data

import com.volvasight.muvyn.data.source.MusicSource
import com.volvasight.muvyn.data.source.PageContent
import com.volvasight.muvyn.data.source.PageLink
import com.volvasight.muvyn.data.source.ResolvedStream
import com.volvasight.muvyn.data.source.SearchType
import com.volvasight.muvyn.data.source.Song
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class ArtistSongsTest {
    private class Source(val fail: Boolean = false) : MusicSource {
        val running = AtomicInteger(); val peak = AtomicInteger(); val pages = AtomicInteger(); val lookups = AtomicInteger()
        override suspend fun search(query: String) = emptyList<Song>()
        override suspend fun resolve(song: Song, low: Boolean): ResolvedStream = error("unused")
        override suspend fun related(song: Song) = emptyList<Song>()
        override suspend fun searchPages(query: String, type: SearchType): List<PageLink> {
            lookups.incrementAndGet()
            return listOf(PageLink(SearchType.ARTISTS, "url/$query", query, "", "img/$query"))
        }
        override suspend fun page(link: PageLink): PageContent {
            pages.incrementAndGet()
            peak.accumulateAndGet(running.incrementAndGet(), ::maxOf)
            try {
                delay(20)
                if (fail) throw java.io.IOException("offline")
                return PageContent(link.name, "", "Artist", null, (1..5).map { Song("${link.name}-$it", "t$it", link.name, 100, null) })
            } finally { running.decrementAndGet() }
        }
    }

    private fun artists(n: Int) = (1..n).map { PickedArtist("A$it", "url/A$it", null) }

    @Test fun clickingTheArtistOpensTheSongsOwnChannelNotASameNamedOne() = runBlocking {
        val s = Source()
        val song = Song("g9XtGlfPCvw", "t", "KALA", 200, null, artistUrl = "https://www.youtube.com/@KALA-dark")
        val page = s.artistPageFor(song)!!
        assertEquals(PageLink(SearchType.ARTISTS, "https://www.youtube.com/@KALA-dark", "KALA", "", null), page.link)
        assertTrue(page.fromOwnChannel)
        assertEquals(0, s.lookups.get())
    }

    @Test fun aSongWithoutAChannelFallsBackToTheName() = runBlocking {
        val s = Source()
        val song = Song("aaaaaaaaaaa", "t", "KALA", 200, null)
        val page = s.artistPageFor(song)
        assertEquals("url/KALA", page?.link?.url)
        // found by name only: a guess, never to be stored as the song's artistUrl
        assertEquals(false, page?.fromOwnChannel)
        assertEquals(1, s.lookups.get())
    }

    @Test fun aSongWithoutAChannelAsksItsOwnVideoWhoUploadedIt() = runBlocking {
        // the KALA case: no channel carried, and no artist page is named exactly "KALA MUSIC",
        // so the name search alone could only fail or land on a stranger
        val s = object : MusicSource {
            var asked = 0
            override suspend fun search(query: String) = emptyList<Song>()
            override suspend fun resolve(song: Song, low: Boolean): ResolvedStream = error("unused")
            override suspend fun related(song: Song) = emptyList<Song>()
            override suspend fun searchPages(query: String, type: SearchType) =
                listOf(PageLink(SearchType.ARTISTS, "url/thai", "KALA THAILAND", "", null))
            override suspend fun artistLinkFor(song: Song): PageLink {
                asked++
                assertEquals("g9XtGlfPCvw", song.id)
                return PageLink(SearchType.ARTISTS, "https://www.youtube.com/@KALA-dark", "KALA Music", "", null)
            }
        }
        val song = Song("g9XtGlfPCvw", "Beautifully Unfinished", "KALA MUSIC", 200, null)
        val page = s.artistPageFor(song)
        assertEquals("https://www.youtube.com/@KALA-dark", page?.link?.url)
        assertTrue(page!!.fromOwnChannel)
        assertEquals(1, s.asked)
    }

    @Test fun whenTheVideoCannotAnswerTheExactNameStillCan() = runBlocking {
        val s = object : MusicSource {
            override suspend fun search(query: String) = emptyList<Song>()
            override suspend fun resolve(song: Song, low: Boolean): ResolvedStream = error("unused")
            override suspend fun related(song: Song) = emptyList<Song>()
            override suspend fun searchPages(query: String, type: SearchType) =
                listOf(PageLink(SearchType.ARTISTS, "url/$query", query, "", null))
            override suspend fun artistLinkFor(song: Song): PageLink = throw java.io.IOException("offline")
        }
        assertEquals("url/Tulus", s.artistPageFor(Song("aaaaaaaaaaa", "t", "Tulus", 200, null))?.link?.url)
    }

    @Test fun neverMoreThanTwoRequestsAtOnceAndOnlyTheFirstSixArtists() = runBlocking {
        val s = Source()
        val got = ArtistSongs(s).load(artists(10))
        assertEquals(6, s.pages.get())
        assertTrue("peak ${s.peak.get()}", s.peak.get() <= 2)
        // three from each of six, one artist after another
        assertEquals(18, got.songs.size)
        assertEquals(listOf("A1", "A2", "A3"), got.songs.take(3).map { it.id.substringBefore('-') })
    }

    @Test fun openingHomeAgainAsksNothingWhileTheAnswersAreFresh() = runBlocking {
        val s = Source(); var t = 0L
        val loader = ArtistSongs(s, now = { t })
        loader.load(artists(3)); loader.load(artists(3))
        assertEquals(3, s.pages.get())
        // however long the app stays open, the songs picked at the start stay
        t += 7 * 24 * 60 * 60 * 1000L
        loader.load(artists(3))
        assertEquals(3, s.pages.get())
    }

    @Test fun aFailedArtistIsNotAskedAgainRightAway() = runBlocking {
        val s = Source(fail = true); var t = 0L
        val loader = ArtistSongs(s, now = { t })
        assertTrue(loader.load(artists(2)).songs.isEmpty())
        loader.load(artists(2)); loader.load(artists(2))
        assertEquals(2, s.pages.get())
        t += ArtistSongs.RETRY_MS + 1
        loader.load(artists(2))
        assertEquals(4, s.pages.get())
    }

    @Test fun anArtistPickedOfflineGetsItsPageLookedUpOnceAndKept() = runBlocking {
        val s = Source()
        val got = ArtistSongs(s).load(listOf(PickedArtist("Tulus", "", null)))
        assertEquals(PickedArtist("Tulus", "url/Tulus", "img/Tulus"), got.artists.single())
        assertEquals(1, s.lookups.get())
    }

    @Test fun eachAppStartPicksDifferentSongsButOneRunKeepsItsPicks() = runBlocking {
        val s = Source()
        val a = ArtistSongs(s, random = kotlin.random.Random(1)); val b = ArtistSongs(s, random = kotlin.random.Random(2))
        val first = a.load(artists(2)).songs.map { it.id }
        assertTrue(first != b.load(artists(2)).songs.map { it.id })
        // same instance: no reshuffle, and still one from each artist in turn
        assertEquals(first, a.load(artists(2)).songs.map { it.id })
        assertEquals(listOf("A1", "A2", "A1"), first.take(3).map { it.substringBefore('-') })
    }

    @Test fun lookupByNameNeverLandsOnADifferentArtist() = runBlocking {
        val thai = object : MusicSource {
            override suspend fun search(query: String) = emptyList<Song>()
            override suspend fun resolve(song: Song, low: Boolean): ResolvedStream = error("unused")
            override suspend fun related(song: Song) = emptyList<Song>()
            override suspend fun searchPages(query: String, type: SearchType) =
                listOf(PageLink(SearchType.ARTISTS, "url/thai", "KALA THAILAND", "", null))
        }
        assertNull(thai.lookupArtist("KALA"))
        assertNull(thai.artistPageFor(Song("g9XtGlfPCvw", "t", "KALA", 200, null)))
    }
}
