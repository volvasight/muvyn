package com.volvasight.muvyn.data.source

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/** A DASH playlist like the add-ons send, with [codecs] and parts under [base]. */
fun mpd(base: String, codecs: String = "flac", timeline: String = """<S d="176128" r="1"/><S d="164257"/>""") = """<?xml version='1.0' encoding='UTF-8'?>
<MPD xmlns="urn:mpeg:dash:schema:mpd:2011" type="static" mediaPresentationDuration="PT2M55.459S"><Period id="0">
<AdaptationSet contentType="audio" mimeType="audio/mp4"><Representation id="FLAC,44100,16" codecs="$codecs" bandwidth="1011966" audioSamplingRate="44100">
<SegmentTemplate timescale="44100" initialization="$base/0.mp4?token=a&amp;info=b" media="$base/${'$'}Number${'$'}.mp4?token=a&amp;info=b" startNumber="1">
<SegmentTimeline>$timeline</SegmentTimeline></SegmentTemplate></Representation></AdaptationSet></Period></MPD>"""

fun box(type: String, payload: ByteArray) = Buffer().writeInt(8 + payload.size).writeUtf8(type).write(payload).readByteArray()

/** The FLAC header blocks inside dfLa: STREAMINFO, flagged last, 34 bytes. */
val flacBlocks = byteArrayOf(0x80.toByte(), 0, 0, 34) + ByteArray(34) { it.toByte() }
val initPart = box("ftyp", "iso6".toByteArray()) + box("moov", box("trak", box("dfLa", ByteArray(4) + flacBlocks)))
fun mediaPart(n: Int) = box("moof", ByteArray(12)) + box("mdat", "frames-$n;".toByteArray())

class DashTest {
    private val fails = ConcurrentHashMap<String, Int>()
    private val server = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val p = request.requestUrl!!.encodedPath
                fails[p]?.let { if (it > 0) { fails[p] = it - 1; return MockResponse().setResponseCode(500) } }
                return when {
                    p == "/m.mpd" -> MockResponse().setBody(mpd(url("/a").toString()))
                    p == "/a/0.mp4" -> MockResponse().setBody(Buffer().write(initPart))
                    p.startsWith("/a/") -> MockResponse().setBody(Buffer().write(mediaPart(p.removePrefix("/a/").removeSuffix(".mp4").toInt())))
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        start()
    }
    private val out = File.createTempFile("dash", ".flac").also { it.delete() }

    @After fun stop() { server.shutdown(); out.delete() }

    @Test fun readsATimelineWithRepeats() {
        val t = parseDash(mpd("https://cdn.example/x", timeline = """<S d="10" r="2"/><S t="100" d="5"/>"""), "https://add.on/m.mpd")!!
        assertTrue(t.isFlac)
        assertEquals(1011966L, t.bandwidth)
        assertEquals(
            listOf("https://cdn.example/x/0.mp4?token=a&info=b") + (1..4).map { "https://cdn.example/x/$it.mp4?token=a&info=b" },
            t.parts,
        )
    }

    @Test fun startNumberTimeAndRelativeLinks() {
        val xml = """<MPD type="static"><Period><AdaptationSet mimeType="audio/mp4"><Representation id="r1" codecs="flac" bandwidth="900000">
            <SegmentTemplate initialization="i-${'$'}RepresentationID${'$'}.mp4" media="s/${'$'}Number%03d${'$'}-${'$'}Time${'$'}.mp4" startNumber="7">
            <SegmentTimeline><S t="50" d="10" r="1"/></SegmentTimeline></SegmentTemplate></Representation></AdaptationSet></Period></MPD>"""
        assertEquals(
            listOf("https://h.example/p/i-r1.mp4", "https://h.example/p/s/007-50.mp4", "https://h.example/p/s/008-60.mp4"),
            parseDash(xml, "https://h.example/p/m.mpd")!!.parts,
        )
    }

    @Test fun lossyAndUnknownShapesAreNotTaken() {
        assertFalse(parseDash(mpd("https://cdn.example/x", codecs = "mp4a.40.2"), "https://a/m.mpd")!!.isFlac)
        assertNull(parseDash(mpd("https://cdn.example/x", timeline = """<S d="10" r="-1"/>"""), "https://a/m.mpd"))
        assertNull(parseDash("""<MPD type="dynamic"><Period/></MPD>""", "https://a/m.mpd"))
        assertNull(parseDash("""<!DOCTYPE MPD [<!ENTITY x SYSTEM "file:///etc/passwd">]><MPD>&x;</MPD>""", "https://a/m.mpd"))
        assertNull(parseDash("#EXTM3U", "https://a/m.mpd"))
    }

    @Test fun joinsThePartsIntoOneFlacFile() = runBlocking {
        fails["/a/2.mp4"] = 1 // asked again once
        val seen = mutableListOf<Float>()
        saveDash(OkHttpClient(), server.url("/m.mpd").toString(), out) { seen += it }
        assertArrayEquals("fLaC".toByteArray() + flacBlocks + "frames-1;frames-2;frames-3;".toByteArray(), out.readBytes())
        assertEquals(1f, seen.last())
    }

    @Test fun aPartThatFailsTwiceDropsTheFile() = runBlocking {
        fails["/a/3.mp4"] = 2
        val e = runCatching { saveDash(OkHttpClient(), server.url("/m.mpd").toString(), out) }.exceptionOrNull()
        assertTrue(e is IOException)
        assertFalse(out.exists())
    }

    @Test fun notFlacInsideIsRefused() {
        val buf = java.io.ByteArrayOutputStream()
        val e = runCatching { FlacFromMp4(buf).add(box("moov", box("trak", ByteArray(20))) + mediaPart(1)) }.exceptionOrNull()
        assertTrue(e is IOException)
    }
}
