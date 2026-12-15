package com.volvasight.muvyn.data

import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.ResponseBody
import java.io.IOException
import org.json.JSONArray

/**
 * Lyrics translated into the phone's language, shown italic under each line (like NABEAT).
 *
 * Adapted from NABEAT's GoogleTranslateService, itself adapted from Metrolist's
 * LyricsTranslationClient (https://github.com/MetrolistGroup/Metrolist), GPL-3.0.
 *
 * Uses the public Google Translate web endpoint ("client=gtx"), which needs no API key.
 * It is unofficial and may be rate-limited or change without notice, so every failure is
 * non-fatal: the caller just shows the original lyrics. Nothing blocks the UI.
 */
object LyricsTranslate {
    private const val ENDPOINT = "https://translate.googleapis.com/translate_a/single"
    // Big enough for a whole song in one request (gtx accepts ~5000 chars via POST),
    // so Google sees the surrounding lines instead of translating each line in isolation.
    private const val MAX_BATCH_CHARS = 4500
    private const val MARKER_PREFIX = "__MUVYN_LINE_"
    private const val MARKER_SUFFIX = "__"
    /** Largest gtx answer read into memory; a batch is at most [MAX_BATCH_CHARS] chars, so this is generous. */
    private const val MAX_BODY_BYTES = 1024 * 1024

    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .build()

    /** Per song (lines + target language) for this run of the app, so reopening lyrics never re-asks. */
    private val cache = ConcurrentHashMap<String, List<String>>()

    /** The phone's language as a modern ISO code ("id" for Indonesian, never the legacy "in"). */
    fun deviceLanguage(): String = normalizeTarget(Locale.getDefault().toLanguageTag())

    /** ISO language codes the JVM knows; a code outside this is not a language Google can be asked for. */
    private val isoLanguages: Set<String> by lazy { Locale.getISOLanguages().toSet() }

    /** Three-letter codes Google supports that the JVM's two-letter ISO list does not carry. */
    private val googleThreeLetter = setOf(
        "ace", "ban", "bcl", "bho", "brx", "ceb", "ckb", "doi", "gom", "haw", "hmn", "ilo", "jw", "kok", "mai", "mni", "sat",
    )

    /**
     * Google expects "id" (not the legacy Java "in"), and region only for Chinese/Portuguese.
     * Anything that is not a real language code — blank, "und", private-use, malformed, unknown —
     * falls back to English instead of being sent as-is (which only earns an error or an empty answer).
     */
    internal fun normalizeTarget(code: String): String {
        val lower = code.trim().replace('_', '-').lowercase()
        val lang = lower.substringBefore('-')
        return when {
            lower.isBlank() || lang == "und" -> "en"
            // legacy Java codes, and codes Google spells differently
            lang == "in" -> "id"
            lang == "iw" -> "he"
            lang == "ji" -> "yi"
            lang == "fil" -> "tl"
            lang == "nb" || lang == "nn" -> "no"
            lang == "zh" && (lower.contains("hant") || lower.endsWith("-tw") || lower.endsWith("-hk") || lower.endsWith("-mo")) -> "zh-TW"
            lang == "zh" -> "zh-CN"
            lower == "pt-pt" -> "pt-PT"
            // private-use codes (qaa-qtz) and anything malformed or unknown: clean English fallback
            !lang.matches(Regex("[a-z]{2,3}")) || lang in "qaa".."qtz" || (lang !in isoLanguages && lang !in googleThreeLetter) -> "en"
            else -> lang
        }
    }

