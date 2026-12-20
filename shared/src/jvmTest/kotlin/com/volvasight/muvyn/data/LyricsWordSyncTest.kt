package com.volvasight.muvyn.data

import com.volvasight.muvyn.data.source.Song
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricsWordSyncTest {
    private val song = Song("id", "Konco Mesra", "Nella Kharisma Official", 301, null)

    @Test fun lrclibLyricsFileGivesWordTimes() {
        val yaml = """
            version: '1.0'
            metadata:
              title: Konco Mesra
            lines:
            - text: Sleepin', you're mine
              start_ms: 1000
              end_ms: 3000
              words:
              - text: 'Sleepin'', '
                start_ms: 1000
              - text: 'you''re '
                start_ms: 1800
              - text: mine
                start_ms: 2400
            - text: second line
              start_ms: 4000
              end_ms: 5000
        """.trimIndent()
        val lines = LyricsSource.parseLyricsFile(yaml)
        assertEquals(2, lines.size)
        assertEquals("Sleepin', you're mine", lines[0].text)
        assertEquals(
            listOf(LyricWord(1000, 1800, "Sleepin', "), LyricWord(1800, 2400, "you're "), LyricWord(2400, 3000, "mine")),
            lines[0].words,
        )
        assertTrue(lines[1].words.isEmpty())
        // and an LRCLIB entry carrying it beats its own line-timed LRC
        val entry = JSONObject().put("hasWordSync", true).put("lyricsfile", yaml)
            .put("syncedLyrics", "[00:01.00] Sleepin', you're mine").put("plainLyrics", JSONObject.NULL)
        val found = LyricsSource.fromEntry(entry) as Lyrics.Timed
        assertEquals(LyricsKind.WORD, found.kind())
    }

    @Test fun lyricsPlusSyllablesGroupIntoLinesWithoutCredits() {
        fun syl(time: Long, text: String, end: Int) = JSONObject().put("time", time).put("duration", 400)
            .put("text", text).put("isLineEnding", end)
        val entries = JSONArray()
            .put(syl(0, "Lyrics by: Someone", 1))
            .put(syl(1000, "Kon", 0)).put(syl(1400, "co ", 0)).put(syl(1800, "mesra", 1))
            .put(syl(3000, "second", 1))
        val lines = LyricsSource.lyricsPlusLines(entries, "syllable")
        assertEquals(listOf("Konco mesra", "second"), lines.map { it.text })
        assertEquals(3, lines[0].words.size)
        assertEquals(LyricWord(1000, 1400, "Kon"), lines[0].words[0])
    }

    /** KuGou answers line-timed in the top tier, Lastwave word-timed in a later one. */
    private fun twoSources(wordSync: Boolean, lastwaveDelayMs: Long = 0): LyricsSource {
        val candidates = """{"candidates":[{"id":"1","accesskey":"k","song":"Konco Mesra","singer":"Nella Kharisma","duration":301000}]}"""
        val lrc = java.util.Base64.getEncoder().encodeToString("[00:01.00] first line".toByteArray())
        val lastwave = JSONObject().put("title", "Konco Mesra").put("artist", "Nella Kharisma").put("durationMs", 301_000)
            .put("lines", JSONArray().put(JSONObject().put("start", 1000).put("end", 3000).put("text", "Konco mesra")
                .put("words", JSONArray().put(JSONObject().put("text", "Konco ").put("start", 1000))
                    .put(JSONObject().put("text", "mesra").put("start", 1800).put("end", 2600)))))
        return LyricsSource(OkHttpClient.Builder().addInterceptor { c ->
            val url = c.request().url
            if (url.host == "clashgram.org" && lastwaveDelayMs > 0) Thread.sleep(lastwaveDelayMs)
            val body = when {
                url.host == "clashgram.org" -> lastwave.toString()
                url.host != "lyrics.kugou.com" -> null
                url.encodedPath.endsWith("/search") -> candidates
                url.queryParameter("fmt") == "lrc" -> """{"content":"$lrc"}"""
                else -> """{"content":"not karaoke"}"""
            }
            Response.Builder().request(c.request()).protocol(Protocol.HTTP_1_1).code(if (body == null) 404 else 200).message("x")
                .body((body ?: "").toResponseBody()).build()
        }.build(), wordSync = { wordSync })
    }

    @Test fun wordSyncPriorityKeepsAskingUntilWordTimedWins() = runBlocking {
        val found = twoSources(wordSync = true).get(song) as Lyrics.Timed
        assertEquals(Lyrics.LASTWAVE, found.from)
        assertEquals(LyricsKind.WORD, found.kind())
    }

    /**
     * Kyra, 2026-12-21: the song was already playing and lyrics still said searching, where
     * they used to appear satset. Word-sync priority must not hold the first lyrics hostage:
     * KuGou's line-timed answer shows at once, Lastwave's word-timed upgrade lands behind it.
     */
    @Test fun firstLyricsShowWithoutWaitingForTheSlowWordSource() = runBlocking {
        val early = ArrayList<Pair<String, Long>>()
        val started = System.currentTimeMillis()
        val found = twoSources(wordSync = true, lastwaveDelayMs = 2_000).get(song) { lyrics ->
            early += ((lyrics as Lyrics.Timed).from) to (System.currentTimeMillis() - started)
        } as Lyrics.Timed
        assertEquals(Lyrics.KUGOU, early.first().first)
        assertTrue("first lyrics at ${early.first().second} ms, slow source held them up", early.first().second < 1_000)
        assertEquals(Lyrics.LASTWAVE, found.from)
        assertEquals(LyricsKind.WORD, found.kind())
    }

    @Test fun withoutWordSyncPriorityTheTopTierStillWins() = runBlocking {
        val found = twoSources(wordSync = false).get(song) as Lyrics.Timed
        assertEquals(Lyrics.KUGOU, found.from)
    }
}
