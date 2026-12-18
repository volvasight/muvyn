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

    @Test fun inlineChordsInALyricLineAreReadAndOrdinaryWordsAreNot() {
        val lines = parseChordsOverWords(
            """
            Intro : C E Am F diam.. diam..
            C F G beraninya kau cuba cari aku Am seperti tiada apa
            A day in the life
            C#m Karena telah ku habiskan
            """.trimIndent()
        )
        assertEquals(ChordLineKind.SECTION, lines[0].kind)
        assertEquals(listOf("C", "E", "Am", "F"), lines[0].segments.mapNotNull { it.chord })
        assertEquals(listOf("C", "F", "G", "Am"), lines[1].segments.mapNotNull { it.chord })
        assertEquals(
            "beraninya kau cuba cari aku seperti tiada apa",
            lines[1].segments.joinToString("") { it.text }.trim(),
        )
        // "A" the word is not a chord, and a lone bare letter opening a line needs company
        assertEquals(ChordLineKind.PLAIN, lines[2].kind)
        assertEquals(listOf("C#m"), lines[3].segments.mapNotNull { it.chord })
    }

    @Test fun chordsWebIdCandidatesAndPageGiveTheOriginalSheet() {
        val search = """
            <a href="/chord/virgoun-surat-cinta-untuk-starla">this song</a>
            <a href="https://chords.web.id/chord/someone-else-surat-cinta-untuk-starla">same title, other artist</a>
            <a href="/chord/virgoun-surat-cinta-untuk-starla-2">the sequel</a>
            <a href="/chord/virgoun-bukti">another song</a>
            <a href="/artist/virgoun">the artist</a>
        """.trimIndent()
        assertEquals(
            listOf("https://chords.web.id/chord/virgoun-surat-cinta-untuk-starla"),
            chordsWebIdCandidates(search, "Surat Cinta Untuk Starla", "Virgoun"),
        )
        // the easy version first, the original after its marker: the original is the sheet that is read
        val page = """
            <html><head><title>Kunci Gitar Virgoun - Surat Cinta Untuk Starla Chord Asli &amp; Versi Mudah</title></head>
            <body><main>
            <p>Capo fret 4</p>
            <p>Intro : C D G Em C D G G7</p>
            <p>G C Ku tuliskan kenangan tentang D G caraku menemukan dirimu</p>
            <p>--------------</p>
            <p>===ORIGINAL CHORD===</p>
            <p>--------------</p>
            <p>Intro : E F# B G#m E F# B B7</p>
            <p>B E Kutuliskan kenangan tentang F# B caraku menemukan dirimu</p>
            <p>G#m C#m tentang apa yang membuatku mudah F# B berikan hatiku padamu</p>
            <p>Chorus :</p>
            <p>E F# Telah habis sudah cinta ini B F# G# tak lagi tersisa untuk dunia</p>
            <h2>Tentang Lagu Ini</h2>
            <p>Nada Dasar C</p>
            </main></body></html>
        """.trimIndent()
        val sheet = parseChordsWebIdPage(page, "https://chords.web.id/chord/virgoun-surat-cinta-untuk-starla")!!
        assertEquals("Chords.web.id", sheet.sourceName)
        assertNull(sheet.tonality)
        val chords = sheet.lines.flatMap { it.segments }.mapNotNull { it.chord }
        assertEquals(listOf("E", "F#", "B", "G#m"), chords.take(4))
        assertFalse(chords.contains("G7"))
        assertTrue(sheet.lines.any { line ->
            line.segments.joinToString("") { it.text }.contains("Kutuliskan kenangan tentang")
        })
    }

    @Test fun chordIndonesiaGuessesTheAddressAndVerifiesThePageTitle() {
        assertEquals(
            listOf(
                "https://www.chordindonesia.com/chord-dewa-19-kangen",
                "https://www.chordindonesia.com/dewa-19-kangen",
            ),
            chordIndonesiaUrls("Kangen", "Dewa 19"),
        )
        assertEquals(
            "https://www.chordindonesia.com/chord-oasis-wonderwall",
            chordIndonesiaUrls("Wonderwall", "Oasis").first(),
        )
        val page = """
            <html><head><title>Kunci Gitar Dewa 19 - Kangen Chord Mudah</title></head>
            <body><div class="entry-content">
            <p>Ini merupakan versi saat vocalisnya Once.</p>
            <pre>Intro : C Am F G (2x)
            C         Am
            ku t'rima suratmu
                 F           G         C
            tlah ku baca dan aku mengerti..
            ===+====================+===
               | ♪ ORIGINAL CHORD ♪ |
            ===+====================+===
            Intro : D Bm G A (2x)
            D         Bm
            ku t'rima suratmu
                 G           A         D
            tlah ku baca dan aku mengerti..
            Chorus :
            D           F#m
             semua kata rindumu
              G            A           Bm
            semakin membuatku tak berdaya..</pre>
            <h2>Ringkasan Chord Dewa 19 - Kangen</h2>
            </div></body></html>
        """.trimIndent()
        val sheet = parseChordIndonesiaPage(
            page, "https://www.chordindonesia.com/chord-dewa-19-kangen", "Kangen", "Dewa 19",
        )!!
        assertEquals("ChordIndonesia", sheet.sourceName)
        val chords = sheet.lines.flatMap { it.segments }.mapNotNull { it.chord }
        assertEquals(listOf("D", "Bm", "G", "A"), chords.take(4))
        assertTrue(sheet.lines.any { line ->
            line.segments.joinToString("") { it.text }.contains("semua kata rindumu")
        })
        // a guessed address that landed somewhere else answers 200 too: its title gives it away
        val elsewhere = page.replace("Dewa 19 - Kangen", "Dewa 19 - Pupus")
        assertNull(
            parseChordIndonesiaPage(
                elsewhere, "https://www.chordindonesia.com/chord-dewa-19-kangen", "Kangen", "Dewa 19",
            )
        )
        assertNull(parseChordIndonesiaPage("<html><body>home</body></html>", "https://x", "Kangen", "Dewa 19"))
    }

    @Test fun chordsIdCandidatesAndSpanSheetGiveTheSheetAndKey() {
        val search = """
            <a href="https://www.chords.id/oasis-wonderwall/12345?do=G">this song, transposed</a>
            <a href="https://www.chords.id/cartel-wonderwall/56190">same title, other artist</a>
            <a href="https://www.chords.id/lirik/wonderwall-oasis/121287">the translation</a>
            <a href="https://www.chords.id/oasis-dont-look-back-in-anger/116509">another song</a>
        """.trimIndent()
        assertEquals(
            listOf("https://www.chords.id/oasis-wonderwall/12345"),
            chordsIdCandidates(search, "Wonderwall", "Oasis"),
        )
        val page = """
            <html><head><title>Chord Gitar Oasis - Wonderwall Kunci Dasar - Chords.id (Nada Dasar F#m)</title></head>
            <body><article>
            <p>Ganti Nada Dasar Chord Gitar Oasis - Wonderwall</p>
            <p><span class="tt">(Intro)</span> <span class="tt">F#m</span> <span class="tt">A</span>
               <span class="tt">E</span> <span class="tt">B</span></p>
            <p><span class="tt">F#m</span> <span class="tt">A</span> Today is gonna be the day</p>
            <p>that they're gonna throw it <span class="tt">E</span> back to <span class="tt">B</span> you</p>
            <p>(Chorus)</p>
            <p><span class="tt">D</span> <span class="tt">F#m</span> <span class="tt">A</span> Because maybe</p>
            <p>you're gonna be the one that saves me</p>
            <p><span class="tt">F#m</span> And after all you're my wonderwall</p>
            <p>Rating: 5/5 (100 ratings)</p>
            </article></body></html>
        """.trimIndent()
        val sheet = parseChordsIdPage(page, "https://www.chords.id/oasis-wonderwall/12345")!!
        assertEquals("Chords.id", sheet.sourceName)
        assertEquals("F#m", sheet.tonality)
        val chords = sheet.lines.flatMap { it.segments }.mapNotNull { it.chord }
        assertEquals(listOf("F#m", "A", "E", "B"), chords.take(4))
        assertTrue(sheet.lines.any { line ->
            line.segments.joinToString("") { it.text }.contains("Today is gonna be the day")
        })
        assertFalse(sheet.lines.any { line ->
            line.segments.joinToString("") { it.text }.contains("Rating")
        })
    }

    @Test fun findRotatesThroughTheSitesInOrder() = runBlocking {
        val requests = AtomicInteger()
        val hosts = mutableListOf<String>()
        val search = """<a href="/chord/virgoun-surat-cinta-untuk-starla">x</a>"""
        val page = """
            <html><head><title>Kunci Gitar Virgoun - Surat Cinta Untuk Starla</title></head><body><main>
            <p>Intro : E F# B G#m E F# B B7</p>
            <p>B E Kutuliskan kenangan tentang F# B caraku menemukan dirimu</p>
            <p>G#m C#m tentang apa yang membuatku mudah F# B berikan hatiku padamu</p>
            </main></body></html>
        """.trimIndent()
        val client = fakeClient(requests) { request ->
            hosts += request.url.host
            when {
                request.url.host == "www.ultimate-guitar.com" -> 403 to "refused"
                request.url.encodedPath.startsWith("/search/") -> 200 to search
                request.url.host == "chords.web.id" -> 200 to page
                else -> 404 to "missing"
            }
        }
        val sheet = ChordSource(client).find("Surat Cinta Untuk Starla", "Virgoun")!!
        assertEquals("Chords.web.id", sheet.sourceName)
        // Ultimate Guitar was asked first, and the sites after the one that answered were not asked at all
        assertEquals(listOf("www.ultimate-guitar.com", "chords.web.id", "chords.web.id"), hosts)
        Unit
    }


    @Test fun punctuationComesOffTheSearchWords() {
        // Ultimate Guitar answers "Chop Suey! System of a Down" with the artist's popular sheets, not the song
        assertEquals("Chop Suey System of a Down", chordSearchQuery("Chop Suey!", "System of a Down"))
        assertEquals("BYOB System of a Down", chordSearchQuery("B.Y.O.B.", "System of a Down"))
        assertEquals("Don't Stop Believin' Journey", chordSearchQuery("Don't Stop Believin'", "Journey"))
        // a part subtitle is how the recording is named, not how the sheet is filed: Ultimate Guitar
        // finds nothing for "… Pt 2 Heretic …" and the Part 2 sheet at once for "… Part 2 …"
        assertEquals(
            "In the Presence of Enemies Part 2 Dream Theater",
            chordSearchQuery("In the Presence of Enemies, Pt. 2: Heretic", "Dream Theater"),
        )
        assertEquals(
            "In the Presence of Enemies Part 2 Dream Theater",
            chordSearchQuery("In the Presence of Enemies, Pt. 1: Prelude / Pt. 2: Heretic", "Dream Theater"),
        )
        assertEquals(
            "In the Presence of Enemies Part 2 Dream Theater",
            chordSearchQuery("In the Presence of Enemies, Part II", "Dream Theater"),
        )
    }

    @Test fun aPartSheetServesItsPartAndACombinedRecording() {
        val part2 = ugLink("dream-theater", "in-the-presence-of-enemies-part-2-chords-3943256")
        // the recording Kyra played: Pt. 2 with its subtitle, sheet filed as Part 2
        assertEquals(1, ugCandidates(part2, "In the Presence of Enemies, Pt. 2: Heretic", "Dream Theater").size)
        // a combined Pt. 1 + Pt. 2 recording takes the Part 2 sheet; its lyrics are in there
        assertEquals(
            1,
            ugCandidates(part2, "In the Presence of Enemies, Pt. 1: Prelude / Pt. 2: Heretic", "Dream Theater").size,
        )
        // but Part 1 alone is another song, a plain title takes no part sheet, and the artist must match
        assertTrue(ugCandidates(part2, "In the Presence of Enemies, Pt. 1: Prelude", "Dream Theater").isEmpty())
        assertTrue(ugCandidates(part2, "In the Presence of Enemies", "Dream Theater").isEmpty())
        assertTrue(ugCandidates(part2, "In the Presence of Enemies, Pt. 2: Heretic", "Metallica").isEmpty())
    }

    @Test fun guitarTunaCandidatesAndPageGiveTheSheet() {
        val json = """{"songs":[
            {"_id":"songid_616681fc954419ddfca26f04","title":"Chop Suey!","artist_name":"System Of A Down"},
            {"_id":"songid_613a3c890b0a8538ca714c3c","title":"Lonely Day","artist_name":"System Of A Down"},
            {"_id":"songid_615c218770b150e6b4ca243b","title":"Toxicity","artist_name":"System Of A Down"}]}"""
        assertEquals(
            listOf("https://guitartuna.com/chords/chop-suey-system-of-a-down-easy-guitar-chords-616681fc954419ddfca26f04"),
            guitarTunaCandidates(json, "Chop Suey!", "System of a Down"),
        )
        assertTrue(guitarTunaCandidates(json, "Chop Suey!", "Metallica").isEmpty())
        val page = """
            <html><head><title>Chop Suey! Chords by SYSTEM OF A DOWN | GuitarTuna</title></head><body>
            <div class="partContainer"><div class="part_type">Verse 1</div><span class="partDivider"></span></div>
            <div class="line" data-bar="25"><span><div class="beat_info" data-pos="25:0.0"><div><span data-chord="G " aria-hidden="true">G </span></div></div></span><span></span><div><span class="sr-only"> (G major) </span>Wake up (wake up)</div><div></div></div>
            <div class="line" data-bar="26"><span><div class="beat_info" data-pos="26:0.0"><div><span data-chord="F# " aria-hidden="true">F# </span></div></div></span><span></span><div>Grab a brush and put a little <span class="sr-only"> (F sharp major) </span>make up</div><div></div></div>
            <div class="partContainer"><div class="part_type">Chorus 1</div><span class="partDivider"></span></div>
            <div class="line" data-bar="33"><span><div class="beat_info" data-pos="33:0.0"><div><span data-chord="Gm " aria-hidden="true">Gm </span></div></div></span><span></span><div>I don't think you <span class="sr-only"> (G minor) </span>trust</div><div></div></div>
            <div class="line" data-bar="34"><span><div class="beat_info" data-pos="34:0.0"><div><span data-chord="Cm " aria-hidden="true">Cm </span></div></div></span><span><div class="beat_info" data-pos="35:0.0"><div><span data-chord="Bb " aria-hidden="true">Bb </span></div></div></span><span></span><div><span class="sr-only"> (C minor) </span>In   <span class="sr-only"> (B flat major) </span>my</div><div></div></div>
            <script>self.__next_f.push([1,"<div class=\"line\">Wake up again</div>"])</script>
            </body></html>
        """.trimIndent()
        val sheet = parseGuitarTunaPage(page, "https://guitartuna.com/chords/x", "Chop Suey!", "System of a Down")!!
        assertEquals("GuitarTuna", sheet.sourceName)
        assertEquals(ChordLineKind.SECTION, sheet.lines[0].kind)
        val wake = sheet.lines.first { line -> line.segments.any { it.text.contains("Wake up") } }
        assertEquals(listOf("G"), wake.segments.mapNotNull { it.chord })
        val trust = sheet.lines.first { line -> line.segments.any { it.text.contains("trust") } }
        assertEquals(listOf("Gm"), trust.segments.mapNotNull { it.chord })
        assertNull(parseGuitarTunaPage(page, "https://guitartuna.com/chords/x", "Toxicity", "System of a Down"))
    }

    /** A sheet read from Ultimate Guitar-shaped [content], for the mapping tests below. */
    private fun sheetOf(content: String) = ChordSheet("Test", "https://example.com", null, parseUgSheet(content))

    private fun chordsOf(segments: List<ChordSegment>) = segments.mapNotNull { it.chord }

    @Test fun aRepeatedRefrainPairsUpInSheetOrder() {
        val mapped = mapChordsToLyricLines(
            sheetOf(
                """
                [ch]C[/ch]esuk isuk budhal menyang pasar
                [ch]Am[/ch]ati seneng ketemu kowe maneh
                [ch]F[/ch]awan putih mlaku alon alon
                [ch]G[/ch]ati seneng ketemu kowe maneh
                """.trimIndent()
            ),
            listOf(
                "esuk isuk budhal menyang pasar",
                "ati seneng ketemu kowe maneh",
                "awan putih mlaku alon alon",
                "ati seneng ketemu kowe maneh",
            ),
        )!!
        // the same refrain text twice takes the sheet's first chords first, its second chords second
        assertEquals(listOf("Am"), chordsOf(mapped[1]))
        assertEquals(listOf("G"), chordsOf(mapped[3]))
        assertEquals("ati seneng ketemu kowe maneh", mapped[3].joinToString("") { it.text })
    }

    @Test fun similarLinesAreNotSwapped() {
        val mapped = mapChordsToLyricLines(
            sheetOf(
                """
                [ch]C[/ch]aku tresno karo kowe selawase
                [ch]G[/ch]aku tresno karo dheweke selawase
                [ch]Am[/ch]bengi iki udan deres banget
                """.trimIndent()
            ),
            listOf(
                "aku tresno karo kowe selawase",
                "aku tresno karo dheweke selawase",
                "bengi iki udan deres banget",
            ),
        )!!
        // the first two lines differ by one word, and each keeps its own chord
        assertEquals(listOf("C"), chordsOf(mapped[0]))
        assertEquals(listOf("G"), chordsOf(mapped[1]))
        assertEquals(listOf("Am"), chordsOf(mapped[2]))
    }

    @Test fun introChordsOpenTheFirstLineAndOutroChordsCloseTheLast() {
        val mapped = mapChordsToLyricLines(
            sheetOf(
                """
                [Intro] [ch]C[/ch] [ch]G[/ch]
                [tab][ch]Am[/ch] [ch]F[/ch][/tab]
                [ch]C[/ch]konco mesra sing tak lalekake
                [ch]G[/ch]naliko neng kutho solo
                [Outro]
                [ch]Am[/ch] [ch]F[/ch] [ch]C[/ch]
                """.trimIndent()
            ),
            listOf("konco mesra sing tak lalekake", "naliko neng kutho solo"),
        )!!
        // the section label is not drawn; its chords and the chord row after it open the first line, textless,
        // on a row of their own so they never push the first word sideways
        assertEquals(listOf("C", "G", "Am", "F", "C"), chordsOf(mapped[0]))
        assertEquals(listOf("", "", "", ""), mapped[0].take(4).map { it.text })
        assertTrue(mapped[0].take(4).all { it.ownRow })
        assertFalse(mapped[0][4].ownRow)
        // the columns keep that shape: intro chords first, then the first word at the line's left margin
        val columns = chordColumns(mapped[0])
        assertTrue(columns.take(4).all { it.ownRow })
        assertEquals("konco ", columns[4].text)
        assertEquals(0, columns[4].offset)
        assertEquals(listOf("C"), columns[4].chords)
        assertEquals("konco mesra sing tak lalekake", mapped[0].joinToString("") { it.text })
        // chords left over at the sheet's tail close the last matched line instead of vanishing
        assertEquals(listOf("G", "Am", "F", "C"), chordsOf(mapped[1]))
        assertEquals(listOf("", "", ""), mapped[1].takeLast(3).map { it.text })
        assertTrue(mapped[1].takeLast(3).all { it.ownRow })
        assertEquals("naliko neng kutho solo", mapped[1].joinToString("") { it.text })
    }

    @Test fun anUnrelatedSheetMapsToNull() {
        val sheet = sheetOf(
            """
            [ch]C[/ch]konco mesra sing tak lalekake
            [ch]G[/ch]naliko neng kutho solo
            [ch]Am[/ch]ati iki mung kanggo kowe
            """.trimIndent()
        )
        assertNull(
            mapChordsToLyricLines(
                sheet,
                listOf(
                    "the river runs through the valley",
                    "mountains rise above the sea",
                    "birds are singing in the morning",
                ),
            )
        )
        // nothing to lay chords over is a refusal too, not an empty mapping
        assertNull(mapChordsToLyricLines(sheet, emptyList()))
        assertNull(mapChordsToLyricLines(sheet, listOf("", "   ")))
    }

    @Test fun punctuationCaseAndDiacriticsDoNotBlockMatching() {
        val mapped = mapChordsToLyricLines(
            sheetOf(
                """
                [ch]C[/ch]Café, tresno! Kowe sing tak anti...
                [ch]G[/ch]Bengi iki, rembulan padhang?
                [ch]Am[/ch]Atiku bungah, ora karuan!
                """.trimIndent()
            ),
            listOf(
                "cafe tresno kowe sing tak anti",
                "bengi iki rembulan padhang",
                "atiku bungah ora karuan",
            ),
        )!!
        assertEquals(listOf("C"), chordsOf(mapped[0]))
        assertEquals(listOf("G"), chordsOf(mapped[1]))
        assertEquals(listOf("Am"), chordsOf(mapped[2]))
        // the segments carry the synced line's own spelling, not the sheet's
        assertEquals("cafe tresno kowe sing tak anti", mapped[0].joinToString("") { it.text })
    }

    @Test fun aRefrainWrittenOnceIsInheritedByItsRepeat() {
        val mapped = mapChordsToLyricLines(
            sheetOf(
                """
                [ch]C[/ch]esuk isuk budhal menyang pasar
                [ch]Am[/ch] [ch]F[/ch]
                [ch]G[/ch]ati seneng ketemu kowe maneh
                [ch]C[/ch]awan putih mlaku alon alon
                """.trimIndent()
            ),
            listOf(
                "esuk isuk budhal menyang pasar",
                "ati seneng ketemu kowe maneh",
                "awan putih mlaku alon alon",
                "Ati seneng, ketemu kowe maneh!",
            ),
        )!!
        // the chord row before the refrain opens its first singing only
        assertEquals(listOf("Am", "F", "G"), chordsOf(mapped[1]))
        // the repeat, same words under different punctuation and case, inherits the refrain's own chord
        assertEquals(listOf("G"), chordsOf(mapped[3]))
        assertEquals("Ati seneng, ketemu kowe maneh!", mapped[3].joinToString("") { it.text })
    }

    @Test fun aChordKeepsItsPlaceRelativeToTheWords() {
        val sheet = sheetOf("[ch]C[/ch]siji loro telu papat [ch]G[/ch]lima enem pitu wolu")
        val same = mapChordsToLyricLines(sheet, listOf("siji loro telu papat lima enem pitu wolu"))!!
        assertEquals(
            listOf(ChordSegment("C", "siji loro telu papat "), ChordSegment("G", "lima enem pitu wolu")),
            same.single(),
        )
        // a synced spelling variant of the same line: the mid-line chord still stands over the fifth word
        val variant = mapChordsToLyricLines(sheet, listOf("siji loro telu papat limo enem pitu wolu"))!!
        assertEquals(
            listOf(ChordSegment("C", "siji loro telu papat "), ChordSegment("G", "limo enem pitu wolu")),
            variant.single(),
        )
    }

    @Test fun aChordRowOverItsLyricKeepsEachChordsColumn() {
        // the shape Ultimate Guitar writes inside [tab] blocks, verbatim from Mahadewi's sheet (the one Kyra's
        // phone showed): a chord row aligned over its lyric line with non-breaking spaces, the row indented as
        // a whole. The chord names themselves take columns, so the spacing between them is not the distance
        // between their starts.
        val nbsp = "\u00A0"
        val sheet = sheetOf(
            "[tab]" + nbsp.repeat(6) + "[ch]C[/ch]" + nbsp.repeat(15) + " " + nbsp + "[ch]F[/ch] \n" +
                "Namun${nbsp}satu${nbsp}bintang${nbsp}yang${nbsp}berpijar [/tab]\n" +
                "[tab]" + nbsp.repeat(9) + "[ch]Am[/ch]" + nbsp.repeat(9) + "[ch]G[/ch] \n" +
                "Teruntai${nbsp}turun${nbsp}menyapa${nbsp}aku [/tab]"
        )
        val mapped = mapChordsToLyricLines(
            sheet,
            listOf("Namun satu bintang yang berpijar", "Teruntai turun menyapa aku"),
        )!!
        // the first chord stands over the first word, the second over the word its column points at —
        // not both piled at the left with the lyric shoved right
        assertEquals(
            listOf(ChordSegment("C", "Namun satu bintang "), ChordSegment("F", "yang berpijar")),
            mapped[0],
        )
        // the sheet's own column for G falls inside "turun", so that is where it stands
        assertEquals(
            listOf(ChordSegment("Am", "Teruntai tu"), ChordSegment("G", "run menyapa aku")),
            mapped[1],
        )
        val columns = chordColumns(mapped[0])
        assertEquals("Namun ", columns.first().text)
        assertEquals(0, columns.first().offset)
        assertEquals(listOf("C"), columns.first().chords)
        assertEquals(listOf("F"), columns.first { it.text.startsWith("yang") }.chords)
    }

    @Test fun chordsWithNoWordPositionSpreadOverTheLine() {
        // a chord row with no alignment to trust: two chords over a five-word line spread to the first
        // and third words instead of piling over the first
        val mapped = mapChordsToLyricLines(
            sheetOf("[ch]C[/ch] [ch]F[/ch]\nNamun satu bintang yang berpijar"),
            listOf("Namun satu bintang yang berpijar"),
        )!!
        assertEquals(
            listOf(ChordSegment("C", "Namun satu "), ChordSegment("F", "bintang yang berpijar")),
            mapped.single(),
        )
        // chords bunched at a line's start inline spread the same way
        val bunched = mapChordsToLyricLines(
            sheetOf("[ch]Am[/ch][ch]G[/ch]Ada damai yang kurasakan"),
            listOf("Ada damai yang kurasakan"),
        )!!
        assertEquals(
            listOf(ChordSegment("Am", "Ada damai "), ChordSegment("G", "yang kurasakan")),
            bunched.single(),
        )
    }

    @Test fun moreChordsThanWordsShareWordsInsteadOfPilingLeft() {
        // nine changes over a three-word line: three to a word, spread across the line, and the first
        // word still starts the line — no chord-only columns pushing it sideways
        val mapped = mapChordsToLyricLines(
            sheetOf("[ch]Am[/ch][ch]G[/ch][ch]F[/ch][ch]G[/ch][ch]Am[/ch][ch]G[/ch][ch]F[/ch][ch]C[/ch][ch]F[/ch]Alam raya pun"),
            listOf("Alam raya pun"),
        )!!
        val columns = chordColumns(mapped.single())
        assertEquals(listOf("Alam ", "raya ", "pun"), columns.map { it.text })
        assertEquals(
            listOf(listOf("Am", "G", "F"), listOf("G", "Am", "G"), listOf("F", "C", "F")),
            columns.map { it.chords },
        )
        assertEquals(0, columns.first().offset)
        assertTrue(columns.none { it.ownRow })
    }

    @Test fun mappingNeedsEnoughMatchedLines() {
        val sheet = sheetOf(
            """
            [ch]C[/ch]esuk isuk budhal menyang pasar
            [ch]Am[/ch]ati seneng ketemu kowe maneh
            [ch]F[/ch]awan putih mlaku alon alon
            """.trimIndent()
        )
        val sung = listOf(
            "esuk isuk budhal menyang pasar",
            "ati seneng ketemu kowe maneh",
            "awan putih mlaku alon alon",
        )
        val filler = (1..17).map { "zxqw$it vbnm$it kjhg$it" }
        // a short song is held to 30% of its lines, not to three: two of four matched lines is enough
        assertTrue(mapChordsToLyricLines(sheet, sung.take(2) + filler.take(2)) != null)
        // a long song needs three matched lines before any chord is shown, however small a share that is
        assertNull(mapChordsToLyricLines(sheet, sung.take(2) + filler + filler.take(1)))
        val mapped = mapChordsToLyricLines(sheet, sung + filler)!!
        assertEquals(20, mapped.size)
        assertEquals(listOf("F"), chordsOf(mapped[2]))
        assertTrue(mapped.drop(3).all { it.isEmpty() })
    }

    @Test fun aSheetLineWithoutChordsStillCountsAndStaysEmpty() {
        val sheet = ChordSheet(
            "Test", "https://example.com", null,
            listOf(
                ChordLine(ChordLineKind.LYRIC, listOf(ChordSegment("C", "esuk isuk budhal menyang pasar"))),
                ChordLine(ChordLineKind.LYRIC, listOf(ChordSegment(null, "ati seneng ketemu kowe maneh"))),
                ChordLine(ChordLineKind.LYRIC, listOf(ChordSegment("G", "awan putih mlaku alon alon"))),
            ),
        )
        val filler = (1..17).map { "zxqw$it vbnm$it kjhg$it" }
        // three matched lines in twenty clears the bar only because the chordless middle line counts as matched
        val mapped = mapChordsToLyricLines(
            sheet,
            listOf(
                "esuk isuk budhal menyang pasar",
                "ati seneng ketemu kowe maneh",
                "awan putih mlaku alon alon",
            ) + filler,
        )!!
        assertEquals(listOf("C"), chordsOf(mapped[0]))
        assertTrue(mapped[1].isEmpty())
        assertEquals(listOf("G"), chordsOf(mapped[2]))
    }

    @Test fun anUnmatchedSyncedLineStaysEmptyAndLaterLinesStillMap() {
        val mapped = mapChordsToLyricLines(
            sheetOf(
                """
                [ch]C[/ch]esuk isuk budhal menyang pasar
                [ch]G[/ch]awan putih mlaku alon alon
                """.trimIndent()
            ),
            listOf(
                "esuk isuk budhal menyang pasar",
                "oh oh oh yeah yeah",
                "awan putih mlaku alon alon",
            ),
        )!!
        assertEquals(listOf("C"), chordsOf(mapped[0]))
        assertTrue(mapped[1].isEmpty())
        assertEquals(listOf("G"), chordsOf(mapped[2]))
    }

    @Test fun columnsPutEachChordOverItsFirstWordAndJoinBackIntoTheLine() {
        val columns = chordColumns(
            listOf(
                ChordSegment("G", "", ownRow = true), // an intro chord, no word under it, a row of its own
                ChordSegment("C", "Konco mesra "),
                ChordSegment("Am", " sing tak lalekake"),
            )
        )
        assertEquals("Konco mesra  sing tak lalekake", columns.joinToString("") { it.text })
        assertEquals(
            listOf("G" to "", "C" to "Konco ", null to "mesra ", null to " ", "Am" to "sing ", null to "tak ", null to "lalekake"),
            columns.map { it.chord to it.text },
        )
        // offsets are where each column's word stands in the line, so a chord knows its word's moment
        assertEquals(listOf(0, 0, 6, 12, 13, 18, 22), columns.map { it.offset })
    }

    @Test fun aChordInsideAWordKeepsItsPlaceAndALongLineSplitsIntoWords() {
        val columns = chordColumns(listOf(ChordSegment("C", "hel"), ChordSegment("G", "lo beautiful world again")))
        assertEquals(
            listOf("C" to "hel", "G" to "lo ", null to "beautiful ", null to "world ", null to "again"),
            columns.map { it.chord to it.text },
        )
        assertEquals("hello beautiful world again", columns.joinToString("") { it.text })
        // a line with no chords is just its words, and no column claims a chord
        val plain = chordColumns(listOf(ChordSegment(null, "just some words")))
        assertEquals(listOf("just ", "some ", "words"), plain.map { it.text })
        assertTrue(plain.all { it.chord == null })
    }

    @Test fun activeChordFollowsWordTimes() {
        val line = LyricLine(
            10_000, "When the night falls",
            listOf(
                LyricWord(10_000, 10_500, "When "), LyricWord(10_500, 11_000, "the "),
                LyricWord(11_000, 12_000, "night "), LyricWord(12_000, 13_000, "falls"),
            ),
        )
        val lines = listOf(line, LyricLine(14_000, "second line"))
        val timeline = chordTimeline(
            lines,
            listOf(listOf(ChordSegment("Am", "When the "), ChordSegment("G", "night falls")), emptyList()),
        )
        assertEquals(listOf(10_000L, 11_000L), timeline.map { it.startMs })
        // before the first chord nothing sounds; each chord sounds from its word until the next
        assertEquals(-1, activeChordMoment(timeline, 9_999))
        assertEquals(0, activeChordMoment(timeline, 10_000))
        assertEquals(0, activeChordMoment(timeline, 10_999))
        assertEquals(1, activeChordMoment(timeline, 11_000))
        assertEquals(1, activeChordMoment(timeline, 60_000)) // after the last, it is still the sounding one
        assertEquals(CHORDS_AHEAD, lineChordState(timeline, 0, 9_000))
        assertEquals(0, lineChordState(timeline, 0, 10_200)) // Am's column
        assertEquals(2, lineChordState(timeline, 0, 11_200)) // G's column, after When/the
        assertEquals(CHORDS_AHEAD, lineChordState(timeline, 1, 11_200)) // the next line's chords are still to come
        // once a later line's chord sounds, this line's chords are all past
        val later = chordTimeline(
            lines,
            listOf(
                listOf(ChordSegment("Am", "When the night falls")),
                listOf(ChordSegment("F", "second line")),
            ),
        )
        assertEquals(CHORDS_PAST, lineChordState(later, 0, 14_500))
    }

    @Test fun activeChordWithoutWordTimesIsProportionalAndIntroChordsSpread() {
        val lines = listOf(LyricLine(20_000, "siji loro telu papat"), LyricLine(24_000, "lima enem"))
        val timeline = chordTimeline(
            lines,
            listOf(
                listOf(
                    ChordSegment("C", "", ownRow = true), ChordSegment("G", "", ownRow = true),
                    ChordSegment("Am", "siji loro "), ChordSegment("F", "telu papat"),
                ),
                emptyList(),
            ),
        )
        // the two intro chords spread over the seconds before the line; Am starts with it, F half-way along
        assertEquals(listOf(16_000L, 18_000L, 20_000L, 22_000L), timeline.map { it.startMs })
        assertEquals(1, activeChordMoment(timeline, 19_000))
        assertEquals(3, activeChordMoment(timeline, 22_500))
        // a chord inside a word starts inside the word's share of the line
        val inside = chordTimeline(
            listOf(LyricLine(0, "hello world"), LyricLine(11_000, "again")),
            listOf(listOf(ChordSegment("C", "hel"), ChordSegment("G", "lo world")), emptyList()),
        )
        assertEquals(listOf(0L, 3_000L), inside.map { it.startMs })
    }

    @Test fun easyVersionCaposAHardKeyIntoOpenShapes() {
        // Bb F Gm Eb, all barres: capo 3 plays G D Em C and still sounds in Bb
        val easy = easyChordVersion(listOf("Bb", "F", "Gm", "Eb", "Bb", "F"))
        assertEquals(3, easy.capo)
        assertEquals(-3, easy.shapeShift)
        assertTrue(easy.easier)
        assertEquals(
            listOf("G", "D", "Em", "C"),
            listOf("Bb", "F", "Gm", "Eb").map { transposeChord(it, easy.shapeShift) },
        )
        // shape plus capo sounds the sheet's chord again: G up 3 is Bb, spelled A# by transposeChord's
        // sharp-name convention (the pill still names the sounding key from the sheet's own tonality, "Bb")
        assertEquals("A#", transposeChord(transposeChord("Bb", easy.shapeShift), easy.capo))
        assertTrue(chordDifficulty("C") < chordDifficulty("F"))
        assertTrue(chordDifficulty("Am") < chordDifficulty("Bb"))
        assertTrue(chordDifficulty("G") < chordDifficulty("Eb"))
        assertTrue(chordDifficulty("C") < chordDifficulty("Cdim"))
        assertTrue(chordDifficulty("G") < chordDifficulty("G/B"))
    }

    @Test fun easyVersionLeavesAnAlreadyEasySongAlone() {
        val easy = easyChordVersion(listOf("C", "G", "Am", "Em"))
        assertEquals(0, easy.capo)
        assertEquals(0, easy.shapeShift)
        assertFalse(easy.easier)
        val alsoEasy = easyChordVersion(listOf("G", "D", "Em", "C"))
        assertEquals(0, alsoEasy.capo)
        assertFalse(alsoEasy.easier)
        // nothing to play is not easier either
        assertFalse(easyChordVersion(emptyList()).easier)
        assertFalse(easyChordVersion(listOf("N.C.")).easier)
    }

    @Test fun diagramsForCommonChordsAndHonestNulls() {
        assertEquals(listOf(-1, 3, 2, 0, 1, 0), chordDiagram("C")!!.frets)
        assertEquals(listOf(-1, 0, 2, 2, 1, 0), chordDiagram("Am")!!.frets)
        val f = chordDiagram("F")!!
        assertEquals(listOf(1, 3, 3, 2, 1, 1), f.frets)
        assertEquals(1, f.barreFret)
        assertEquals(1, f.baseFret)
        assertEquals(listOf(-1, 2, 0, 0, 0, 3), chordDiagram("G/B")!!.frets)
        assertEquals(listOf(0, 3, 2, 0, 1, 0), chordDiagram("C/E")!!.frets)
        // movable shapes: Bb is the A shape at the first fret, F#m the E shape at the second
        assertEquals(listOf(-1, 1, 3, 3, 3, 1), chordDiagram("Bb")!!.frets)
        assertEquals(listOf(2, 4, 4, 2, 2, 2), chordDiagram("F#m")!!.frets)
        assertEquals(2, chordDiagram("F#m")!!.baseFret)
        // the suffixes sheets write most
        for (chord in listOf("G7", "Cmaj7", "Dm7", "Dsus2", "Asus4", "Cadd9", "Cdim", "Caug", "Ebmaj7", "Bbm7", "F#sus4", "Ebadd9")) {
            assertTrue(chord, chordDiagram(chord) != null)
        }
        assertEquals(listOf(-1, 5, 3, 3, 3, -1), chordDiagram("Bb/D")!!.frets)
        // unknown or unplayable honestly has no diagram
        assertNull(chordDiagram("C13"))
        assertNull(chordDiagram("F#m7b5"))
        assertNull(chordDiagram("N.C."))
        assertNull(chordDiagram("Hello"))
    }

    @Test fun kompilasiTitlesMustNameThisSongStrictly() {
        assertTrue(kompilasiTitleMatches("Chord Denny Caknan - Satru", "Satru", "Denny Caknan"))
        assertTrue(kompilasiTitleMatches("Denny Caknan – Satru (Chord Gitar)", "Satru", "Denny Caknan"))
        assertTrue(kompilasiTitleMatches("Chord Gitar Satru Denny Caknan Kunci Dasar Mudah", "Satru", "Denny Caknan"))
        // a sequel, a longer title containing this one, and another artist's song are all another song
        assertFalse(kompilasiTitleMatches("Chord Denny Caknan - Satru 2", "Satru", "Denny Caknan"))
        assertFalse(kompilasiTitleMatches("Chord Denny Caknan - Cinta Terlarang", "Cinta", "Denny Caknan"))
        assertFalse(kompilasiTitleMatches("Chord Nella Kharisma - Satru", "Satru", "Denny Caknan"))
    }

    @Test fun kompilasiFeedGivesTheSheetKeyAndCredit() {
        fun entry(title: String, url: String, key: String) = JSONObject()
            .put("title", JSONObject().put("\$t", title))
            .put("link", org.json.JSONArray().put(JSONObject().put("rel", "alternate").put("href", url)))
            .put("content", JSONObject().put("\$t", """
                <p>Chordnya:</p><pre data-key="$key">Intro : Am G F E
                Am          G
                Tresno ra bakal ilang
                F           E
                senajan kowe lungo</pre><p>Baca juga lagu lain</p>
            """.trimIndent()))
        val feed = JSONObject().put("feed", JSONObject().put("entry", org.json.JSONArray()
            .put(entry("Chord Denny Caknan - Satru 2", "https://www.kompilasichord.com/2024/01/satru-2.html", "C"))
            .put(entry("Chord Denny Caknan - Satru", "https://www.kompilasichord.com/2023/05/satru.html", "Am"))))
        val sheet = parseKompilasiChordFeed(feed.toString(), "Satru", "Denny Caknan")!!
        assertEquals("KompilasiChord", sheet.sourceName)
        assertEquals("https://www.kompilasichord.com/2023/05/satru.html", sheet.sourceUrl)
        assertEquals("Am", sheet.tonality)
        assertEquals(ChordLineKind.SECTION, sheet.lines[0].kind)
        assertTrue(sheet.lines.any { line -> line.segments.any { it.chord == "Am" } })
        // no entry naming this song, no sheet
        assertNull(parseKompilasiChordFeed(feed.toString(), "Kartonyono Medot Janji", "Denny Caknan"))
    }

    @Test fun chordYesCandidatesAndInlineSheetGiveTheSheet() {
        val search = """
            <a href="/chord/denny-caknan-satru">Satru</a>
            <a href="/chord/denny-caknan-satru-2">Satru 2</a>
            <a href="https://chordyes.com/chord/nella-kharisma-satru">Satru</a>
            <a href="/artist/denny-caknan">Denny Caknan</a>
        """.trimIndent()
        assertEquals(
            listOf("https://chordyes.com/chord/denny-caknan-satru"),
            chordYesCandidates(search, "Satru", "Denny Caknan"),
        )
        val page = """
            <html><body><div id="originalChordContent">
            <div><span class="chord">Am</span>Tresno ra <span class="chord">G</span>bakal ilang</div>
            <div><span class="chord">F</span>senajan <span class="chord">E</span>kowe lungo</div>
            <div><span class="chord">Am</span>ninggal <span class="chord">G</span>aku dewe</div>
            </div><div>Chord lagu lain: <span class="chord">C</span>bukan bagian sheet</div></body></html>
        """.trimIndent()
        val sheet = parseChordYesPage(page, "https://chordyes.com/chord/denny-caknan-satru")!!
        assertEquals("ChordYes", sheet.sourceName)
        assertEquals("Am", sheet.lines[0].segments.first().chord)
        assertTrue(sheet.lines.none { line -> line.segments.any { "bukan bagian" in it.text } })
        // a page without the original-chord block is no sheet
        assertNull(parseChordYesPage("<html><body>nope</body></html>", "https://chordyes.com/chord/x"))
    }

    @Test fun aPickedProviderIsAskedAlone() = runBlocking {
        val requests = AtomicInteger()
        val hosts = mutableListOf<String>()
        val client = fakeClient(requests) { request ->
            hosts += request.url.host
            when {
                request.url.host == "chordyes.com" && request.url.encodedPath == "/search" ->
                    200 to """<a href="/chord/denny-caknan-satru">x</a>"""
                request.url.host == "chordyes.com" -> 200 to """
                    <div id="originalChordContent">
                    <div><span class="chord">Am</span>Tresno <span class="chord">G</span>ra bakal</div>
                    <div><span class="chord">F</span>senajan <span class="chord">E</span>kowe lungo</div>
                    </div>
                """.trimIndent()
                else -> 403 to "refused"
            }
        }
        val source = ChordSource(client)
        val sheet = source.find("Satru", "Denny Caknan", ChordProvider.CHORD_YES)!!
        assertEquals("ChordYes", sheet.sourceName)
        // only the picked site was asked, twice: its search and its sheet
        assertEquals(listOf("chordyes.com", "chordyes.com"), hosts)
        // a picked site's miss is the answer, not a fall-through to the rotation
        hosts.clear()
        assertNull(source.find("Satru", "Denny Caknan", ChordProvider.KOMPILASI_CHORD))
        assertEquals(listOf("www.kompilasichord.com"), hosts)
        Unit
    }
}
