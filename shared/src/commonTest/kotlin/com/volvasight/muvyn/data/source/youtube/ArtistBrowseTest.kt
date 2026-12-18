package com.volvasight.muvyn.data.source.youtube

import com.volvasight.muvyn.data.source.PageLink
import com.volvasight.muvyn.data.source.SearchType
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The artist browse, against an answer shaped like the real one (trimmed). */
class ArtistBrowseTest {
    private fun source(body: String, seen: MutableList<String> = mutableListOf()) = YouTubeSource(HttpClient(MockEngine { req ->
        seen += req.url.encodedPath
        respond(body, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
    }))

    private val link = PageLink(SearchType.ARTISTS, "https://music.youtube.com/channel/UCERrDZ8oN0U_n9MphMKERcg", "Billie Eilish", "", null)

    @Test fun browse_parsesHeaderShelvesAndAbout() = runTest {
        val seen = mutableListOf<String>()
        val page = source(BROWSE_JSON, seen).artistPage(link)
        assertEquals(listOf("/youtubei/v1/browse"), seen)
        assertEquals("Billie Eilish", page.name)
        // the real header banner, asked for at a sane width instead of the widest the answer carries
        assertEquals("https://lh3.googleusercontent.com/banner=w1440-h600-p-l90-rj", page.thumbnailUrl)
        assertEquals("58.8M subscribers", page.subscribers)
        assertEquals("354M monthly listeners", page.monthlyListeners)
        assertEquals("23.8B views", page.views)
        assertTrue(page.about!!.startsWith("Billie Eilish Pirate"))
        // top songs carry play counts, not lengths
        assertEquals(listOf("BIRDS OF A FEATHER", "lovely"), page.songs.map { it.title })
        assertEquals("2B plays", page.songPlays[page.songs[0].id])
        assertEquals(0, page.songs[0].durationSec)
        // albums and singles/EPs stay apart, and open through their playlist ids
        assertEquals(listOf("HIT ME HARD AND SOFT"), page.albums.map { it.name })
        assertEquals("https://music.youtube.com/playlist?list=OLAK5uy_album", page.albums[0].url)
        assertEquals(2024, page.albums[0].year)
        assertEquals(listOf("INTRO (HIT ME HARD AND SOFT TOUR)"), page.singlesEps.map { it.name })
        assertEquals("Single", page.singlesEps[0].releaseKind)
        // the latest release is the newest by year across both shelves, not the first album
        assertEquals("INTRO (HIT ME HARD AND SOFT TOUR)", page.latestRelease?.name)
        // fans open as artist pages, with their monthly listeners as the line under the name
        assertEquals(listOf("Nessa Barrett"), page.fansAlsoLike.map { it.name })
        assertEquals("https://music.youtube.com/channel/UCn81HiOrP7OO3SkdGvR6HPA", page.fansAlsoLike[0].url)
        assertEquals("7.46M monthly listeners", page.fansAlsoLike[0].by)
        assertEquals(SearchType.ARTISTS, page.fansAlsoLike[0].type)
    }

    @Test fun browse_refusesNonArtistsAndHandles() = runTest {
        val src = source(BROWSE_JSON)
        assertFailsWith<IllegalStateException> { src.artistPage(link.copy(type = SearchType.ALBUMS)) }
        assertFailsWith<IllegalStateException> { src.artistPage(link.copy(url = "https://music.youtube.com/@billieeilish")) }
        assertEquals("UCabc-123_", artistBrowseId("https://www.youtube.com/channel/UCabc-123_"))
        assertNull(artistBrowseId("https://music.youtube.com/@billieeilish"))
    }

    @Test fun trending_asksTheIndonesiaChartAndReadsTopSongsOnly() = runTest {
        val bodies = mutableListOf<String>()
        val src = YouTubeSource(HttpClient(MockEngine { req ->
            bodies += (req.body as io.ktor.http.content.TextContent).text
            respond(CHARTS_JSON, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
        }))
        val songs = src.trendingSongs()
        // the music-videos shelf beside it is not the chart's songs
        assertEquals(listOf("chart1", "chart2"), songs.map { it.id })
        assertEquals("Tulus", songs[0].artist)
        assertEquals(1, bodies.size)
        assertTrue("FEmusic_charts" in bodies[0])
        assertTrue(""""gl":"ID"""" in bodies[0])
        assertTrue(""""selectedValues":["ID"]""" in bodies[0])
    }

    @Test fun compactViews_wordsBigCounts() {
        assertEquals("23.8B views", compactViews("23,837,129,931 views"))
        assertEquals("1.2M views", compactViews("1,234,567 views"))
        assertEquals("999 views", compactViews("999 views"))
        assertEquals("No views yet", compactViews("No views yet"))
    }

    private companion object {
        fun runs(text: String) = """{"runs":[{"text":"$text"}]}"""
        fun shelf(title: String, items: String) =
            """{"musicCarouselShelfRenderer":{"header":{"musicCarouselShelfBasicHeaderRenderer":{"title":${runs(title)}}},"contents":[$items]}}"""
        fun twoRow(title: String, subtitle: String, browseId: String, playlistId: String? = null) = """
            {"musicTwoRowItemRenderer":{"title":${runs(title)},"subtitle":${runs(subtitle)},
             "thumbnailRenderer":{"musicThumbnailRenderer":{"thumbnail":{"thumbnails":[{"url":"https://yt3.googleusercontent.com/x=w544-h544-l90-rj","width":544,"height":544}]}}},
             "navigationEndpoint":{"browseEndpoint":{"browseId":"$browseId"}}
             ${if (playlistId != null) ""","menu":{"menuRenderer":{"items":[{"menuNavigationItemRenderer":{"navigationEndpoint":{"watchPlaylistEndpoint":{"playlistId":"$playlistId"}}}}]}}""" else ""}}}
        """.trimIndent()
        fun songRow(id: String, title: String, artist: String, plays: String) = """
            {"musicResponsiveListItemRenderer":{"playlistItemData":{"videoId":"$id"},
             "flexColumns":[
               {"musicResponsiveListItemFlexColumnRenderer":{"text":${runs(title)}}},
               {"musicResponsiveListItemFlexColumnRenderer":{"text":${runs(artist)}}},
               {"musicResponsiveListItemFlexColumnRenderer":{"text":${runs(plays)}}}],
             "thumbnail":{"musicThumbnailRenderer":{"thumbnail":{"thumbnails":[{"url":"https://yt3.googleusercontent.com/s=w544-h544-l90-rj","width":544,"height":544}]}}}}}
        """.trimIndent()

        val CHARTS_JSON = """
        {"contents":{"singleColumnBrowseResultsRenderer":{"tabs":[{"tabRenderer":{"content":{"sectionListRenderer":{"contents":[
           ${shelf("Top music videos", songRow("video1", "A video", "Someone", "1M views"))},
           {"musicShelfRenderer":{"title":${runs("Top songs")},"contents":[
             ${songRow("chart1", "Hati-Hati di Jalan", "Tulus", "3:24")},
             ${songRow("chart2", "Sial", "Mahalini", "4:01")}]}},
           ${shelf("Top artists", twoRow("Tulus", "1.2M monthly audience", "UCtulus"))}
         ]}}}}]}}}
        """.trimIndent()

        val BROWSE_JSON = """
        {"header":{"musicImmersiveHeaderRenderer":{
           "title":${runs("Billie Eilish")},
           "description":${runs("Billie Eilish Pirate Baird O'Connell is an American singer-songwriter.")},
           "monthlyListenerCount":${runs("354M monthly audience")},
           "subscriptionButton":{"subscribeButtonRenderer":{"subscriberCountText":${runs("58.8M")}}},
           "thumbnail":{"musicThumbnailRenderer":{"thumbnail":{"thumbnails":[
             {"url":"https://lh3.googleusercontent.com/banner=w540-h225-p-l90-rj","width":540,"height":225},
             {"url":"https://lh3.googleusercontent.com/banner=w1440-h600-p-l90-rj","width":1440,"height":600},
             {"url":"https://lh3.googleusercontent.com/banner=w2880-h1200-p-l90-rj","width":2880,"height":1200}]}}}}},
         "contents":{"singleColumnBrowseResultsRenderer":{"tabs":[{"tabRenderer":{"content":{"sectionListRenderer":{"contents":[
           {"musicShelfRenderer":{"title":${runs("Top songs")},"contents":[
             ${songRow("WKZO-CWeOVA", "BIRDS OF A FEATHER", "Billie Eilish", "2B plays")},
             ${songRow("MMfpp0-lnw4", "lovely", "Billie Eilish & Khalid", "4.5B plays")}]}},
           ${shelf("Albums", twoRow("HIT ME HARD AND SOFT", "2024", "MPREb_album", "OLAK5uy_album"))},
           ${shelf("Singles & EPs", twoRow("INTRO (HIT ME HARD AND SOFT TOUR)", "Single • 2026", "MPREb_single", "OLAK5uy_single"))},
           ${shelf("Videos", twoRow("Some video", "2025", "MPREb_video"))},
           ${shelf("Fans might also like", twoRow("Nessa Barrett", "7.46M monthly audience", "UCn81HiOrP7OO3SkdGvR6HPA"))},
           {"musicDescriptionShelfRenderer":{"header":${runs("About")},"subheader":${runs("23,837,129,931 views")},
             "description":${runs("Billie Eilish Pirate Baird O'Connell is an American singer-songwriter. Known for her breathy vocal style.")}}}
         ]}}}}]}}}
        """.trimIndent()
    }
}
