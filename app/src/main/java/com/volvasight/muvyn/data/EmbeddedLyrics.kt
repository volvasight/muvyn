package com.volvasight.muvyn.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Lyrics written into a music file on this phone, read on the phone and nowhere else:
 * ID3 USLT (MP3), the Vorbis LYRICS comment (FLAC/Ogg), and the MP4 ©lyr atom (M4A).
 * Only the head of the file is read, where tags live; a file with no lyrics is a clean null.
 * The text itself is read by [embeddedLyrics]: LRC in the tag stays timed, else plain lines.
 */
object EmbeddedLyrics {
    private const val HEAD_BYTES = 6 * 1024 * 1024

    suspend fun read(context: Context, songId: String): Lyrics? = withContext(Dispatchers.IO) {
        val uri = LocalMusic.uriOf(songId) ?: return@withContext null
        runCatching {
            val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
                val out = java.io.ByteArrayOutputStream(); val buf = ByteArray(64 * 1024)
                while (out.size() < HEAD_BYTES) { val n = input.read(buf, 0, minOf(buf.size, HEAD_BYTES - out.size())); if (n < 0) break; out.write(buf, 0, n) }
                out.toByteArray()
            }
                ?: return@runCatching null
            extract(bytes)?.let(::embeddedLyrics)
        }.getOrNull()
    }

    /** The lyrics text in these file-head bytes, whichever tag carries it; null when none does. */
    internal fun extract(b: ByteArray): String? =
        uslt(b) ?: vorbis(b) ?: mp4(b)

    /** ID3v2 USLT: encoding byte, language, a NUL-ended description, then the words. */
    private fun uslt(b: ByteArray): String? {
        val at = indexOf(b, "USLT".toByteArray(Charsets.US_ASCII)) ?: return null
        if (at + 10 >= b.size) return null
        // frame size: synchsafe in v2.4, plain big-endian in v2.3; take whichever fits the file
        val raw = intAt(b, at + 4)
        val sync = ((b[at + 4].toInt() and 0x7f) shl 21) or ((b[at + 5].toInt() and 0x7f) shl 14) or
            ((b[at + 6].toInt() and 0x7f) shl 7) or (b[at + 7].toInt() and 0x7f)
        val size = listOf(raw, sync).firstOrNull { it in 5..(b.size - at - 10) } ?: return null
        val body = b.copyOfRange(at + 10, at + 10 + size)
        if (body.size < 5) return null
        val encoding = body[0].toInt()
        val wide = encoding == 1 || encoding == 2
        var i = 4 // encoding + language
        // skip the description up to its terminator (one NUL, or two for UTF-16)
        while (i < body.size) {
            if (body[i].toInt() == 0 && (!wide || (i + 1 < body.size && body[i + 1].toInt() == 0))) { i += if (wide) 2 else 1; break }
            i += if (wide) 2 else 1
        }
        if (i >= body.size) return null
        return decode(body.copyOfRange(i, body.size), encoding)
    }

    /** Vorbis comment "LYRICS=…" (FLAC/Ogg): a little-endian length, then UTF-8 words. */
    private fun vorbis(b: ByteArray): String? {
        for (key in listOf("LYRICS=", "Lyrics=", "lyrics=")) {
            val at = indexOf(b, key.toByteArray(Charsets.US_ASCII)) ?: continue
            if (at < 4) continue
            val len = (b[at - 4].toInt() and 0xff) or ((b[at - 3].toInt() and 0xff) shl 8) or
                ((b[at - 2].toInt() and 0xff) shl 16) or ((b[at - 1].toInt() and 0xff) shl 24)
            val start = at + key.length
            val end = minOf(b.size, at + len)
            if (len <= key.length || end <= start) continue
            return String(b, start, end - start, Charsets.UTF_8)
        }
        return null
    }

    /** MP4 ©lyr atom: its data atom carries UTF-8 (or UTF-16) words after a 16-byte header. */
    private fun mp4(b: ByteArray): String? {
        val at = indexOf(b, byteArrayOf(0xA9.toByte(), 'l'.code.toByte(), 'y'.code.toByte(), 'r'.code.toByte())) ?: return null
        val data = indexOf(b, "data".toByteArray(Charsets.US_ASCII), at) ?: return null
        if (data + 12 >= b.size) return null
        val size = intAt(b, data - 4)
        val start = data + 12 // "data" + type + locale
        val end = if (size > 16) minOf(b.size, data - 4 + size) else b.size
        if (end <= start) return null
        val body = b.copyOfRange(start, end)
        val wide = body.size >= 2 && body[0].toInt() == 0xFE.toByte().toInt() && body[1].toInt() == 0xFF.toByte().toInt()
        return decode(body, if (wide) 1 else 3)
    }

    private fun decode(bytes: ByteArray, encoding: Int): String? {
        val charset = when (encoding) {
            1 -> Charsets.UTF_16 // BOM decides the order
            2 -> Charsets.UTF_16BE
            3 -> Charsets.UTF_8
            else -> Charsets.ISO_8859_1
        }
        return String(bytes, charset).trim('\u0000', ' ', '\n', '\r', '\t').takeIf { it.isNotEmpty() }
    }

    private fun intAt(b: ByteArray, at: Int): Int =
        ((b[at].toInt() and 0xff) shl 24) or ((b[at + 1].toInt() and 0xff) shl 16) or
            ((b[at + 2].toInt() and 0xff) shl 8) or (b[at + 3].toInt() and 0xff)

    private fun indexOf(b: ByteArray, needle: ByteArray, from: Int = 0): Int? {
        if (needle.isEmpty() || b.size < needle.size) return null
        outer@ for (i in from..b.size - needle.size) {
            for (j in needle.indices) if (b[i + j] != needle[j]) continue@outer
            return i
        }
        return null
    }
}
