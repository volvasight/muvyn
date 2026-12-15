package com.volvasight.muvyn.data

import com.volvasight.muvyn.data.source.Song
import java.io.IOException
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** A miss is retried after a while, a huge answer fails cleanly, and the LRC parser is bounded. */
class LyricsRobustnessTest {
    private val song = Song("id", "Konco Mesra", "Nella Kharisma", 301, null)

    /** Every site says no; [asked] counts requests, [now] is the source's clock. */
    private fun missingSource(asked: MutableList<String>, now: () -> Long) =
        LyricsSource(OkHttpClient.Builder().addInterceptor { c ->
            asked += c.request().url.host
            Response.Builder().request(c.request()).protocol(Protocol.HTTP_1_1).code(404).message("x")
                .body("".toResponseBody()).build()
        }.build(), nowMs = now)

    @Test fun aMissIsRememberedBrieflyThenAskedAgain() = runBlocking {
        val asked = mutableListOf<String>()
        var now = 1_000_000L
        val s = missingSource(asked) { now }
        assertNull(s.get(song))
        val firstRound = asked.size
        assertTrue(firstRound > 0)
        // reopening lyrics straight away does not broadcast the song again
        assertNull(s.get(song))
        assertEquals(firstRound, asked.size)
        // after the miss ages out, reopening (or replaying) asks again
        now += LyricsSource.MISS_TTL_MS + 1
        assertNull(s.get(song))
        assertTrue(asked.size > firstRound)
    }

    @Test fun aPerSourceMissAlsoAgesOut() = runBlocking {
        val asked = mutableListOf<String>()
        var now = 1_000_000L
        val s = missingSource(asked) { now }
        assertNull(s.from(song, Lyrics.LRCLIB))
        val firstRound = asked.size
        assertNull(s.from(song, Lyrics.LRCLIB))
        assertEquals(firstRound, asked.size)
        now += LyricsSource.MISS_TTL_MS + 1
        assertNull(s.from(song, Lyrics.LRCLIB))
        assertTrue(asked.size > firstRound)
    }

    @Test fun aHugeAnswerFailsCleanlyAndIsNotRemembered() = runBlocking {
        var lrclibAsked = 0
        val huge = "x".repeat(5 * 1024 * 1024)
        val s = LyricsSource(OkHttpClient.Builder().addInterceptor { c ->
            val isLrclib = c.request().url.host == "lrclib.net"
            if (isLrclib) lrclibAsked++
            Response.Builder().request(c.request()).protocol(Protocol.HTTP_1_1)
                .code(if (isLrclib) 200 else 404).message("x")
                .body((if (isLrclib) huge else "").toResponseBody()).build()
        }.build())
        try { s.get(song); fail("a huge answer must fail, not be read whole") } catch (e: IOException) { }
        val firstRound = lrclibAsked
        assertTrue(firstRound > 0)
        // the failure was not cached for the run: asking again really asks again
        try { s.get(song); fail() } catch (e: IOException) { }
        assertTrue(lrclibAsked > firstRound)
    }

    @Test fun lrcParserSkipsBrokenLines() {
        val lines = LyricsSource.parseLrc(
            """
            [ti:Some title]
            not a lyric line
            [00:04.44]Easy come
            [99:99.99]impossible seconds
            [99999999999999999999:00.00]impossible minutes
            [00:08.30]
            [01:02.5]Last
            """.trimIndent(),
        )
        assertEquals(listOf("Easy come", "Last"), lines.map { it.text })
        assertEquals(listOf(4_440L, 62_500L), lines.map { it.atMs })
    }

    @Test fun lrcParserIsBounded() {
        val many = (0 until 20_000).joinToString("\n") { "[00:%02d.00]line $it".format(it % 60) }
        assertEquals(LyricsSource.MAX_LRC_LINES, LyricsSource.parseLrc(many).size)
        // an overlong line is skipped, the ones around it survive
        val long = "[00:01.00]before\n[00:02.00]" + "x".repeat(5_000) + "\n[00:03.00]after"
        assertEquals(listOf("before", "after"), LyricsSource.parseLrc(long).map { it.text })
    }
}
