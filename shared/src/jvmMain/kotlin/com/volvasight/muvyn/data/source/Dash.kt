package com.volvasight.muvyn.data.source

import com.volvasight.muvyn.data.HttpCaps
import com.volvasight.muvyn.data.readCapped
import com.volvasight.muvyn.data.stringCapped

import kotlinx.coroutines.delay
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.w3c.dom.Element
import org.xml.sax.InputSource
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.io.StringReader
import java.net.URI
import javax.xml.parsers.DocumentBuilderFactory

/** The audio track of a DASH playlist: its codec, bits per second, and the links of its parts in play order, the start part first. */
class DashTrack(val codecs: String, val bandwidth: Long, val parts: List<String>) {
    /** Only FLAC is taken: its parts turn into a plain FLAC file ([FlacFromMp4]); ALAC would need another file format. */
    val isFlac get() = codecs.equals("flac", ignoreCase = true)
}

/**
 * Reads a static DASH playlist fetched from [url]: the best audio track, with its parts from a SegmentTemplate with a
 * SegmentTimeline, or a SegmentList. Null for anything else (a live playlist, a template with a fixed part length, one
 * file with byte ranges): those are no match, so they never reach a save.
 */
fun parseDash(xml: String, url: String): DashTrack? = runCatching {
    val factory = DocumentBuilderFactory.newInstance().apply {
        // the playlist comes from a stranger's server: no DOCTYPE, so no entities that read files or links
        runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
        isExpandEntityReferences = false
    }
    val mpd = factory.newDocumentBuilder().parse(InputSource(StringReader(xml))).documentElement
    if (mpd.tagName != "MPD" || mpd.attr("type") == "dynamic") return null
    val period = mpd.child("Period") ?: return null
    val (set, rep) = period.children("AdaptationSet").flatMap { s -> s.children("Representation").map { s to it } }
        .filter { (s, r) -> (r.attr("mimeType") ?: s.attr("mimeType") ?: s.attr("contentType") ?: "audio").startsWith("audio") }
        .maxByOrNull { it.second.attr("bandwidth")?.toLongOrNull() ?: 0 } ?: return null
    val base = listOf(mpd, period, set, rep).fold(URI(url)) { b, e -> e.child("BaseURL")?.textContent?.trim()?.takeIf { it.isNotEmpty() }?.let { b.resolve(it) } ?: b }
    val id = rep.attr("id").orEmpty()
    val bandwidth = rep.attr("bandwidth")?.toLongOrNull() ?: 0
    val template = rep.child("SegmentTemplate") ?: set.child("SegmentTemplate")
    val list = rep.child("SegmentList") ?: set.child("SegmentList")
    val parts = when {
        template != null -> {
            val media = template.attr("media") ?: return null
            // shortcut: a template with a fixed part length needs the playlist's length; add it when an add-on sends one
            val timeline = template.child("SegmentTimeline") ?: return null
            var n = template.attr("startNumber")?.toLongOrNull() ?: 1
            var t = 0L
            val out = listOfNotNull(template.attr("initialization")?.let { fill(it, id, bandwidth, n, t) }).toMutableList()
            for (s in timeline.children("S")) {
                s.attr("t")?.toLongOrNull()?.let { t = it }
                val d = s.attr("d")?.toLongOrNull() ?: return null
                val r = s.attr("r")?.toLongOrNull() ?: 0
                if (r !in 0..100_000) return null // -1 is "until the end", which needs the length too
                repeat(r.toInt() + 1) { out += fill(media, id, bandwidth, n++, t); t += d }
            }
            out
        }
        list != null -> listOfNotNull(list.child("Initialization")?.attr("sourceURL")) + list.children("SegmentURL").map { it.attr("media") ?: return null }
        else -> return null
    }
    if (parts.isEmpty()) return null
    val links = parts.map { base.resolve(it).toString() }
    // the playlist is a stranger's word: its parts get the same limits as any add-on link, judged from where the
    // playlist itself lives — a public playlist may not send the phone into the home network, plain http parts
    // only back to a home-network playlist's own host, and no other scheme at all
    val origin = url.toHttpUrlOrNull() ?: return null
    if (!links.all { addOnUrlAllowed(origin, it) }) return null
    DashTrack(rep.attr("codecs") ?: set.attr("codecs").orEmpty(), bandwidth, links)
}.getOrNull()

private fun Element.attr(name: String) = getAttribute(name).takeIf { it.isNotEmpty() }
private fun Element.children(name: String): List<Element> = (0 until childNodes.length).mapNotNull { childNodes.item(it) as? Element }.filter { it.tagName == name }
private fun Element.child(name: String) = children(name).firstOrNull()

/** A part's link from its template: `$Number$`, `$Time$` (with an optional `%05d` width), `$RepresentationID$`, `$Bandwidth$`, `$$`. */
private fun fill(template: String, id: String, bandwidth: Long, number: Long, time: Long): String =
    Regex("""\$(RepresentationID|Bandwidth|Number|Time)(?:%0(\d+)d)?\$|\$\$""").replace(template) { m ->
        when (m.groupValues[1]) {
            "RepresentationID" -> id
            "Bandwidth" -> bandwidth.toString()
            "Number" -> number.toString().padStart(m.groupValues[2].toIntOrNull() ?: 0, '0')
            "Time" -> time.toString().padStart(m.groupValues[2].toIntOrNull() ?: 0, '0')
            else -> "$"
        }
    }

