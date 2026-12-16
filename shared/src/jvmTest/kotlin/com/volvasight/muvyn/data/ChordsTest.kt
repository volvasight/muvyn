package com.volvasight.muvyn.data

import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class ChordsTest {
    @Test fun transposeMovesRootAndBassAndKeepsTheSuffix() {
        assertEquals("Gmaj7", transposeChord("Fmaj7", 2))
        assertEquals("D/F#", transposeChord("C/E", 2))
        assertEquals("Gm7b5", transposeChord("F#m7b5", 1))
        assertEquals("C", transposeChord("Bb", 2))
        assertEquals("C/E", transposeChord("Bb/D", 2))
        assertEquals("G#/C", transposeChord("G/B", 1))
        assertEquals("Gm7", transposeChord("Am7", -2))
        assertEquals("Gsus4", transposeChord("Dsus4", 5))
        assertEquals("Gadd9", transposeChord("Eadd9", 3))
        assertEquals("Cdim", transposeChord("C#dim", -1))
        assertEquals("C#dim", transposeChord("C#dim", 12))
        assertEquals("Dm(maj7)", transposeChord("Cm(maj7)", 2))
        assertEquals("D6/9", transposeChord("C6/9", 2))
        // sharps, never flats, and a whole octave is the same chord
        assertEquals("D#", transposeChord("Eb", 12))
        assertEquals("N.C.", transposeChord("N.C.", 3))
        assertEquals("Hello", transposeChord("Hello", 3))
        assertEquals("H", transposeChord("H", 3))
    }

    @Test fun chordTokensAreNotOrdinaryWords() {
        for (chord in listOf("C", "Fmaj7", "C/E", "F#m7b5", "Bb", "Am7", "Dsus4", "Eadd9", "C#dim", "N.C.", "(Am)", "G,")) {
            assertTrue(chord, isChordToken(chord))
        }
        for (word in listOf("Aku", "Dan", "Cinta", "Ada", "Bisa", "Fajar", "Hello", "a", "Am7x", "Tresno")) {
            assertFalse(word, isChordToken(word))
        }
    }

    @Test fun uploadPackagingComesOffTheTitleAndArtist() {
        assertEquals("Konco Mesra", cleanChordTitle("Konco Mesra (Official Music Video)", "Nella Kharisma"))
        assertEquals("Konco Mesra", cleanChordTitle("Nella Kharisma - Konco Mesra [Official Video]", "Nella Kharisma"))
        assertEquals("Song", cleanChordTitle("Song (Live) feat. Someone", "Artist"))
        assertEquals("Song", cleanChordTitle("Song feat. Someone (Official Audio)", "Artist"))
        assertEquals("Satru 2", cleanChordTitle("Satru 2 (Official Video)", "Denny Caknan"))
        assertEquals("Nella Kharisma", cleanChordArtist("Nella Kharisma Official"))
        assertEquals("Artist", cleanChordArtist("Artist - Topic"))
    }

    @Test fun ultimateGuitarSheetIsReadIntoLines() {
        val lines = parseUgSheet(
            """
            [Intro]
            [tab][ch]C[/ch] [ch]G[/ch] [ch]Am[/ch] [ch]F[/ch][/tab]

            [Verse 1]
            [ch]C[/ch]Konco [ch]G[/ch]mesra sing tak lalekake
            a plain lyric line


            [Chorus]
            C G Am F (2x)
            """.trimIndent()
        )
        assertEquals(
            listOf(
                ChordLineKind.SECTION, ChordLineKind.LYRIC, ChordLineKind.BLANK, ChordLineKind.SECTION,
                ChordLineKind.LYRIC, ChordLineKind.PLAIN, ChordLineKind.BLANK, ChordLineKind.SECTION, ChordLineKind.LYRIC,
            ),
            lines.map { it.kind },
        )
        assertEquals("Intro", lines[0].segments.single().text)
        assertEquals(listOf("C", "G", "Am", "F"), lines[1].segments.map { it.chord })
        assertEquals("Verse 1", lines[3].segments.single().text)
        // the segment texts join back into the lyric line
        assertEquals("Konco mesra sing tak lalekake", lines[4].segments.joinToString("") { it.text })
        assertEquals(listOf("C", "G"), lines[4].segments.map { it.chord })
        assertEquals(listOf("C", "G", "Am", "F"), lines[8].segments.mapNotNull { it.chord })
        assertEquals(" (2x)", lines[8].segments.last().text)
    }

    @Test fun aSheetIsKeptToASaneLength() {
        val lines = parseUgSheet((1..700).joinToString("\n") { "[ch]C[/ch]line $it" })
        assertEquals(600, lines.size)
    }

    @Test fun chordsOverWordsJoinByColumn() {
        val lines = parseChordsOverWords(
            """
            Intro : F G C Am

            C     G
            Konco mesra
                  Am
            naliko neng kutho
            Reff:
            C          G
            aku tresno
            a plain line
            """.trimIndent()
        )
        assertEquals(ChordLineKind.SECTION, lines[0].kind)
        assertEquals(listOf("F", "G", "C", "Am"), lines[0].segments.mapNotNull { it.chord })
        assertEquals(ChordLineKind.BLANK, lines[1].kind)
        // G stands over "mesra", so C carries "Konco " and the texts join back into the lyric
        assertEquals(
            listOf(ChordSegment("C", "Konco "), ChordSegment("G", "mesra")),
            lines[2].segments,
        )
        // a chord starting part-way along the lyric leaves the words before it chordless
        assertEquals(ChordSegment(null, "naliko"), lines[3].segments[0])
        assertEquals(ChordSegment("Am", " neng kutho"), lines[3].segments[1])
        assertEquals(ChordLineKind.SECTION, lines[4].kind)
        assertEquals("Reff", lines[4].segments.single().text)
        // a chord past the lyric's end still stands, with no text under it
        assertEquals(listOf("C", "G"), lines[5].segments.map { it.chord })
        assertEquals("aku tresno", lines[5].segments.joinToString("") { it.text })
        assertEquals(ChordLineKind.PLAIN, lines[6].kind)
    }

    @Test fun inlineBracketChordsAreRead() {
        val lines = parseChordsOverWords("[C]Konco [G]mesra")
        assertEquals(
            listOf(ChordSegment("C", "Konco "), ChordSegment("G", "mesra")),
            lines.single().segments,
        )
    }

    private fun ugLink(artist: String, slug: String) =
        """<a href="https://tabs.ultimate-guitar.com/tab/$artist/$slug">x</a>"""

    @Test fun searchCandidatesMustNameThisSong() {
        val html = listOf(
            ugLink("nella-kharisma", "konco-mesra-official-123"),
            ugLink("nella-kharisma", "konco-mesra-tabs-124"),
            ugLink("nella-kharisma", "konco-mesra-ukulele-chords-125"),
            ugLink("someone-else", "konco-mesra-chords-126"),
            ugLink("nella-kharisma", "konco-mesra-2-chords-127"),
            ugLink("nella-kharisma", "konco-mesra-chords-128"),
            """<a href="/tab/nella-kharisma/konco-mesra-chords-128">again</a>""",
        ).joinToString("\n")
        assertEquals(
            listOf("https://tabs.ultimate-guitar.com/tab/nella-kharisma/konco-mesra-chords-128"),
            ugCandidates(html, "Konco Mesra", "Nella Kharisma"),
        )
        // a numbered sequel is another song, and an unknown artist leaves the title to decide
        assertTrue(ugCandidates(ugLink("denny-caknan", "satru-2-chords-9"), "Satru", "Denny Caknan").isEmpty())
        assertEquals(1, ugCandidates(ugLink("denny-caknan", "satru-chords-9"), "Satru", "").size)
    }

    /** A page carrying [json] the way Ultimate Guitar carries it: HTML-escaped in a data-content attribute. */
    private fun storePage(json: JSONObject): String {
        val escaped = json.toString().replace("&", "&amp;").replace("\"", "&quot;")
        return """<div class="js-store" data-content="$escaped"></div>"""
    }

    @Test fun ratedCandidatesBeatThePagesOrder() {
        fun result(id: Int, rating: Double, votes: Int) = JSONObject()
            .put("tab_url", "https://tabs.ultimate-guitar.com/tab/nella-kharisma/konco-mesra-chords-$id")
            .put("type", "Chords").put("rating", rating).put("votes", votes)
        val json = JSONObject().put(
            "store", JSONObject().put(
                "page", JSONObject().put(
                    "data", JSONObject().put(
                        "results", org.json.JSONArray().put(result(1, 5.0, 1)).put(result(2, 4.8, 900))
                    )
                )
            )
        )
        assertEquals(
            listOf(
                "https://tabs.ultimate-guitar.com/tab/nella-kharisma/konco-mesra-chords-2",
                "https://tabs.ultimate-guitar.com/tab/nella-kharisma/konco-mesra-chords-1",
            ),
            ugCandidates(storePage(json), "Konco Mesra", "Nella Kharisma"),
        )
    }

    @Test fun aTabPageGivesItsSheetAndKey() {
        val data = JSONObject()
            .put("tab", JSONObject().put("tonality_name", "C"))
            .put("tab_view", JSONObject().put("wiki_tab", JSONObject().put("content", "[Intro]\n[ch]C[/ch]Konco mesra")))
        val json = JSONObject().put("store", JSONObject().put("page", JSONObject().put("data", data)))
        val sheet = parseUgTabPage(storePage(json), "https://tabs.ultimate-guitar.com/tab/x/y-chords-1")!!
        assertEquals("Ultimate Guitar", sheet.sourceName)
        assertEquals("C", sheet.tonality)
        assertEquals(ChordLineKind.SECTION, sheet.lines[0].kind)
        assertEquals("C", sheet.lines[1].segments.single().chord)
        assertNull(parseUgTabPage("<html>no store here</html>", "https://example.com"))
    }

    @Test fun chordtelaCandidatesMustNameThisSong() {
        val html = """
            <a href="https://www.chordtela.com/category/chord-gitar/">category</a>
            <a href="https://www.chordtela.com/chord-gitar-lagu-lain-nella-kharisma/">other song</a>
            <a href="https://www.chordtela.com/chord-gitar-konco-mesra-nella-kharisma/">this song</a>
            <a href="https://www.chordtela.com/konco-mesra-chord/">no artist in the address</a>
        """.trimIndent()
        assertEquals(
            listOf(
                "https://www.chordtela.com/chord-gitar-konco-mesra-nella-kharisma/",
                "https://www.chordtela.com/konco-mesra-chord/",
            ),
            chordtelaCandidates(html, "Konco Mesra", "Nella Kharisma"),
        )
    }

    @Test fun chordtelaArticleTextComesFromItsPreformattedSheet() {
        val html = """
            <nav>Home Chord Gitar</nav>
            <div class="entry-content"><p>Berikut chordnya:</p>
            <pre>Intro : C G
            C     G
            Konco mesra
            Am    F
            naliko neng kutho</pre>
            <p>Baca juga lagu lain</p></div>
        """.trimIndent()
        val lines = parseChordsOverWords(chordtelaText(html))
        assertEquals(ChordLineKind.SECTION, lines[0].kind)
        assertEquals(listOf("C", "G"), lines[1].segments.map { it.chord })
        assertEquals("Konco mesra", lines[1].segments.joinToString("") { it.text })
        assertEquals(3, lines.size)
    }

    /** A client that answers from [routes] (host to status and body) and counts what it was asked. */
    private fun fakeClient(requests: AtomicInteger, routes: (Request) -> Pair<Int, String>): OkHttpClient =
        OkHttpClient.Builder().addInterceptor { chain ->
            requests.incrementAndGet()
            val (code, body) = routes(chain.request())
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(code).message("OK").body(body.toResponseBody("text/html".toMediaType())).build()
        }.build()

    @Test fun findReadsUltimateGuitarAndRemembersTheSheet() = runBlocking {
        val requests = AtomicInteger()
        val data = JSONObject()
            .put("tab", JSONObject().put("tonality_name", "C"))
            .put("tab_view", JSONObject().put("wiki_tab", JSONObject().put("content", "[ch]C[/ch]Konco [ch]G[/ch]mesra")))
        val tabPage = storePage(JSONObject().put("store", JSONObject().put("page", JSONObject().put("data", data))))
        val client = fakeClient(requests) { request ->
            when {
                request.url.host == "www.ultimate-guitar.com" ->
                    200 to ugLink("nella-kharisma", "konco-mesra-chords-128")
                request.url.host == "tabs.ultimate-guitar.com" -> 200 to tabPage
                else -> 403 to "refused"
            }
        }
        val source = ChordSource(client)
        val sheet = source.find("Konco Mesra (Official Music Video)", "Nella Kharisma Official")!!
        assertEquals("Ultimate Guitar", sheet.sourceName)
        assertEquals("C", sheet.tonality)
        val asked = requests.get()
        // the same song again is answered from memory, not asked again
        assertEquals(sheet, source.find("Konco Mesra", "Nella Kharisma"))
        assertEquals(asked, requests.get())
        Unit
    }

    @Test fun findFallsBackToChordtelaAndDoesNotRememberAMiss() = runBlocking {
        val requests = AtomicInteger()
        val article = """
            <div class="entry-content"><pre>Intro : C G Am F
            C     G
            Konco mesra
            Am    F
            naliko neng kutho</pre></div>
        """.trimIndent()
        val client = fakeClient(requests) { request ->
            when {
                request.url.host == "www.ultimate-guitar.com" -> 200 to "<html>no results</html>"
                request.url.encodedPath == "/" ->
                    200 to """<a href="https://www.chordtela.com/chord-gitar-konco-mesra-nella-kharisma/">x</a>"""
                else -> 200 to article
            }
        }
        val sheet = ChordSource(client).find("Konco Mesra", "Nella Kharisma")!!
        assertEquals("Chordtela", sheet.sourceName)
        assertEquals(ChordLineKind.SECTION, sheet.lines[0].kind)

        val refusing = fakeClient(requests) { 403 to "refused" }
        val source = ChordSource(refusing)
        assertNull(source.find("Konco Mesra", "Nella Kharisma"))
        val asked = requests.get()
        // a miss is not remembered: asking again asks the sites again
        assertNull(source.find("Konco Mesra", "Nella Kharisma"))
        assertTrue(requests.get() > asked)
        Unit
    }
}
