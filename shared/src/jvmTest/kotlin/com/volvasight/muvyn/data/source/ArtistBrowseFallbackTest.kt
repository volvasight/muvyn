package com.volvasight.muvyn.data.source

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/** Artist pages come from the InnerTube browse; everything it can't answer falls back to the older source. */
class ArtistBrowseFallbackTest {
    private val artist = PageLink(SearchType.ARTISTS, "https://music.youtube.com/channel/UCx", "Lune Aveline", "", null)
    private val album = PageLink(SearchType.ALBUMS, "https://music.youtube.com/playlist?list=OLAKx", "Kid A", "Radiohead", null)

    private fun page(name: String, songs: Int = 1) =
        PageContent(name, "", "Artist", null, (1..songs).map { Song("s$it", "Song $it", name, 200, null) })

    private class Fake(val answer: suspend (PageLink) -> PageContent) : MusicSource {
        val asked = mutableListOf<PageLink>()
        override suspend fun search(query: String) = emptyList<Song>()
        override suspend fun resolve(song: Song, low: Boolean) = error("not asked")
        override suspend fun related(song: Song) = emptyList<Song>()
        override suspend fun page(link: PageLink): PageContent { asked += link; return answer(link) }
        override suspend fun artistPage(link: PageLink): PageContent { asked += link; return answer(link) }
    }

    private fun choosing(browse: Fake?, older: Fake) =
        ChoosingSource(older, { null }, { false }, artistBrowse = browse)

    @Test fun anArtistPageComesFromTheBrowse() = runTest {
        val browse = Fake { page("From browse") }
        val older = Fake { page("From older") }
        assertEquals("From browse", choosing(browse, older).artistPage(artist).name)
        assertEquals(emptyList<PageLink>(), older.asked)
    }

    @Test fun aFailedBrowseFallsBackToTheOlderPage() = runTest {
        val browse = Fake { error("YouTube answered 400") }
        val older = Fake { page("From older") }
        assertEquals("From older", choosing(browse, older).artistPage(artist).name)
        assertEquals(listOf(artist), older.asked)
    }

    @Test fun anEmptyBrowsePageFallsBackToo() = runTest {
        val browse = Fake { page("Empty", songs = 0) }
        val older = Fake { page("From older") }
        assertEquals("From older", choosing(browse, older).artistPage(artist).name)
    }

    @Test fun aNonArtistLinkNeverGoesToTheBrowse() = runTest {
        val browse = Fake { page("From browse") }
        val older = Fake { page("From older") }
        assertEquals("From older", choosing(browse, older).artistPage(album).name)
        assertEquals(emptyList<PageLink>(), browse.asked)
    }

    @Test fun withoutABrowseEveryPageIsTheOlderOne() = runTest {
        val older = Fake { page("From older") }
        assertEquals("From older", choosing(null, older).artistPage(artist).name)
    }
}
