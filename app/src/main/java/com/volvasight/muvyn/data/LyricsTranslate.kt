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

    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .build()

    /** Per song (lines + target language) for this run of the app, so reopening lyrics never re-asks. */
    private val cache = ConcurrentHashMap<String, List<String>>()

    /** The phone's language as a modern ISO code ("id" for Indonesian, never the legacy "in"). */
    fun deviceLanguage(): String {
        val tag = Locale.getDefault().toLanguageTag() // e.g. "id-ID", "en-US", "zh-Hant-TW"
        val lang = tag.substringBefore('-').lowercase()
        return when {
            lang.isBlank() || lang == "und" -> "en"
            lang == "in" -> "id"
            lang == "zh" && (tag.contains("Hant") || tag.endsWith("-TW") || tag.endsWith("-HK")) -> "zh-TW"
            lang == "zh" -> "zh-CN"
            else -> lang
        }
    }

    /** Google expects "id" (not the legacy Java "in"), and region only for Chinese/Portuguese. */
    internal fun normalizeTarget(code: String): String {
        val lower = code.trim().replace('_', '-').lowercase()
        return when {
            lower.isBlank() -> "en"
            lower == "in" || lower.startsWith("in-") -> "id"
            lower == "iw" || lower.startsWith("iw-") -> "he"
            lower == "zh-tw" || lower == "zh-hant" || lower == "zh-hk" -> "zh-TW"
            lower.startsWith("zh") -> "zh-CN"
            lower == "pt-pt" -> "pt-PT"
            else -> lower.substringBefore('-')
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
            return parseGtx(response.body?.string().orEmpty())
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
}