    /**
     * One translated string per input [line] (blank lines stay blank), or null when translation
     * failed or the lyrics are already in [target]'s language (no duplicate line under each line).
     */
    suspend fun translate(lines: List<String>, target: String = deviceLanguage()): List<String>? {
        if (lines.none { it.isNotBlank() }) return null
        val key = normalizeTarget(target) + "\n" + lines.joinToString("\n")
        cache[key]?.let { return it.takeIf { out -> out.any { s -> s.isNotBlank() } } }
        val out = try {
            withContext(Dispatchers.IO) { translateAll(lines, normalizeTarget(target)) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return null // offline, rate-limited, changed endpoint: original lyrics only
        }
        cache[key] = out
        return out.takeIf { it.any { s -> s.isNotBlank() } }
    }

    /** [batch] is a seam for tests; the real one asks Google. */
    internal fun translateAll(
        lines: List<String>, target: String,
        batch: (List<String>, String) -> List<String>? = ::translateBatch,
    ): List<String> {
        val output = MutableList(lines.size) { "" }
        // Group non-blank lines into batches of at most MAX_BATCH_CHARS characters.
        val pending = mutableListOf<Int>()
        var batchChars = 0
        fun flush() {
            if (pending.isEmpty()) return
            // taken and cleared before asking, whatever the answer: a batch already in the phone's language
            // (null) must not be carried into, and re-sent with, the next batch
            val indices = pending.toList()
            pending.clear()
            batchChars = 0
            val translated = batch(indices.map { lines[it] }, target) ?: return // already the phone's language: blank
            indices.forEachIndexed { i, lineIndex -> output[lineIndex] = translated[i] }
        }
        lines.forEachIndexed { index, line ->
            if (line.isBlank()) return@forEachIndexed
            if (batchChars + line.length > MAX_BATCH_CHARS) flush()
            pending += index
            batchChars += line.length + 1
        }
        flush()
        // A translation identical to its line (names, "oh oh") adds nothing under it.
        return output.mapIndexed { i, s -> if (s.equals(lines[i].trim(), ignoreCase = true)) "" else s }
    }

    /** Null when Google detects the batch is already in [target]'s language. */
    private fun translateBatch(batch: List<String>, target: String): List<String>? {
        if (batch.size == 1) {
            val (text, detected) = requestTranslation(batch[0], target)
            return if (sameLanguage(detected, target)) null else listOf(text.trim())
        }
        // 1) Whole block with plain newlines: best context, and gtx keeps one output line per input line.
        val (plain, detected) = requestTranslation(batch.joinToString("\n"), target)
        if (sameLanguage(detected, target)) return null
        val plainLines = plain.trimEnd('\n').split("\n")
        if (plainLines.size == batch.size) return plainLines.map { it.trim() }
        // 2) Line markers, 3) one request per line.
        val joined = batch.mapIndexed { i, line -> "$MARKER_PREFIX$i$MARKER_SUFFIX\n$line" }.joinToString("\n")
        val marked = runCatching { requestTranslation(joined, target).first }.getOrNull()
        return marked?.let { splitByMarkers(it, batch.size) }
            ?: batch.map { requestTranslation(it, target).first.trim() }
    }

    internal fun sameLanguage(detected: String?, target: String): Boolean =
        detected != null && normalizeTarget(detected).substringBefore('-') == normalizeTarget(target).substringBefore('-')

    internal fun splitByMarkers(translated: String, expected: Int): List<String>? {
        val regex = Regex("_{1,2}\\s*MUVYN_LINE_\\s*(\\d+)\\s*_{1,2}", RegexOption.IGNORE_CASE)
        val matches = regex.findAll(translated).toList()
        if (matches.size != expected) return null
        val result = MutableList(expected) { "" }
        matches.forEachIndexed { i, match ->
            val idx = match.groupValues[1].toIntOrNull() ?: return null
            if (idx !in 0 until expected) return null
            val start = match.range.last + 1
            val end = if (i + 1 < matches.size) matches[i + 1].range.first else translated.length
            result[idx] = translated.substring(start, end).trim()
        }
        return result
    }

    /** The translated text and the source language Google detected (null when it didn't say). */
    private fun requestTranslation(text: String, target: String): Pair<String, String?> {
        val body = FormBody.Builder()
            .add("client", "gtx")
            .add("sl", "auto")
            .add("tl", target)
            .add("dt", "t")
            .add("q", text)
            .build()
        val request = Request.Builder()
            .url(ENDPOINT)
            .post(body)
            .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) MUVYN")
            .build()
        client.newCall(request).execute().use { response ->
            check(response.isSuccessful) { "Translate HTTP ${response.code}" }
            return parseGtx(response.body.readCapped())
        }
    }

    /** gtx answers `[[["translated","original",...],...],null,"en",...]`: segments, then the detected language. */
    internal fun parseGtx(raw: String): Pair<String, String?> {
        val root = JSONArray(raw)
        val segments = root.optJSONArray(0)
        val sb = StringBuilder()
        if (segments != null) for (i in 0 until segments.length()) {
            val seg = segments.optJSONArray(i) ?: continue
            if (!seg.isNull(0)) sb.append(seg.optString(0))
        }
        return sb.toString() to root.optString(2).ifBlank { null }
    }

    /**
     * This body as text, reading at most [MAX_BODY_BYTES]: a huge or endless answer fails with
     * [IOException], which [translate] already turns into "original lyrics only".
     */
    private fun ResponseBody?.readCapped(): String {
        val body = this ?: throw IOException("Translate answer had no body")
        val charset = body.contentType()?.charset(Charsets.UTF_8) ?: Charsets.UTF_8
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        body.byteStream().use { input ->
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                if (out.size() + read > MAX_BODY_BYTES) throw IOException("Translate answer too large")
                out.write(buffer, 0, read)
            }
        }
        return out.toString(charset.name())
    }
}