/**
 * Turns the parts of a fragmented MP4 that holds FLAC into a plain FLAC file: the FLAC header kept in the start part
 * (its `dfLa` box), then the FLAC frames of every part (their `mdat` boxes), unchanged. A plain FLAC file can be jumped
 * around in by every player, which a fragmented MP4 without an index can't on the phone.
 */
class FlacFromMp4(private val out: OutputStream) {
    var started = false
        private set

    fun add(part: ByteArray) {
        var at = 0
        while (at < part.size) {
            if (part.size - at < 8) throw IOException("a part ends mid-box")
            var size = int(part, at).toLong() and 0xffffffffL
            var head = 8
            if (size == 1L) { size = (int(part, at + 8).toLong() shl 32) or (int(part, at + 12).toLong() and 0xffffffffL); head = 16 }
            else if (size == 0L) size = (part.size - at).toLong()
            if (size < head || at + size > part.size) throw IOException("a part ends mid-box")
            when (String(part, at + 4, 4, Charsets.ISO_8859_1)) {
                "moov" -> { out.write(flacHeader(part, at, at + size.toInt())); started = true }
                "mdat" -> { if (!started) throw IOException("audio before the FLAC header"); out.write(part, at + head, size.toInt() - head) }
            }
            at += size.toInt()
        }
    }

    /** "fLaC" and the metadata blocks from the `dfLa` box (after its version and flags), which starts with STREAMINFO. */
    private fun flacHeader(b: ByteArray, from: Int, to: Int): ByteArray {
        var i = from
        while (i + 8 <= to) {
            if (b[i] == 'd'.code.toByte() && b[i + 1] == 'f'.code.toByte() && b[i + 2] == 'L'.code.toByte() && b[i + 3] == 'a'.code.toByte() && i - 4 >= from) {
                val end = i - 4 + int(b, i - 4)
                if (end in i + 9..to && int(b, i + 4) == 0 && (b[i + 8].toInt() and 0x7f) == 0) return "fLaC".toByteArray() + b.copyOfRange(i + 8, end)
            }
            i++
        }
        throw IOException("the copy isn't FLAC")
    }

    private fun int(b: ByteArray, at: Int) =
        (b[at].toInt() and 0xff shl 24) or (b[at + 1].toInt() and 0xff shl 16) or (b[at + 2].toInt() and 0xff shl 8) or (b[at + 3].toInt() and 0xff)
}

/**
 * Saves the FLAC in the DASH playlist at [url] to [file]: the playlist, then each part in order (a failed part is asked
 * once more), joined by [FlacFromMp4]. Waits between parts while [mayGo] is false. Throws on any failure, and then the
 * file is gone; a cancel stops it between or inside parts.
 */
suspend fun saveDash(client: OkHttpClient, url: String, file: File, mayGo: () -> Boolean = { true }, progress: (Float) -> Unit = {}) {
    try {
        // its own guarded client, like the add-on lookup that found this playlist: no https downgrade, and no
        // redirect or part into the home network from a public playlist (see guardedForAddOn)
        val origin = url.toHttpUrlOrNull() ?: throw IOException("a DASH playlist link that isn't http or https")
        val client = client.guardedForAddOn(origin)
        val track = client.newCall(Request.Builder().url(url).build()).read { r ->
            if (!r.isSuccessful) throw IOException("playlist: HTTP ${r.code}")
            parseDash(r.body!!.stringCapped(HttpCaps.LIST_BYTES, "the DASH playlist"), url)
        } ?: throw IOException("a DASH playlist this can't read")
        if (!track.isFlac) throw IOException("the copy is ${track.codecs}, not FLAC")
        file.outputStream().buffered().use { out ->
            val flac = FlacFromMp4(out)
            track.parts.forEachIndexed { i, link ->
                while (!mayGo()) delay(300)
                // a whole part in memory first, so a part cut short is asked again and never half written
                val bytes = try { fetchPart(client, link) } catch (e: IOException) { delay(1_000); fetchPart(client, link) }
                flac.add(bytes)
                progress((i + 1f) / track.parts.size)
            }
            if (!flac.started) throw IOException("the copy isn't FLAC")
        }
    } catch (e: Throwable) {
        file.delete()
        throw e
    }
}

private suspend fun fetchPart(client: OkHttpClient, link: String): ByteArray = client.newCall(Request.Builder().url(link).build()).read { r ->
    if (!r.isSuccessful) throw IOException("part: HTTP ${r.code}")
    // a part is held whole in memory (see saveDash), so it gets a memory bound, far above any real part's size;
    // the song as a whole is not bounded, only the one piece of it kept in memory at a time
    r.body!!.readCapped(MAX_PART_BYTES, "a DASH part")
}

private const val MAX_PART_BYTES = 64L * 1024 * 1024
