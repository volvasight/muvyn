package com.volvasight.muvyn.data

import com.volvasight.muvyn.data.source.Song
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class LyricsPickTest {
    private val song = Song("id", "Konco Mesra", "Nella Kharisma Official", 301, null)
    private val entry = JSONObject().put("duration", 301.0).put("syncedLyrics", "[00:01.00] first line").put("plainLyrics", JSONObject.NULL)

    /** Only LRCLIB has the song; every other site says no. Every request is counted. */
    private fun source(asked: MutableList<String> = mutableListOf(), off: Set<String> = emptySet()) = LyricsSource(OkHttpClient.Builder().addInterceptor { c ->
        asked += c.request().url.host
        val ok = c.request().url.host == "lrclib.net" && c.request().url.encodedPath.endsWith("/get")
        Response.Builder().request(c.request()).protocol(Protocol.HTTP_1_1).code(if (ok) 200 else 404).message("x")
            .body((if (ok) entry.toString() else "").toResponseBody()).build()
    }.build(), off = { off })

    @Test fun eachSourceAnswersOnItsOwn() = runBlocking {
        val s = source()
        assertEquals("LRCLIB", (s.from(song, Lyrics.LRCLIB) as Lyrics.Timed).from)
        assertNull(s.from(song, Lyrics.DEEZER))
    }

    @Test fun aSourceIsAskedOnceAndRemembered() = runBlocking {
        val asked = mutableListOf<String>()
        val s = source(asked)
        s.from(song, Lyrics.LRCLIB); s.from(song, Lyrics.LRCLIB)
        assertEquals(1, asked.count { it == "lrclib.net" })
    }

    @Test fun aPickWithNothingFallsBackToTheBestMatch() = runBlocking {
        val s = source()
        assertEquals("LRCLIB", (s.get(song, pick = Lyrics.DEEZER) as Lyrics.Timed).from)
    }

    @Test fun aPickOfASourceTurnedOffIsIgnored() = runBlocking {
        val asked = mutableListOf<String>()
        val s = source(asked, off = setOf(Lyrics.LRCLIB))
        assertNull(s.get(song, pick = Lyrics.LRCLIB))
        assertEquals(0, asked.count { it == "lrclib.net" })
    }

    @Test fun aFileOnThisPhoneIsNeverAskedAboutOnline() = runBlocking {
        val asked = mutableListOf<String>()
        val s = source(asked)
        val local = song.copy(id = "local:42")
        assertNull(s.get(local))
        assertNull(s.get(local, pick = Lyrics.LRCLIB))
        assertNull(s.from(local, Lyrics.LRCLIB))
        assertEquals(emptyList<String>(), asked)
    }

    /** KuGou has the song timed; no later tier (or LRCLIB) may be asked once the top tier answers. */
    @Test fun theTopTierAnsweringStopsTheRest() = runBlocking {
        val asked = mutableListOf<String>()
        val candidates = """{"candidates":[{"id":"1","accesskey":"k","song":"Konco Mesra","singer":"Nella Kharisma","duration":301000}]}"""
        val lrc = java.util.Base64.getEncoder().encodeToString("[00:01.00] first line\n[00:05.00] second line".toByteArray())
        val s = LyricsSource(OkHttpClient.Builder().addInterceptor { c ->
            asked += c.request().url.host
            val url = c.request().url
            val body = when {
                url.host != "lyrics.kugou.com" -> null
                url.encodedPath.endsWith("/search") -> candidates
                url.queryParameter("fmt") == "lrc" -> """{"content":"$lrc"}"""
                else -> """{"content":"not karaoke"}"""
            }
            Response.Builder().request(c.request()).protocol(Protocol.HTTP_1_1).code(if (body == null) 404 else 200).message("x")
                .body((body ?: "").toResponseBody()).build()
        }.build(), wordSync = { false })
        val found = s.get(song) as Lyrics.Timed
        assertEquals(Lyrics.KUGOU, found.from)
        assertEquals("first line", found.lines.first().text)
        assertEquals(setOf("lyrics.kugou.com"), asked.toSet())
    }

    @Test fun onlyTheSourcesLeftOnAreListed() {
        assertEquals(Lyrics.SOURCES - setOf(Lyrics.NETEASE, Lyrics.UNISON), source(off = setOf(Lyrics.NETEASE, Lyrics.UNISON)).enabledSources())
    }

    @Test fun lyricsAreGroupedByHowTheyAreTimed() {
        val word = Lyrics.Timed(listOf(LyricLine(0, "a", listOf(LyricWord(0, 5, "a")))))
        assertEquals(LyricsKind.WORD, word.kind())
        assertEquals(LyricsKind.LINE, Lyrics.Timed(listOf(LyricLine(0, "a"))).kind())
        assertEquals(LyricsKind.PLAIN, Lyrics.Plain(listOf("a")).kind())
        assertNotNull(word)
    }

    /** Lastwave stand-in answering every lyrics request with [answer]. */
    private fun lastwave(answer: JSONObject) = LyricsSource(OkHttpClient.Builder().addInterceptor { c ->
        val ok = c.request().url.host == "clashgram.org"
        Response.Builder().request(c.request()).protocol(Protocol.HTTP_1_1).code(if (ok) 200 else 404).message("x")
            .body((if (ok) answer.toString() else "").toResponseBody()).build()
    }.build())

    private fun lastwaveAnswer(title: String, durationMs: Long) = JSONObject().put("title", title).put("artist", "Nella Kharisma").put("durationMs", durationMs)
        .put("syncType", "word").put("lines", org.json.JSONArray()
            .put(JSONObject().put("start", 1000).put("end", 3000).put("text", "Konco mesra").put("isBg", false).put("words", org.json.JSONArray()
                .put(JSONObject().put("text", "Konco ").put("start", 1000)).put(JSONObject().put("text", "mesra").put("start", 1800).put("end", 2600))))
            .put(JSONObject().put("start", 2000).put("end", 2500).put("text", "ooh").put("isBg", true)))

    @Test fun lastwaveGivesWordTimingWithoutBackgroundSinging() = runBlocking {
        val l = lastwave(lastwaveAnswer("Konco Mesra", 301_000)).from(song, Lyrics.LASTWAVE) as Lyrics.Timed
        assertEquals(Lyrics.LASTWAVE, l.from)
        assertEquals(listOf("Konco mesra"), l.lines.map { it.text })
        assertEquals(listOf(LyricWord(1000, 1800, "Konco "), LyricWord(1800, 2600, "mesra")), l.lines[0].words)
    }

    @Test fun lastwaveBareWordsAndSyllablesGetTheirSpacesFromTheLine() {
        // Kyra's phone: Auto picked Lastwave and Impact showed ITCOULDALLBEYOURSIFYOU — that
        // entry's words arrive bare, no trailing spaces, unlike the shape above. Whole words
        // take the line's spaces back; syllables stay joined until the line's space, so
        // "Perjalanan" never becomes "Perja la nan"; a censored word the line doesn't spell
        // still ends with the space before the next word that matches.
        fun line(text: String, vararg words: String) = JSONObject().put("start", 1000).put("end", 9000).put("text", text)
            .put("words", org.json.JSONArray(words.mapIndexed { i, w -> JSONObject().put("text", w).put("start", 1000 + i * 100) }))
        val lines = LyricsSource.lastwaveLines(org.json.JSONArray()
            .put(line("It could all be yours if you", "It", "could", "all", "be", "yours", "if", "you"))
            .put(line("Perjalanan membawamu", "Perja", "la", "nan", "mem", "ba", "wa", "mu"))
            .put(line("can't ******* stand it", "can't", "fucking", "stand", "it"))
            .put(line("Can you hear the silence?", "Can ", "you ", "hear ", "the ", "silence?")))
        assertEquals(
            listOf("It ", "could ", "all ", "be ", "yours ", "if ", "you"),
            lines[0].words.map { it.text },
        )
        assertEquals(listOf("Perja", "la", "nan ", "mem", "ba", "wa", "mu"), lines[1].words.map { it.text })
        assertEquals(listOf("can't ", "fucking ", "stand ", "it"), lines[2].words.map { it.text })
        assertEquals(listOf("Can ", "you ", "hear ", "the ", "silence?"), lines[3].words.map { it.text })
        // and the words join back into each line, which is what every style and the
        // Classic page's sweep rely on
        lines.filterIndexed { i, _ -> i != 2 }.forEach { assertEquals(it.text, it.words.joinToString("") { w -> w.text }.trim()) }
    }

    @Test fun lastwaveAnswerForAnotherSongIsAMiss() = runBlocking {
        assertNull(lastwave(lastwaveAnswer("Konco Mesra 2", 301_000)).from(song, Lyrics.LASTWAVE))
        assertNull(lastwave(lastwaveAnswer("Konco Mesra", 250_000)).from(song, Lyrics.LASTWAVE))
    }
}
