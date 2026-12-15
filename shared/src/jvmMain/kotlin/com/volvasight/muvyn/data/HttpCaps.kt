package com.volvasight.muvyn.data

import okhttp3.ResponseBody
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/**
 * How much of a network answer may be read into memory. Every answer that is not the music itself (a manifest, a
 * search result, a release list, a picture) is small and known in advance, so it is read through here: a server
 * that answers forever, or with far more than the thing asked for, fails cleanly instead of filling the phone's
 * memory. The music itself is never read through here; it streams to the player or to a file.
 */
object HttpCaps {
    /** An add-on manifest, a session answer, a checksum list: a few KB in practice. */
    const val SMALL_BYTES = 256L * 1024
    /** One search or lookup answer: a handful of results. */
    const val JSON_BYTES = 1024L * 1024
    /** A longer list: many results, a playlist, a DASH playlist, a hundred releases with their notes. */
    const val LIST_BYTES = 8L * 1024 * 1024
    /** A whole web page read for the data inside it (a playlist embed, an extractor page). */
    const val PAGE_BYTES = 16L * 1024 * 1024
    /** A picture kept as bytes (a logo, a cover): the real ones are tens of KB. */
    const val IMAGE_BYTES = 4L * 1024 * 1024
}

/** The answer was bigger than [limitBytes], so it was not read. An [IOException], so callers' failure paths take it. */
class ResponseTooLarge(val limitBytes: Long, what: String) :
    IOException("$what answered with more than ${limitBytes / 1024} KB")

/**
 * The whole body as bytes, or [ResponseTooLarge] when it is over [maxBytes]. Reading stops one byte past the cap,
 * so an endless answer costs the cap and no more. Call inside the response's `use` block, like `body.bytes()`.
 */
fun ResponseBody.readCapped(maxBytes: Long, what: String): ByteArray {
    val source = source()
    // request() fills the buffer up to the cap and one byte more, or to the end of the answer, whichever is first
    source.request(maxBytes + 1)
    if (source.buffer.size > maxBytes) throw ResponseTooLarge(maxBytes, what)
    return source.readByteArray()
}

/** The whole body as text in its own charset (UTF-8 when it says none), capped like [readCapped]. */
fun ResponseBody.stringCapped(maxBytes: Long, what: String): String =
    String(readCapped(maxBytes, what), runCatching { contentType()?.charset(Charsets.UTF_8) }.getOrNull() ?: Charsets.UTF_8)

/**
 * Copies this stream to [out] while it stays within [maxBytes]; the bytes copied, or null when it went over (what
 * was written so far is the caller's to throw away). For a picture saved to a file, never for the music.
 */
fun InputStream.copyCapped(out: OutputStream, maxBytes: Long): Long? {
    val buf = ByteArray(64 * 1024)
    var done = 0L
    while (true) {
        val n = read(buf)
        if (n < 0) return done
        done += n
        if (done > maxBytes) return null
        out.write(buf, 0, n)
    }
}
