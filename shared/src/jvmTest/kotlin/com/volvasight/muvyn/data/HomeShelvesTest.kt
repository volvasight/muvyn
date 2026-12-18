package com.volvasight.muvyn.data

import com.volvasight.muvyn.data.source.MusicSource
import com.volvasight.muvyn.data.source.PageContent
import com.volvasight.muvyn.data.source.PageLink
import com.volvasight.muvyn.data.source.ResolvedStream
import com.volvasight.muvyn.data.source.SearchType
import com.volvasight.muvyn.data.source.Song
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class HomeShelvesTest {
    private val prefs = MemoryPrefs()
    private val settings = Settings(prefs)
    private var t = 1_800_000_000_000L
    private var failing = false
    private var low = false
    private val browseCalls = mutableListOf<String>()
    private var trendingCalls = 0

    private fun song(id: String, artist: String, artistUrl: String? = null) =
        Song(id, "Song $id", artist, 180, "https://img/$id", artistUrl = artistUrl)

    private fun release(name: String, by: String, year: Int) =
        PageLink(SearchType.ALBUMS, "https://music.youtube.com/playlist?list=OLAK$name", name, by, "https://img/$name", year = year, releaseKind = "Single")

    private val pages = mapOf(
        // the seed artist: fans also like Fan A and Fan B, plus its own top songs as the top-up
        "UCseed" to PageContent(
            "Seed Artist", "", "Artist", null,
            songs = listOf(song("seed1", "Seed Artist"), song("seed2", "Seed Artist")),
            fansAlsoLike = listOf(
                PageLink(SearchType.ARTISTS, "https://music.youtube.com/channel/UCfana", "Fan A", "", null),
                PageLink(SearchType.ARTISTS, "https://music.youtube.com/channel/UCfanb", "Fan B", "", null),
            ),
            latestRelease = release("SeedNew", "Seed Artist", 2026),
        ),
        "UCfana" to PageContent("Fan A", "", "Artist", null, listOf(song("a1", "Fan A"), song("a2", "Fan A"))),
        "UCfanb" to PageContent("Fan B", "", "Artist", null, listOf(song("b1", "Fan B"), song("b2", "Fan B"))),
        "UCstar" to PageContent("Star", "", "Artist", null, emptyList(), latestRelease = release("StarNew", "Star", 2025)),
    )

    private val source = object : MusicSource {
        override suspend fun search(query: String): List<Song> = error("shelves never search")
        override suspend fun resolve(song: Song, low: Boolean): ResolvedStream = error("shelves never resolve")
        override suspend fun related(song: Song): List<Song> = error("shelves never ask related")
        override suspend fun browseArtist(link: PageLink): PageContent? {
            browseCalls += link.url
            if (failing) throw IOException("offline")
            return pages[channelOf(link.url)]
        }
        override suspend fun trendingSongs(): List<Song> {
            trendingCalls++
            if (failing) throw IOException("offline")
            return (1..12).map { song("trend$it", "Chart Artist") }
        }
    }

    private fun shelves() = HomeShelves(source, prefs, settings, low = { low }, scope = CoroutineScope(Job()), clock = { t }, delayMs = 0)

    private val seedSong = song("heard1", "Seed Artist", "https://music.youtube.com/channel/UCseed")

    @Test fun becauseAndReleasesComeFromTheBrowse() = runBlocking {
        settings.setArtists(listOf(PickedArtist("Star", "https://music.youtube.com/channel/UCstar", null)))
        val s = shelves()
        s.load(listOf(seedSong))
        val state = s.state.value
        assertEquals("Seed Artist", state.becauseArtist)
        // fans' top songs interleaved first, the seed artist's own as top-up, the heard song itself left out
        assertEquals(listOf("a1", "b1", "a2", "b2", "seed1", "seed2"), state.because.map { it.id })
        assertEquals(listOf("StarNew"), state.releases.map { it.name })
        // a listener with history is not new: the chart is never asked for
        assertTrue(state.trending.isEmpty())
        assertEquals(0, trendingCalls)
    }

    @Test fun newListenerGetsTrendingAndNoBecause() = runBlocking {
        val s = shelves()
        s.load(emptyList())
        assertTrue(s.state.value.because.isEmpty())
        assertEquals(10, s.state.value.trending.size)
        assertEquals(1, trendingCalls)
        assertTrue(browseCalls.isEmpty())
    }

    @Test fun failureHidesTheShelvesAndIsNotRetriedAtOnce() = runBlocking {
        failing = true
        val s = shelves()
        s.load(listOf(seedSong))
        assertTrue(s.state.value.because.isEmpty())
        val calls = browseCalls.size
        s.load(listOf(seedSong))
        assertEquals(calls, browseCalls.size)
        // after the retry wait it asks again
        t += SHELF_RETRY_MS + 1
        s.load(listOf(seedSong))
        assertTrue(browseCalls.size > calls)
    }

    @Test fun keptAnswersShowWithoutAskingAndSurviveAFailedRefresh() = runBlocking {
        settings.setArtists(listOf(PickedArtist("Star", "https://music.youtube.com/channel/UCstar", null)))
        shelves().load(listOf(seedSong))
        val calls = browseCalls.size
        // a fresh run inside the kept answers' age: shown from prefs, nothing asked
        val again = shelves()
        again.load(listOf(seedSong))
        assertEquals(calls, browseCalls.size)
        assertEquals(listOf("a1", "b1", "a2", "b2", "seed1", "seed2"), again.state.value.because.map { it.id })
        assertEquals(listOf("StarNew"), again.state.value.releases.map { it.name })
        // stale and offline: the kept answers stand instead of the rows vanishing
        t += BECAUSE_MAX_AGE_MS + 1
        failing = true
        val stale = shelves()
        stale.load(listOf(seedSong))
        assertEquals(listOf("a1", "b1", "a2", "b2", "seed1", "seed2"), stale.state.value.because.map { it.id })
    }

    @Test fun aDifferentSeedDoesNotShowTheOldBecause() = runBlocking {
        shelves().load(listOf(seedSong))
        failing = true
        val other = song("heard2", "Star", "https://music.youtube.com/channel/UCstar")
        val s = shelves()
        s.load(listOf(other))
        assertTrue(s.state.value.because.isEmpty())
        assertEquals("", s.state.value.becauseArtist)
    }

    @Test fun seedWithoutAChannelAndDataSaverAskNothing() = runBlocking {
        val s = shelves()
        s.load(listOf(song("heard1", "Seed Artist")))
        assertTrue(s.state.value.because.isEmpty())
        assertTrue(browseCalls.isEmpty())
        low = true
        val saver = shelves()
        saver.load(emptyList())
        assertTrue(saver.state.value.trending.isEmpty())
        assertEquals(0, trendingCalls)
    }
}
