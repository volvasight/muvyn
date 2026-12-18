package com.volvasight.muvyn.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.text.Normalizer
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.roundToInt

/** What one line of a chord sheet is: a section label ("Intro", "Reff"), a lyric line carrying chords, plain text, or a gap. */
enum class ChordLineKind { SECTION, LYRIC, PLAIN, BLANK }

/**
 * A piece of a line: [chord] is the chord that starts over [text] (null for text with no chord over it). The texts of
 * a line join back into the lyric line, so a chord change in the middle of a word keeps the word whole. [ownRow]
 * marks a chord with no lyric under it — an intro, interlude or outro chord — which is drawn on a row of its own
 * before or after the line instead of standing over its first word and pushing the words sideways.
 */
data class ChordSegment(val chord: String?, val text: String, val ownRow: Boolean = false)

/** One line of a sheet. A BLANK line has no segments; a SECTION line's first segment is its label. */
data class ChordLine(val kind: ChordLineKind, val segments: List<ChordSegment>)

/** A whole sheet as one site gave it: [sourceName] and [sourceUrl] for credit, [tonality] (the original key) when the site names it. */
data class ChordSheet(val sourceName: String, val sourceUrl: String, val tonality: String?, val lines: List<ChordLine>)

// A chord as sheets write it: root, accidental, suffix (m, maj7, sus4, add9, 7b5, (maj7)…), an optional /9, and an
// optional slash bass. The suffix is a run of small pieces, so an ordinary word ("Aku", "Dan", "Cinta") never matches:
// after the root letter every piece must be a known suffix piece, and a word's letters are not.
internal val CHORD = Regex(
    """^([A-G])([#b]?)((?:(?i:maj|min|dim|aug|sus|add)|m|M(?=\d)|ø|°|\+|-|[0-9]{1,2}|[b#](?:5|9|11|13)|\((?:[b#]?\d{1,2}|(?i:maj|min)\d{1,2})\))*)(/9)?(?:/([A-G])([#b]?))?$"""
)
internal val NOTE_VALUE = mapOf('C' to 0, 'D' to 2, 'E' to 4, 'F' to 5, 'G' to 7, 'A' to 9, 'B' to 11)
internal val SHARP_NAMES = listOf("C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B")

/**
 * [chord] moved by [semitones] (any count, wrapped to an octave): root and slash bass move, the suffix stays as
 * written, and names are spelled with sharps. Anything that is not a chord ("N.C.", a word) comes back unchanged.
 */
fun transposeChord(chord: String, semitones: Int): String {
    val m = CHORD.matchEntire(chord.trim()) ?: return chord
    val shift = ((semitones % 12) + 12) % 12
    fun moved(root: String, accidental: String): String {
        val value = NOTE_VALUE.getValue(root[0]) + when (accidental) { "#" -> 1; "b" -> -1; else -> 0 }
        return SHARP_NAMES[((value + shift) % 12 + 12) % 12]
    }
    val bass = if (m.groupValues[5].isEmpty()) "" else "/" + moved(m.groupValues[5], m.groupValues[6])
    return moved(m.groupValues[1], m.groupValues[2]) + m.groupValues[3] + m.groupValues[4] + bass
}

/**
 * A chord-only chord waiting before a lyric line. [fromSection] says it belongs to a section — an intro or
 * interlude progression, drawn on its own row — rather than to the line under it, over whose words it is spread.
 */
private class PendingChord(val chord: String, val fromSection: Boolean)

/** A sheet lyric line ready to align: the chord-only chords waiting before it, its own segments, its matching tokens. */
private class SheetLineForMapping(
    val openers: List<PendingChord>,
    val segments: List<ChordSegment>,
    val tokens: List<String>,
)

/** A synced lyric line that carries text: where it sits in the caller's list, its raw text, its matching tokens. */
private class SyncedLineForMapping(val index: Int, val text: String, val tokens: List<String>)

private const val MIN_MAPPING_SIMILARITY = 0.5
private const val MAPPING_SKIP_PENALTY = 0.05

// A sheet is already capped at 600 lines by the parsers; the synced side is capped the same way for the alignment
// table (600 x 600 cells at most), and lines past the cap can still inherit a repeated line's chords below.
private const val MAX_MAPPING_LINES = 600

private val REPEAT_MARKER = Regex("""(?:x\d+|\d+x)""")
private val MAPPING_WORD = Regex("""[\p{L}\p{N}]+""")

/**
 * A line's matching tokens: lower-case, accents and punctuation off, spaces collapsed — the [wordsOf] reading — with
 * repeat marks ("(2x)") dropped, so a sheet line and its synced twin compare by their words alone.
 */
private fun mappingTokens(text: String): List<String> = wordsOf(text).filterNot { REPEAT_MARKER.matches(it) }

/**
 * How alike two lines' tokens are, as a Dice score over token counts: 1 for the same words, 0 for none in common.
 * A word spelled a letter or two longer from the same start ([sameWord]) counts as the same word, so a sheet's
 * spelling variant does not sink an otherwise identical line.
 */
private fun lyricLineSimilarity(a: List<String>, b: List<String>): Double {
    if (a.isEmpty() || b.isEmpty()) return 0.0
    if (a == b) return 1.0
    val remaining = b.toMutableList()
    val unmatched = mutableListOf<String>()
    var shared = 0
    for (token in a) {
        if (remaining.remove(token)) shared++ else unmatched += token
    }
    for (token in unmatched) {
        val at = remaining.indexOfFirst { sameWord(token, it) }
        if (at >= 0) {
            remaining.removeAt(at)
            shared++
        }
    }
    return 2.0 * shared / (a.size + b.size)
}

/**
 * One sheet line's chords laid over the synced [lyric] text: each chord's offset in the sheet text is carried to the
 * proportionally same word of the synced text (the first word stays first, the last stays last, and a chord inside a
 * word keeps its place inside the word), so the segment texts join back into [lyric] exactly. A line with no chords
 * gives no segments at all.
 */
private fun segmentsOverLyric(segments: List<ChordSegment>, lyric: String): List<ChordSegment> {
    val chords = mutableListOf<Pair<String, Int>>()
    var offset = 0
    for (segment in segments) {
        segment.chord?.let { chords += it to offset }
        offset += segment.text.length
    }
    if (chords.isEmpty()) return emptyList()
    val sheetWords = MAPPING_WORD.findAll(segments.joinToString("") { it.text }).toList()
    val lyricWords = MAPPING_WORD.findAll(lyric).toList()
    var previous = 0
    val placed = chords.map { (chord, at) ->
        val target = when {
            sheetWords.isEmpty() || lyricWords.isEmpty() -> 0
            // a chord at or past the sheet lyric's last word stands after the synced line
            at >= sheetWords.last().range.last + 1 -> lyric.length
            else -> {
                // the word the chord stands in, or the next word when it stands in the gap before one
                val wordIndex = sheetWords.indexOfFirst { at < it.range.last + 1 }
                val word = sheetWords[wordIndex]
                val lyricIndex = if (sheetWords.size == 1) 0
                else (wordIndex.toDouble() * (lyricWords.size - 1) / (sheetWords.size - 1)).roundToInt()
                val lyricWord = lyricWords[lyricIndex]
                if (at <= word.range.first) {
                    lyricWord.range.first
                } else {
                    val within = (at - word.range.first).toDouble() / (word.range.last + 1 - word.range.first)
                    lyricWord.range.first + (within * (lyricWord.range.last + 1 - lyricWord.range.first)).roundToInt()
                }
            }
        }.coerceIn(previous, lyric.length)
        previous = target
        chord to target
    }
    // Chords that all landed on the same spot carry no trustworthy word position — a sheet that writes its
    // chords in a row over the line, or bunched at its start, says only which chords the line takes. Spread
    // such a bunch evenly over the words from there to the line's end (the first stays where it was, the rest
    // follow across the remaining words, more than one to a word when there are more chords than words)
    // rather than piling them all over the first word. A bunch past the last word is an outro: it stays.
    val spread = placed.toMutableList()
    var groupStart = 0
    while (groupStart < spread.size) {
        var groupEnd = groupStart + 1
        while (groupEnd < spread.size && spread[groupEnd].second == spread[groupStart].second) groupEnd++
        val at = spread[groupStart].second
        if (groupEnd - groupStart > 1 && at < lyric.length && lyricWords.isNotEmpty()) {
            val firstWord = lyricWords.indexOfFirst { at < it.range.last + 1 }.takeIf { it >= 0 }
                ?: lyricWords.lastIndex
            val wordsLeft = lyricWords.size - firstWord
            for (k in groupStart until groupEnd) {
                val word = lyricWords[firstWord + (k - groupStart) * wordsLeft / (groupEnd - groupStart)]
                spread[k] = spread[k].first to maxOf(at, word.range.first)
            }
        }
        groupStart = groupEnd
    }
    val out = mutableListOf<ChordSegment>()
    if (spread.first().second > 0) out += ChordSegment(null, lyric.substring(0, spread.first().second))
    spread.forEachIndexed { i, (chord, start) ->
        val end = spread.getOrNull(i + 1)?.second ?: lyric.length
        out += ChordSegment(chord, if (end > start) lyric.substring(start, end) else "")
    }
    return out
}

/**
 * [openers] (chord-only chords waiting before a line) with the line's [own] segments, the line's text kept whole.
 * Section chords — an intro or interlude progression — keep a row of their own in front of the line. A plain
 * chord row over a line that carries no chords of its own belongs to that line: its chords are spread evenly
 * over the line's words, since the row itself gave no word for each to stand on. A chord row before a line that
 * already carries chords is a progression played before it, so it keeps its own row too.
 */
private fun withOpeners(openers: List<PendingChord>, own: List<ChordSegment>, lyric: String): List<ChordSegment> {
    if (openers.isEmpty()) return own
    val section = openers.filter { it.fromSection }.map { ChordSegment(it.chord, "", ownRow = true) }
    val row = openers.filterNot { it.fromSection }
    return when {
        own.isEmpty() && row.isNotEmpty() ->
            section + segmentsOverLyric(row.map { ChordSegment(it.chord, "") }, lyric)
        own.isEmpty() -> section + ChordSegment(null, lyric)
        else -> section + row.map { ChordSegment(it.chord, "", ownRow = true) } + own
    }
}

/**
 * [sheet]'s chords laid over the synced lyric lines: one entry per line of [lyricLines], in order, each the segments
 * to draw over that line — empty when the line takes no chords, otherwise segment texts joining back into the line
 * itself, led by any chord-only segments (text "") that stood before it on the sheet. Section labels are not shown;
 * a section's or a chord-only line's chords open the next matched line, and chords left over at the sheet's tail
 * close the last matched line instead. A synced line the sheet never reaches still takes the chords of a matched
 * line with the same normalized text, since a sheet often writes a refrain once where the recording repeats it —
 * but not that line's opening chords, which belong to where the sheet put them.
 *
 * Matching is a monotone alignment of the sheet's lyric lines against the synced lines that carry text, so a repeated
 * refrain pairs up in order and never jumps: a pair may match only at a token Dice similarity of at least 0.5 (see
 * [lyricLineSimilarity]), skipping a line on either side costs a small penalty, and a match is worth more than its
 * similarity alone so more matched lines beat fewer perfect ones. A sheet lyric line without chords still matches
 * and counts, it just contributes no segments. The mapping is refused (null) rather than pasted on trust when too
 * little of the song matched: at least 30% of the synced text lines must match directly, or three lines, whichever
 * asks for fewer — so a short song is not held to three lines, and a long one still needs three before any chord
 * is shown. Inherited refrain lines do not count towards that bar.
 */
fun mapChordsToLyricLines(sheet: ChordSheet, lyricLines: List<String>): List<List<ChordSegment>>? {
    val sheetLines = mutableListOf<SheetLineForMapping>()
    var pending = mutableListOf<PendingChord>()
    // between a section label and the next lyric line, chord rows are that section's progression (an intro or
    // interlude), not chords over the line that follows; a chord row elsewhere belongs to the line under it
    var inSectionGap = false
    for (line in sheet.lines.take(MAX_MAPPING_LINES)) {
        when (line.kind) {
            ChordLineKind.BLANK -> Unit
            // a section contributes only its chords; its label is never drawn over the lyrics
            ChordLineKind.SECTION -> {
                inSectionGap = true
                line.segments.mapNotNull { it.chord }.forEach { pending += PendingChord(it, fromSection = true) }
            }
            ChordLineKind.LYRIC, ChordLineKind.PLAIN -> {
                val tokens = mappingTokens(line.segments.joinToString("") { it.text })
                if (tokens.isEmpty()) {
                    // a row of chords with no lyric under it waits for the next matched line
                    line.segments.mapNotNull { it.chord }
                        .forEach { pending += PendingChord(it, fromSection = inSectionGap) }
                } else {
                    sheetLines += SheetLineForMapping(pending.toList(), line.segments, tokens)
                    pending = mutableListOf()
                    inSectionGap = false
                }
            }
        }
    }
    val trailing = pending.toList()
    val synced = lyricLines.mapIndexedNotNull { index, text ->
        mappingTokens(text).takeIf { it.isNotEmpty() }?.let { SyncedLineForMapping(index, text, it) }
    }
    if (sheetLines.isEmpty() || synced.isEmpty()) return null
    val syncedForAlignment = synced.take(MAX_MAPPING_LINES)

    // The alignment table: scores[i][j] is the best total for the first i sheet lines against the first j synced
    // lines, choices[i][j] how it was reached (0 skip a sheet line, 1 skip a synced line, 2 match the pair). Ties
    // keep the earlier pairing — a refrain written once matches its first singing, not a later one.
    val n = sheetLines.size
    val m = syncedForAlignment.size
    val width = m + 1
    val scores = DoubleArray((n + 1) * width)
    val choices = ByteArray((n + 1) * width)
    for (i in 1..n) {
        scores[i * width] = -MAPPING_SKIP_PENALTY * i
        choices[i * width] = 0
    }
    for (j in 1..m) {
        scores[j] = -MAPPING_SKIP_PENALTY * j
        choices[j] = 1
    }
    for (i in 1..n) {
        for (j in 1..m) {
            var best = scores[(i - 1) * width + j] - MAPPING_SKIP_PENALTY
            var choice: Byte = 0
            val skipSynced = scores[i * width + j - 1] - MAPPING_SKIP_PENALTY
            if (skipSynced > best + 1e-9) {
                best = skipSynced
                choice = 1
            }
            val similarity = lyricLineSimilarity(sheetLines[i - 1].tokens, syncedForAlignment[j - 1].tokens)
            if (similarity >= MIN_MAPPING_SIMILARITY) {
                // a hair extra for a line carrying chords, so a plain twin written first does not steal the match
                val chordBonus = if (sheetLines[i - 1].segments.any { it.chord != null }) 0.01 else 0.0
                val matched = scores[(i - 1) * width + j - 1] + 1.0 + similarity + chordBonus
                if (matched > best + 1e-9) {
                    best = matched
                    choice = 2
                }
            }
            scores[i * width + j] = best
            choices[i * width + j] = choice
        }
    }
    val matchedSyncedBySheet = mutableMapOf<Int, SyncedLineForMapping>()
    val matchedSheetBySynced = mutableMapOf<Int, SheetLineForMapping>()
    var i = n
    var j = m
    while (i > 0 || j > 0) {
        when {
            i > 0 && j > 0 && choices[i * width + j].toInt() == 2 -> {
                matchedSyncedBySheet[i - 1] = syncedForAlignment[j - 1]
                matchedSheetBySynced[syncedForAlignment[j - 1].index] = sheetLines[i - 1]
                i--
                j--
            }
            j > 0 && (i == 0 || choices[i * width + j].toInt() == 1) -> j--
            else -> i--
        }
    }
    // 30% of the synced text lines rounded up, or three lines, whichever asks for fewer (and never none)
    val needed = minOf(3, (synced.size * 3 + 9) / 10).coerceAtLeast(1)
    if (matchedSyncedBySheet.size < needed) return null

    val result = MutableList<List<ChordSegment>>(lyricLines.size) { emptyList() }
    // Opening chords of a sheet line the alignment skipped are not lost: they wait for the next matched line,
    // and whatever is still waiting at the end, with the sheet's trailing chords, closes the last matched line.
    var carried = mutableListOf<PendingChord>()
    var lastMatched: Int? = null
    sheetLines.forEachIndexed { sheetIndex, entry ->
        val target = matchedSyncedBySheet[sheetIndex]
        if (target == null) {
            carried += entry.openers
        } else {
            result[target.index] =
                withOpeners(carried + entry.openers, segmentsOverLyric(entry.segments, target.text), target.text)
            carried = mutableListOf()
            lastMatched = target.index
        }
    }
    // whatever is left over is an outro progression: it closes the last matched line on a row of its own
    val closing = (carried + trailing).map { ChordSegment(it.chord, "", ownRow = true) }
    if (closing.isNotEmpty()) {
        lastMatched?.let { index ->
            val current = result[index]
            result[index] =
                if (current.isEmpty()) listOf(ChordSegment(null, lyricLines[index])) + closing else current + closing
        }
    }

    // A refrain the sheet wrote once: an unmatched line whose normalized text is a matched line's takes that line's
    // own chords (the nearest earlier singing's, else the first later one), re-laid over its own raw text.
    val donorsByText = mutableMapOf<String, MutableList<Pair<Int, SheetLineForMapping>>>()
    for (line in syncedForAlignment) {
        matchedSheetBySynced[line.index]?.let { entry ->
            donorsByText.getOrPut(line.tokens.joinToString(" ")) { mutableListOf() } += line.index to entry
        }
    }
    for (line in synced) {
        if (line.index in matchedSheetBySynced) continue
        val donors = donorsByText[line.tokens.joinToString(" ")] ?: continue
        val donor = donors.filter { it.first < line.index }.maxByOrNull { it.first }
            ?: donors.minByOrNull { it.first }
            ?: continue
        result[line.index] = segmentsOverLyric(donor.second.segments, line.text)
    }
    return result
}

/** [token] with the punctuation sheets hang on it taken off: "(Am)," is "Am". "N.C." keeps its dots. */
private fun bareToken(token: String): String {
    val trimmed = token.trim()
    if (trimmed.equals("N.C.", true) || trimmed.equals("N.C", true)) return "N.C."
    return trimmed.trim('(', ')', '[', ']', '|').trimEnd(',', '.', ';', ':', '!', '?')
}

/** Whether [token] is a chord as written on a sheet ("Fmaj7", "C/E", "N.C."), not an ordinary word. */
internal fun isChordToken(token: String): Boolean {
    val bare = bareToken(token)
    return bare.equals("N.C.", true) || bare.equals("NC", true) || CHORD.matches(bare)
}

private val BRACKETED = Regex("""[(\[][^)\]]*[)\]]""")
private val BARE_PACKAGING = Regex(
    """\b(official\s+(music\s+)?(video|audio|lyric\s*video)|lyrics?\s+video|music\s+video|official\s+audio)\b""", RegexOption.IGNORE_CASE
)
private val TRAILING_FEAT = Regex("""\s+(feat|ft|featuring)\.?\s+.*$""", RegexOption.IGNORE_CASE)

/**
 * The title a chord site has filed the song under: the lyrics cleaning ([titleForLyrics]) plus every bracketed extra
 * taken off, "(Live)" and "(Remix)" included — a chord sheet serves every recording of the song, and the bracketed
 * words would only keep the right sheet from matching.
 */
internal fun cleanChordTitle(title: String, artist: String = ""): String {
    val cleaned = titleForLyrics(title, artist)
        .replace(BRACKETED, " ")
        .replace(BARE_PACKAGING, " ")
        .replace(TRAILING_FEAT, " ")
        .replace(Regex("""\s+"""), " ")
        .trim().trimEnd(',', '-', '–', '—', '|').trim().trim('"', '\'', '“', '”')
    return cleaned.ifBlank { titleForLyrics(title, artist) }.ifBlank { title.trim() }
}

/** The artist without channel labels or a trailing credit: "Nella Kharisma Official" and "A feat. B" lose their tails. */
internal fun cleanChordArtist(artist: String): String =
    artistForLyrics(artist).replace(TRAILING_FEAT, " ").replace(Regex("""\s+"""), " ").trim().trimEnd(',', '-').trim()

/**
 * One chord site the listener can pick, in the order the automatic rotation asks them: Ultimate Guitar first,
 * then the Indonesian sheets — Chords.web.id, ChordIndonesia, Chords.id and KompilasiChord — where local songs
 * the first site misses usually live, then GuitarTuna and ChordYes as the wider net, and Chordtela last.
 * [displayName] is the credit a sheet from the site carries; the enum name is what Settings keeps.
 */
enum class ChordProvider(val displayName: String) {
    ULTIMATE_GUITAR("Ultimate Guitar"),
    CHORDS_WEB_ID("Chords.web.id"),
    CHORD_INDONESIA("ChordIndonesia"),
    CHORDS_ID("Chords.id"),
    KOMPILASI_CHORD("KompilasiChord"),
    GUITAR_TUNA("GuitarTuna"),
    CHORD_YES("ChordYes"),
    CHORDTELA("Chordtela"),
}

/**
 * Chords for a song from the open web, no account and no key, rotating through the sites in [ChordProvider]
 * order until one gives a sheet that is surely this song — or asking only the one site the listener picked.
 * A sheet counts only when its address (or, for a directly guessed address or a feed entry, its title) names
 * this title and artist; no sheet is better than another song's chords, so every failure — offline, refused,
 * a page that changed shape — is a quiet move to the next site. Each site gets a few seconds at most, so the
 * whole rotation cannot hold the sheet up for long. Found sheets are kept for this run of the app, per pick;
 * a miss is not kept, so asking again later asks the sites again.
 */
class ChordSource(private val client: OkHttpClient) {
    // one request may not hold the sheet up for long; the sites answer in a second or two when they answer at all
    private val http = client.newBuilder()
        .callTimeout(12, TimeUnit.SECONDS).connectTimeout(10, TimeUnit.SECONDS).readTimeout(10, TimeUnit.SECONDS)
        .build()
    private val known = ConcurrentHashMap<String, ChordSheet>()

    /**
     * The sheet for [title] by [artist], or null when no site has one that is surely this song. A null
     * [provider] is the automatic rotation; a picked provider is asked alone, so its miss is the answer.
     */
    suspend fun find(title: String, artist: String, provider: ChordProvider? = null): ChordSheet? {
        var cleanTitle = cleanChordTitle(title, artist)
        var cleanArtist = cleanChordArtist(artist)
        // "Artist - Song" with no artist given: the title itself names both (unless the tail names a version)
        if (cleanArtist.isBlank()) artistInTitle(title, artist)?.let { (song, by) ->
            if (song.lowercase() !in VERSION_TAIL) {
                cleanTitle = cleanChordTitle(song)
                cleanArtist = cleanChordArtist(by)
            }
        }
        if (cleanTitle.isBlank()) return null
        val key = (provider?.name ?: "auto") + "|" + cleanTitle.lowercase() + "|" + cleanArtist.lowercase()
        if (known.containsKey(key)) return known[key]
        val found = withContext(Dispatchers.IO) {
            // the rotation is the enum's order; a pick asks that one site alone
            var sheet: ChordSheet? = null
            for (site in provider?.let(::listOf) ?: ChordProvider.entries) {
                sheet = when (site) {
                    ChordProvider.ULTIMATE_GUITAR -> ultimateGuitar(cleanTitle, cleanArtist, deadline(8))
                    ChordProvider.CHORDS_WEB_ID -> chordsWebId(cleanTitle, cleanArtist, deadline(5))
                    ChordProvider.CHORD_INDONESIA -> chordIndonesia(cleanTitle, cleanArtist, deadline(5))
                    ChordProvider.CHORDS_ID -> chordsId(cleanTitle, cleanArtist, deadline(5))
                    ChordProvider.KOMPILASI_CHORD -> kompilasiChord(cleanTitle, cleanArtist, deadline(5))
                    ChordProvider.GUITAR_TUNA -> guitarTuna(cleanTitle, cleanArtist, deadline(6))
                    ChordProvider.CHORD_YES -> chordYes(cleanTitle, cleanArtist, deadline(5))
                    ChordProvider.CHORDTELA -> chordtela(cleanTitle, cleanArtist, deadline(5))
                }
                if (sheet != null) break
            }
            sheet
        }
        if (found != null) known[key] = found
        return found
    }

    /** When a site's turn ends: [seconds] from now, in the same clock [get] checks. */
    private fun deadline(seconds: Long): Long = System.nanoTime() + seconds * 1_000_000_000L

    /** Ultimate Guitar: search by title and artist, then read the best-matching chord sheet's page. */
    private fun ultimateGuitar(title: String, artist: String, until: Long): ChordSheet? {
        val search = "https://www.ultimate-guitar.com/search.php".toHttpUrl().newBuilder()
            .addQueryParameter("search_type", "title")
            .addQueryParameter("value", chordSearchQuery(title, artist))
            .build().toString()
        val html = get(search, MOBILE_UA, until) ?: return null
        // a candidate whose page fails or holds no chords falls through to the next matching one
        for (url in ugCandidates(html, title, artist).take(3)) {
            val page = get(url, MOBILE_UA, until) ?: continue
            parseUgTabPage(page, url)?.let { return it }
        }
        return null
    }

    /**
     * Chords.web.id: its search takes a slug, and its sheet pages live at /chord/<artist>-<title> with the chords
     * written into the lyric lines (an easy version first, the original after its marker — see [sheetFromText]).
     */
    private fun chordsWebId(title: String, artist: String, until: Long): ChordSheet? {
        val slug = slugOf("$artist $title")
        if (slug.isEmpty()) return null
        val html = get("https://chords.web.id/search/$slug", BROWSER_UA, until) ?: return null
        for (url in chordsWebIdCandidates(html, title, artist).take(2)) {
            val page = get(url, BROWSER_UA, until) ?: continue
            parseChordsWebIdPage(page, url)?.let { return it }
        }
        return null
    }

    /**
     * ChordIndonesia: no search round-trip, the sheet's address is guessed from the artist and title
     * (chord-<artist>-<title> and its variants). A guessed address can land on a home or search page with a 200,
     * so the page's own title must name this song before its sheet is read.
     */
    private fun chordIndonesia(title: String, artist: String, until: Long): ChordSheet? {
        for (url in chordIndonesiaUrls(title, artist)) {
            val page = get(url, BROWSER_UA, until) ?: continue
            parseChordIndonesiaPage(page, url, title, artist)?.let { return it }
        }
        return null
    }

    /** Chords.id: search by title and artist, then read the matching /<artist>-<title>/<id> sheet. */
    private fun chordsId(title: String, artist: String, until: Long): ChordSheet? {
        val search = "https://www.chords.id/search".toHttpUrl().newBuilder()
            .addQueryParameter("q", chordSearchQuery(title, artist))
            .build().toString()
        val html = get(search, BROWSER_UA, until) ?: return null
        for (url in chordsIdCandidates(html, title, artist).take(2)) {
            val page = get(url, BROWSER_UA, until) ?: continue
            parseChordsIdPage(page, url)?.let { return it }
        }
        return null
    }


    /**
     * KompilasiChord, a Blogger site of Indonesian chord sheets: its posts feed answers a search with the
     * articles themselves, sheet included, so one request is the whole lookup. An entry counts only when its
     * title names this song strictly (see [kompilasiTitleMatches]).
     */
    private fun kompilasiChord(title: String, artist: String, until: Long): ChordSheet? {
        val feed = "https://www.kompilasichord.com/feeds/posts/default".toHttpUrl().newBuilder()
            .addQueryParameter("q", listOf(artist, chordSearchQuery(title, "")).filter { it.isNotBlank() }.joinToString(" "))
            .addQueryParameter("alt", "json")
            .addQueryParameter("max-results", "5")
            .build().toString()
        val json = get(feed, BROWSER_UA, until) ?: return null
        return parseKompilasiChordFeed(json, title, artist)
    }

    /**
     * GuitarTuna: its own search API (the one its chords pages use, no account) names the song, then the
     * sheet page is read. It sits after the Indonesian sites — its sheets are simplified — and before
     * ChordYes and Chordtela, as the international net for songs the first site missed.
     */
    private fun guitarTuna(title: String, artist: String, until: Long): ChordSheet? {
        val search = "https://gtweb-api-prod.guitartuna.com/songs/search".toHttpUrl().newBuilder()
            .addQueryParameter("query", chordSearchQuery(title, artist))
            .addQueryParameter("limit", "10")
            .addQueryParameter("trim_transcription", "false")
            .build().toString()
        val json = get(search, BROWSER_UA, until, mapOf("X-Application-Name" to "ChordsLibrarySite")) ?: return null
        for (url in guitarTunaCandidates(json, title, artist).take(2)) {
            val page = get(url, BROWSER_UA, until) ?: continue
            parseGuitarTunaPage(page, url, title, artist)?.let { return it }
        }
        return null
    }

    /**
     * ChordYes: search by title and artist, then read the matching /chord/<artist>-<title> sheet, whose chords
     * are marked inline in its original-chord block. It sits near the end as the wide net for songs the
     * Indonesian sites and GuitarTuna missed.
     */
    private fun chordYes(title: String, artist: String, until: Long): ChordSheet? {
        val search = "https://chordyes.com/search".toHttpUrl().newBuilder()
            .addQueryParameter("q", chordSearchQuery(title, artist))
            .build().toString()
        val html = get(search, BROWSER_UA, until) ?: return null
        for (url in chordYesCandidates(html, title, artist).take(2)) {
            val page = get(url, BROWSER_UA, until) ?: continue
            parseChordYesPage(page, url)?.let { return it }
        }
        return null
    }

    /**
     * Chordtela, a WordPress site of Indonesian chord sheets: its own search, then the first article whose address
     * names this song. It refuses some networks outright; that is a quiet null like any other failure here.
     */
    private fun chordtela(title: String, artist: String, until: Long): ChordSheet? {
        val search = "https://www.chordtela.com/".toHttpUrl().newBuilder()
            .addQueryParameter("s", chordSearchQuery(title, artist))
            .build().toString()
        val html = get(search, BROWSER_UA, until) ?: return null
        for (url in chordtelaCandidates(html, title, artist).take(3)) {
            val page = get(url, BROWSER_UA, until) ?: continue
            val text = chordtelaText(page)
            val lines = trimSheet(parseChordsOverWords(text))
            // a page with hardly a chord on it is not a sheet, whatever its address promised
            if (lines.sumOf { line -> line.segments.count { it.chord != null } } < 4) continue
            val tonality = Regex("""(?i)\b(?:nada\s+dasar|original\s+key|key)\s*[:\-]?\s*([A-G][#b]?m?)\b""")
                .find(text)?.groupValues?.get(1)
            return ChordSheet("Chordtela", url, tonality, lines)
        }
        return null
    }

    /**
     * One page as text, capped like every other page read; null on any refusal, error or timeout. [until] is the
     * site's deadline: a request that cannot finish inside it is not started, and one in flight is cut at it, so
     * one slow site cannot eat the next site's turn.
     */
    private fun get(url: String, userAgent: String, until: Long, headers: Map<String, String> = emptyMap()): String? {
        val leftMs = (until - System.nanoTime()) / 1_000_000
        if (leftMs < 300) return null
        return try {
        val callClient = if (leftMs >= 12_000) http
            else http.newBuilder().callTimeout(leftMs, TimeUnit.MILLISECONDS).build()
        callClient.newCall(
            Request.Builder().url(url)
                .header("User-Agent", userAgent)
                .header("Accept", "text/html,application/xhtml+xml,application/json")
                .apply { headers.forEach { (name, value) -> header(name, value) } }
                .build()
        ).execute().use { if (!it.isSuccessful) null else it.body!!.stringCapped(HttpCaps.PAGE_BYTES, "a chords page") }
    } catch (e: CancellationException) {
        throw e
        } catch (_: Exception) {
            null
        }
    }

    private companion object {
        // Ultimate Guitar answers its phone layout to a phone; Chordtela gets an ordinary browser
        const val MOBILE_UA =
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"
        const val BROWSER_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"
    }
}

private val VERSION_TAIL = setOf("live", "remix", "acoustic", "unplugged", "instrumental", "karaoke", "cover", "version", "edit", "demo")

/** Lower-case words with accents off: "Dewa 19" is [dewa, 19], "Don't" is [don, t]. */
private fun wordsOf(value: String): List<String> =
    Normalizer.normalize(value, Normalizer.Form.NFD).replace(Regex("""\p{Mn}+"""), "")
        .lowercase().split(Regex("""[^\p{L}\p{N}]+""")).filter { it.isNotEmpty() }

private val STOP_WORDS = setOf("the", "a", "an")

/** The words that name a song or artist, without the little words one site keeps and another drops. */
private fun nameWords(value: String): List<String> = wordsOf(value).filter { it !in STOP_WORDS }.ifEmpty { wordsOf(value) }

/** The same word, or one spelled a letter or two longer from the same start ("kharisma" for "kharismaa"). */
private fun sameWord(a: String, b: String) =
    a == b || (minOf(a.length, b.length) >= 4 && abs(a.length - b.length) <= 2 && (a.startsWith(b) || b.startsWith(a)))

/**
 * Whether a slug's title words are this title: most of the title's words are in the slug, and most of the slug's
 * words are the title's — so "Satru" takes neither "satru-2" nor "cinta-terlarang" for "Cinta".
 */
private val ROMAN_PARTS = mapOf("i" to "1", "ii" to "2", "iii" to "3", "iv" to "4", "v" to "5", "vi" to "6")

/** Title words with part markers spelled one way: "Pt. II" and "Part 2" are the same words. */
private fun partWords(words: List<String>): List<String> = words.mapIndexed { i, w ->
    when {
        w == "pt" -> "part"
        i > 0 && (words[i - 1] == "pt" || words[i - 1] == "part") -> ROMAN_PARTS[w] ?: w
        else -> w
    }
}

/** The numbers that follow a part marker, and every other number, kept apart. */
private fun partNumbers(words: List<String>): Pair<List<String>, List<String>> {
    val parts = mutableListOf<String>(); val other = mutableListOf<String>()
    words.forEachIndexed { i, w ->
        if (w.all { it.isDigit() }) (if (i > 0 && words[i - 1] == "part") parts else other) += w
    }
    return parts to other
}

private fun titleMatches(slugWords: List<String>, title: String): Boolean {
    val wanted = partWords(nameWords(title))
    val slug = partWords(slugWords.filter { it !in STOP_WORDS }.ifEmpty { slugWords })
    if (wanted.isEmpty() || slug.isEmpty()) return false
    // numbers name the song ("Satru 2" is not "Satru"), so they must agree exactly — except a part
    // number: a combined "Pt. 1 … / Pt. 2 …" recording takes the Part 2 sheet (its lyrics are in
    // there), while a lone Part 1 never takes Part 2, and a plain title never takes a part sheet
    val (wantedParts, wantedOther) = partNumbers(wanted)
    val (slugParts, slugOther) = partNumbers(slug)
    if (wantedOther != slugOther) return false
    if (slugParts.isEmpty() != wantedParts.isEmpty()) return false
    if (!wantedParts.containsAll(slugParts)) return false
    if (wanted.joinToString("") == slug.joinToString("")) return true
    val wantedHit = wanted.count { w -> slug.any { sameWord(w, it) } }
    val slugHit = slug.count { s -> wanted.any { sameWord(s, it) } }
    return wantedHit * 2 > wanted.size && slugHit * 2 > slug.size
}

/**
 * Whether a slug's artist words name this artist. The artist may be several acts ("AronChupa, Little Sis Nora"):
 * one act matching at least half its words is enough, the title test above carries the rest. An unknown artist
 * matches anything, leaving the title to decide.
 */
private fun artistMatches(slugWords: List<String>, artist: String): Boolean {
    val acts = artist.split(Regex("""\s*(?:,|&|;|/|\s+and\s+|\s+x\s+|\s+with\s+|\s+feat\.?\s+|\s+ft\.?\s+)\s*""", RegexOption.IGNORE_CASE))
        .map(::nameWords).filter { it.isNotEmpty() }
    if (acts.isEmpty()) return true
    val slug = slugWords.filter { it !in STOP_WORDS }.ifEmpty { slugWords }
    return acts.any { act -> act.count { w -> slug.any { sameWord(w, it) } } * 2 >= act.size }
}

/** A slug title's words without a version tail one site adds and another does not: "song-live", "song-ver-2". */
private fun slugTitleWords(slugTitle: String): List<String> {
    val words = slugTitle.split('-').filter { it.isNotEmpty() }.toMutableList()
    while (words.isNotEmpty()) {
        val last = words.last()
        when {
            last in VERSION_TAIL || last == "ver" || last == "version" -> words.removeAt(words.lastIndex)
            last.all { it.isDigit() } && words.size >= 2 && (words[words.lastIndex - 1] == "ver" || words[words.lastIndex - 1] == "version") ->
                repeat(2) { words.removeAt(words.lastIndex) }
            else -> return words
        }
    }
    return words
}

private val UG_TAB = Regex("""^(?:https?://tabs\.ultimate-guitar\.com)?/tab/([^/"'\s<>]+)/([^/"'\s<>]+)$""")
private val UG_CHORDS_SLUG = Regex("""^(.+)-chords-\d+$""")
private val NOT_GUITAR_CHORDS = listOf("-official", "-ukulele", "-bass", "-drums", "-guitar-pro", "-power", "-tabs")

/** Whether an Ultimate Guitar tab address is a guitar chord sheet for this song: "-chords-" sheets only, title and artist both naming it. */
private fun ugUrlMatches(url: String, title: String, artist: String): Boolean {
    val m = UG_TAB.matchEntire(url.substringBefore('?').substringBefore('#')) ?: return false
    val slug = UG_CHORDS_SLUG.matchEntire(m.groupValues[2])?.groupValues?.get(1) ?: return false
    if (NOT_GUITAR_CHORDS.any { it in "-$slug" }) return false
    return titleMatches(slugTitleWords(slug), title) && artistMatches(m.groupValues[1].split('-'), artist)
}

/** The JSON a page carries in its js-store element's data-content attribute, HTML-escaped; every such blob, parsed. */
private fun embeddedJson(html: String): List<JSONObject> =
    Regex("""data-content\s*=\s*(?:"([^"]*)"|'([^']*)')""").findAll(html).mapNotNull { m ->
        val raw = m.groupValues[1].ifEmpty { m.groupValues[2] }
        runCatching { JSONObject(decodeHtmlEntities(raw)) }.getOrNull()
    }.toList()

/** [key]'s text under [o], or null when it is missing, JSON null or blank (org.json spells a JSON null as the word). */
private fun optText(o: JSONObject?, key: String): String? =
    if (o == null || o.isNull(key)) null else o.optString(key).takeIf { it.isNotBlank() && it != "null" }

/** Every object anywhere under [value] that carries a tab_url: a search page's results, wherever they are nested. */
private fun tabResults(value: Any?, depth: Int, out: MutableList<JSONObject>) {
    if (depth > 12 || out.size >= 200) return
    when (value) {
        is JSONObject -> {
            if (optText(value, "tab_url") != null) out += value
            value.keys().forEach { tabResults(value.opt(it), depth + 1, out) }
        }
        is JSONArray -> for (i in 0 until value.length()) tabResults(value.opt(i), depth + 1, out)
    }
}

/**
 * The Ultimate Guitar chord sheets on a search page that are this song, best first. When the page's embedded JSON
 * carries ratings, the best-rated match wins (a rating weighted by how many listeners gave it, so one five-star
 * vote does not beat a thousand near-five ones); otherwise the page's own order stands.
 */
internal fun ugCandidates(html: String, title: String, artist: String): List<String> {
    val results = mutableListOf<JSONObject>()
    embeddedJson(html).forEach { tabResults(it, 0, results) }
    val rated = results.mapNotNull { r ->
        val rawUrl = optText(r, "tab_url") ?: return@mapNotNull null
        val url = if (rawUrl.startsWith("/")) "https://tabs.ultimate-guitar.com$rawUrl" else rawUrl
        val type = optText(r, "type")?.lowercase()
        if (type != null && ("official" in type || "ukulele" in type || "bass" in type || "drum" in type)) return@mapNotNull null
        if (!ugUrlMatches(url, title, artist)) return@mapNotNull null
        val rating = r.optDouble("rating").takeIf { !it.isNaN() } ?: 0.0
        val votes = listOf("votes", "rating_count", "votes_count").firstNotNullOfOrNull { k ->
            r.optInt(k).takeIf { it > 0 }
        } ?: 0
        Triple(url, rating, votes)
    }.distinctBy { it.first }
    if (rated.isNotEmpty()) {
        return if (rated.any { it.second > 0 || it.third > 0 }) {
            rated.sortedByDescending { it.second * ln(1.0 + it.third) + it.third / 1e6 }.map { it.first }
        } else {
            rated.map { it.first }
        }
    }
    return Regex("""href\s*=\s*["']((?:https?://tabs\.ultimate-guitar\.com)?/tab/[^"'\s<>]+)["']""")
        .findAll(html).map { m ->
            val href = m.groupValues[1]
            if (href.startsWith("/")) "https://tabs.ultimate-guitar.com$href" else href
        }
        .filter { ugUrlMatches(it, title, artist) }
        .distinct().toList()
}

/** The first value under [key] anywhere in [value], for pages whose nesting moved. */
private fun findValue(value: Any?, key: String, depth: Int = 0): Any? {
    if (depth > 12) return null
    return when (value) {
        is JSONObject -> if (!value.isNull(key)) value.opt(key)
            else value.keys().asSequence().firstNotNullOfOrNull { findValue(value.opt(it), key, depth + 1) }
        is JSONArray -> (0 until value.length()).firstNotNullOfOrNull { findValue(value.opt(it), key, depth + 1) }
        else -> null
    }
}

/**
 * A tab page read into a sheet: the wiki sheet and the original key out of the page's embedded JSON. Null when the
 * page holds no sheet or the sheet carries no chords (a lyrics-only or moved page).
 */
internal fun parseUgTabPage(html: String, url: String): ChordSheet? {
    for (root in embeddedJson(html)) {
        val data = root.optJSONObject("store")?.optJSONObject("page")?.optJSONObject("data")
        val content = optText(data?.optJSONObject("tab_view")?.optJSONObject("wiki_tab"), "content")
            ?: (findValue(root, "wiki_tab") as? JSONObject)?.let { optText(it, "content") }
            ?: continue
        val tonality = optText(data?.optJSONObject("tab"), "tonality_name")
            ?: (findValue(root, "tonality_name") as? String)?.takeIf { it.isNotBlank() && it != "null" }
        val lines = parseUgSheet(content)
        if (lines.any { line -> line.segments.any { it.chord != null } }) {
            return ChordSheet("Ultimate Guitar", url, tonality, lines)
        }
    }
    return null
}

private val SECTION_WORDS = setOf(
    "intro", "verse", "bait", "chorus", "reff", "refrain", "bridge", "outro", "interlude", "int", "solo", "melodi",
    "musik", "modulasi", "overtune", "coda", "ending", "pre-chorus", "prechorus", "hook", "drop", "breakdown",
    "instrumental", "adlib",
)
private val MAX_SHEET_LINES = 600

/** Blank runs squeezed to one gap, gaps at the ends dropped, and a sheet kept to a sane length. */
private fun finishSheet(lines: List<ChordLine>): List<ChordLine> {
    val out = mutableListOf<ChordLine>()
    for (line in lines) {
        if (line.kind == ChordLineKind.BLANK && (out.isEmpty() || out.last().kind == ChordLineKind.BLANK)) continue
        out += line
        if (out.size >= MAX_SHEET_LINES) break
    }
    while (out.lastOrNull()?.kind == ChordLineKind.BLANK) out.removeAt(out.lastIndex)
    return out
}

/** Plain lines before the first chord or section, and after the last, are the article around the sheet, not the sheet. */
private fun trimSheet(lines: List<ChordLine>): List<ChordLine> {
    fun carries(line: ChordLine) = line.kind == ChordLineKind.SECTION || line.segments.any { it.chord != null }
    val first = lines.indexOfFirst(::carries)
    if (first < 0) return lines
    val last = lines.indexOfLast(::carries)
    return finishSheet(lines.subList(first, last + 1))
}

private val FILLER = Regex("""(?i)^\(?(?:x\d+|\d+x)\)?$""")

/** A line's words with where each starts, the columns a chords-over-words sheet aligns by. */
private fun tokensOf(line: String): List<Pair<Int, String>> =
    Regex("""\S+""").findAll(line).map { it.range.first to it.value }.toList()

/** Whether most of a line's words are chords: a chord line over a lyric, or a row of chords on its own. */
private fun isChordLine(line: String): Boolean {
    val meaningful = tokensOf(line).map { it.second }
        .filter { it !in setOf("|", "||", "-", "–", "—", "/", "*", "•", "...") && !FILLER.matches(it) }
    if (meaningful.isEmpty()) return false
    return meaningful.count(::isChordToken) * 2 > meaningful.size
}

/** A row of chords with no lyric under it: one segment per chord, a space of text between them, a repeat mark kept as text. */
private fun chordOnlySegments(line: String): List<ChordSegment> {
    val tokens = tokensOf(line).map { it.second }.filter { it !in setOf("|", "||", "/", "*", "•") }
    val chords = tokens.filter(::isChordToken)
    val segments = chords.mapIndexed { i, chord ->
        ChordSegment(bareToken(chord), if (i < chords.lastIndex) " " else "")
    }.toMutableList()
    tokens.firstOrNull { FILLER.matches(it) }?.let { segments += ChordSegment(null, " $it") }
    return segments
}

/** An Ultimate Guitar line's [ch]…[/ch] chords: each chord over the text that follows it, up to the next chord. */
private fun ugInlineSegments(line: String): List<ChordSegment> {
    val marks = Regex("""\[ch](.*?)\[/ch]""").findAll(line).toList()
    if (marks.isEmpty()) return listOf(ChordSegment(null, line.trim()))
    val segments = mutableListOf<ChordSegment>()
    val leading = line.substring(0, marks.first().range.first)
    if (leading.isNotEmpty()) segments += ChordSegment(null, leading)
    marks.forEachIndexed { i, mark ->
        val end = marks.getOrNull(i + 1)?.range?.first ?: line.length
        val text = line.substring(mark.range.last + 1, end).replace("[/ch]", "")
        segments += ChordSegment(mark.groupValues[1].trim(), text)
    }
    return segments
}

/** A section label opening a line — "[Intro]", "[Verse 1] …" — and what follows it, or null when the line opens with none. */
private fun bracketSection(line: String): Pair<String, String>? {
    val m = Regex("""^\s*\[([^\]]{1,40})]\s*:?\s*(.*)$""").matchEntire(line) ?: return null
    val label = m.groupValues[1].trim()
    if (label.isEmpty() || label.equals("ch", true) || label.equals("tab", true) || isChordToken(label)) return null
    return label to m.groupValues[2]
}

/** A section line from its label and the rest of the line: chords after the label stay chords, words stay words. */
private fun sectionLine(label: String, rest: String): ChordLine {
    val tail = rest.trim()
    // a tail carrying lyric words as well as chords ("Intro : C E Am F diam..") is read inline, so the words
    // are not dropped as if the tail were a bare chord row
    val inline = if (tail.isEmpty() || "[ch]" in tail) null else inlineChordSegments(tail)
    return when {
        tail.isEmpty() -> ChordLine(ChordLineKind.SECTION, listOf(ChordSegment(null, label)))
        "[ch]" in tail -> ChordLine(ChordLineKind.SECTION, listOf(ChordSegment(null, "$label ")) + ugInlineSegments(tail))
        inline != null -> ChordLine(ChordLineKind.SECTION, listOf(ChordSegment(null, "$label ")) + inline)
        isChordLine(tail) -> ChordLine(ChordLineKind.SECTION, listOf(ChordSegment(null, "$label ")) + chordOnlySegments(tail))
        else -> ChordLine(ChordLineKind.SECTION, listOf(ChordSegment(null, "$label: $tail")))
    }
}

/**
 * A chord row on its own — "[ch]C[/ch]        [ch]F[/ch]" inside a [tab] block, or a plain "C        F" — as each
 * chord with the column it stands in, counted in visible characters (non-breaking spaces are the padding such
 * rows are aligned with). Null when the line carries words of its own: that is a lyric line, not a chord row.
 */
private fun ugChordRow(line: String): List<Pair<String, Int>>? {
    val marks = Regex("""\[ch](.*?)\[/ch]""").findAll(line).toList()
    if (marks.isNotEmpty()) {
        val outside = line.replace(Regex("""\[ch].*?\[/ch]"""), "")
        if (outside.isNotBlank()) return null // words beside the chords: an inline lyric line
        return marks.map { mark ->
            val before = line.substring(0, mark.range.first).replace(Regex("""\[/?ch]"""), "")
            mark.groupValues[1].trim() to before.length
        }
    }
    if (!isChordLine(line)) return null
    val tokens = tokensOf(line.replace('\u00A0', ' '))
    if (tokens.any { !isChordToken(it.second) }) return null // a repeat mark or the like: a progression, not a row over a lyric
    return tokens.map { (column, token) -> bareToken(token) to column }
}

/**
 * A chord row joined to the lyric line under it by column, each chord over the lyric text from its column to the
 * next chord's. The row's own indent is padding the author added, so columns count from the first chord: the
 * first chord stands over the line's first word, and the spacing between chords is what carries their places.
 */
private fun chordRowOverLyric(row: List<Pair<String, Int>>, lyric: String): List<ChordSegment> {
    val text = lyric.replace('\u00A0', ' ').trim()
    // a row whose chords span no more than the first word was never aligned to the lyric — it only names the
    // line's chords, so they arrive with no word position and the mapping spreads them over the line instead
    val firstWord = text.indexOf(' ').takeIf { it > 0 } ?: text.length
    if (row.size > 1 && row.last().second - row.first().second <= firstWord) {
        return row.map { ChordSegment(it.first, "") } + ChordSegment(null, text)
    }
    val indent = row.first().second
    val segments = mutableListOf<ChordSegment>()
    row.forEachIndexed { i, (chord, column) ->
        val start = (column - indent).coerceIn(0, text.length)
        val end = row.getOrNull(i + 1)?.let { (it.second - indent).coerceIn(start, text.length) } ?: text.length
        segments += ChordSegment(chord, if (end > start) text.substring(start, end) else "")
    }
    return segments
}

/**
 * An Ultimate Guitar wiki sheet read into lines: [ch] chords over their text, [Intro]-style labels as sections,
 * [tab] blocks unwrapped, other tags dropped. Inside a [tab] block a sheet often writes a chord row over its
 * lyric line, aligned by column with non-breaking spaces; the two are joined here, so each chord keeps the word
 * it stands over instead of arriving at the mapping as a row of chords with no words under them.
 */
internal fun parseUgSheet(content: String): List<ChordLine> {
    val raw = content.replace("\r\n", "\n").replace('\r', '\n').lines()
        .map { it.replace("[tab]", "").replace("[/tab]", "").trimEnd() }
    val lines = mutableListOf<ChordLine>()
    var i = 0
    while (i < raw.size) {
        val line = raw[i]
        val section = bracketSection(line)
        val row = if (section == null && line.isNotBlank()) ugChordRow(line) else null
        val under = raw.getOrNull(i + 1)
        val lyricUnder = under != null && under.isNotBlank() && bracketSection(under) == null &&
            "[ch]" !in under && ugChordRow(under) == null
        when {
            line.isBlank() -> {
                lines += ChordLine(ChordLineKind.BLANK, emptyList()); i++
            }
            section != null -> {
                lines += sectionLine(section.first, section.second); i++
            }
            row != null && lyricUnder -> {
                lines += ChordLine(ChordLineKind.LYRIC, chordRowOverLyric(row, under!!)); i += 2
            }
            "[ch]" in line -> {
                lines += ChordLine(ChordLineKind.LYRIC, ugInlineSegments(line.trimStart())); i++
            }
            isChordLine(line) -> {
                lines += ChordLine(ChordLineKind.LYRIC, chordOnlySegments(line)); i++
            }
            else -> {
                lines += ChordLine(
                    ChordLineKind.PLAIN,
                    listOf(ChordSegment(null, line.replace('\u00A0', ' ').trim())),
                ); i++
            }
        }
    }
    return finishSheet(lines)
}

/** A section label opening a plain-text line — "Intro :", "Reff:", "(Chorus)", "Int. :", "Verse 1:" or the label alone — and its rest. */
private fun plainSection(line: String): Pair<String, String>? {
    bracketSection(line)?.let { return it }
    // "(Intro) E F# B …" and "(Chorus)" alone: the label in round brackets, when it is a section word
    Regex("""^\s*\(([A-Za-z][A-Za-z0-9-]*(?:\s+(?:\d+|[A-Za-z]+))?)\)\s*:?\s*(.*)$""").matchEntire(line)?.let { m ->
        val label = m.groupValues[1].trim()
        if (label.lowercase().replace(' ', '-') in SECTION_WORDS ||
            label.lowercase().substringBefore(' ') in SECTION_WORDS
        ) return label to m.groupValues[2]
    }
    val m = Regex("""^\s*([A-Za-z][A-Za-z0-9-]*(?:\s+(?:\d+|[A-Za-z]+))?)\.?\s*:\s*(.*)$""").matchEntire(line)
    if (m != null) {
        val label = m.groupValues[1].trim()
        if (label.lowercase().replace(' ', '-') in SECTION_WORDS || label.lowercase().substringBefore(' ') in SECTION_WORDS) {
            return label to m.groupValues[2]
        }
        return null
    }
    val alone = line.trim().trimEnd(':')
    val aloneWords = alone.lowercase().split(' ')
    if (alone.length <= 20 && (aloneWords.joinToString("-") in SECTION_WORDS ||
            aloneWords.first() in SECTION_WORDS && (aloneWords.size == 1 || aloneWords[1].all { it.isDigit() }))
    ) return alone to ""
    return null
}

/** A line with chords written inline in brackets, "[C]word [G]word", read like an Ultimate Guitar line; null when it has none. */
private fun inlineBracketSegments(line: String): List<ChordSegment>? {
    val marks = Regex("""\[([A-G][#b]?[^\]\s]{0,10})]""").findAll(line)
        .filter { isChordToken(it.groupValues[1]) }.toList()
    if (marks.isEmpty()) return null
    val segments = mutableListOf<ChordSegment>()
    val leading = line.substring(0, marks.first().range.first)
    if (leading.isNotBlank()) segments += ChordSegment(null, leading)
    marks.forEachIndexed { i, mark ->
        val end = marks.getOrNull(i + 1)?.range?.first ?: line.length
        segments += ChordSegment(bareToken(mark.groupValues[1]), line.substring(mark.range.last + 1, end))
    }
    return segments
}

/**
 * One written token as the pieces a sheet means by it: a run glued with dots or dashes ("C..E..Am..F",
 * "C#m-C-B-Bb-A", "(-G)") is several chords, anything else is itself. A run counts only when every piece is a
 * chord, so a hyphenated lyric word is never split.
 */
private fun expandSheetToken(token: String): List<String> {
    val bare = token.trim().trim('(', ')')
    val pieces = bare.split(Regex("""\.{2,}|-""")).filter { it.isNotEmpty() }
    return if (pieces.size > 1 && pieces.all(::isChordToken)) pieces else listOf(token)
}

/**
 * A lyric line with its chords written into it as plain words — "C F G beraninya kau cuba cari aku Am seperti…",
 * the shape Chords.web.id serves — read as each chord over the words after it. Null when the line does not read
 * that way: it must open with a chord (or carry at least two), keep at least two lyric words, and stay mostly
 * words, so an ordinary lyric line that happens to contain a chord-shaped word ("A day…", "I Am…") is left
 * alone. A lone single-letter chord opening a line is not enough on its own; it needs company.
 */
internal fun inlineChordSegments(line: String): List<ChordSegment>? {
    val tokens = line.trim().split(Regex("""\s+""")).filter { it.isNotEmpty() }
        .flatMap(::expandSheetToken)
    if (tokens.size < 3) return null
    val chords = tokens.count { isChordToken(it.trimStart('-')) }
    // real lyric words only: a chord row's repeat marks ("(2x)") do not make it an inline lyric line
    val words = tokens.count {
        !isChordToken(it.trimStart('-')) && !FILLER.matches(it) && it.any { c -> c.isLetter() }
    }
    if (words < 2 || chords == 0 || chords >= tokens.size) return null
    val opensWithChord = isChordToken(tokens.first().trimStart('-'))
    val firstIsBareLetter = bareToken(tokens.first().trimStart('-')).length == 1
    if (!opensWithChord && chords < 2) return null
    if (opensWithChord && chords == 1 && firstIsBareLetter) return null
    val segments = mutableListOf<ChordSegment>()
    for (token in tokens) {
        val asChord = token.trimStart('-')
        if (isChordToken(asChord)) {
            segments += ChordSegment(bareToken(asChord), "")
        } else {
            val last = segments.lastOrNull()
            if (last == null) segments += ChordSegment(null, token)
            else segments[segments.lastIndex] =
                last.copy(text = if (last.text.isEmpty()) token else "${last.text} $token")
        }
    }
    // the words after the last chord keep their trailing space from the next line's start, like bracket sheets
    return segments.mapIndexed { i, segment ->
        if (i < segments.lastIndex && segment.text.isNotEmpty() && !segment.text.endsWith(" ")) {
            segment.copy(text = segment.text + " ")
        } else segment
    }
}

/** Tabs widened to spaces, so a chord's column over its lyric word can be counted. */
private fun expandTabs(line: String): String {
    if ('\t' !in line) return line
    val out = StringBuilder()
    for (c in line) {
        if (c == '\t') repeat(8 - out.length % 8) { out.append(' ') } else out.append(c)
    }
    return out.toString()
}

/**
 * A plain chords-over-words sheet (Chordtela's shape) read into lines: a chord row over a lyric row joins it by
 * column, each chord over the lyric text from its column to the next chord's; a chord row with no lyric under it
 * stands alone; "Intro : F G C" and its kin are sections carrying their chords.
 */
internal fun parseChordsOverWords(text: String): List<ChordLine> {
    val raw = text.replace("\r\n", "\n").replace('\r', '\n').lines().map { expandTabs(it).trimEnd() }
    val lines = mutableListOf<ChordLine>()
    var i = 0
    while (i < raw.size) {
        val line = raw[i]
        val section = if (line.isBlank()) null else plainSection(line)
        when {
            line.isBlank() -> {
                lines += ChordLine(ChordLineKind.BLANK, emptyList()); i++
            }
            section != null -> {
                lines += sectionLine(section.first, section.second); i++
            }
            inlineBracketSegments(line) != null -> {
                lines += ChordLine(ChordLineKind.LYRIC, inlineBracketSegments(line)!!); i++
            }
            inlineChordSegments(line) != null -> {
                lines += ChordLine(ChordLineKind.LYRIC, inlineChordSegments(line)!!); i++
            }
            isChordLine(line) -> {
                val next = raw.getOrNull(i + 1)
                val lyricUnder = next != null && next.isNotBlank() && plainSection(next) == null &&
                    !isChordLine(next) && inlineBracketSegments(next) == null && inlineChordSegments(next) == null
                if (!lyricUnder) {
                    lines += ChordLine(ChordLineKind.LYRIC, chordOnlySegments(line)); i++
                } else {
                    val lyric = next!!
                    val chords = tokensOf(line).filter { isChordToken(it.second) }
                    // a row bunched over the first word was never aligned: its chords arrive positionless
                    // and the mapping spreads them over the line (see chordRowOverLyric)
                    val firstWord = lyric.trimStart().indexOf(' ').takeIf { it > 0 } ?: lyric.trim().length
                    if (chords.size > 1 && chords.last().first - chords.first().first <= firstWord) {
                        lines += ChordLine(
                            ChordLineKind.LYRIC,
                            chords.map { ChordSegment(bareToken(it.second), "") } +
                                ChordSegment(null, lyric.trim()),
                        )
                        i += 2
                        continue
                    }
                    val segments = mutableListOf<ChordSegment>()
                    val firstColumn = chords.first().first
                    if (firstColumn > 0) {
                        val prefix = lyric.take(firstColumn)
                        if (prefix.isNotBlank()) segments += ChordSegment(null, prefix)
                    }
                    chords.forEachIndexed { n, (column, token) ->
                        val start = minOf(column, lyric.length)
                        val end = minOf(chords.getOrNull(n + 1)?.first ?: lyric.length, lyric.length)
                        var text = if (end > start) lyric.substring(start, end) else ""
                        // a chord past the lyric's end still needs its space from the next chord
                        if (text.isEmpty() && n < chords.lastIndex) text = " "
                        segments += ChordSegment(bareToken(token), text)
                    }
                    val last = segments.last()
                    segments[segments.lastIndex] = last.copy(text = last.text.trimEnd())
                    lines += ChordLine(ChordLineKind.LYRIC, segments)
                    i += 2
                }
            }
            else -> {
                lines += ChordLine(ChordLineKind.PLAIN, listOf(ChordSegment(null, line.trim()))); i++
            }
        }
    }
    return finishSheet(lines)
}

/**
 * The Chordtela articles on a search page whose address names this song, in the page's order. Their slugs carry
 * packaging ("chord-gitar-…-nella-kharisma") around the title, so the title must mostly be there, and the artist
 * too — unless the whole of a multi-word title is, which names the song on its own.
 */
internal fun chordtelaCandidates(html: String, title: String, artist: String): List<String> {
    val wanted = nameWords(title)
    if (wanted.isEmpty()) return emptyList()
    return Regex("""href\s*=\s*["'](https?://(?:www\.)?chordtela\.com/([a-z0-9][a-z0-9\-]*)/?)["']""")
        .findAll(html).map { it.groupValues[1] to it.groupValues[2] }
        .filter { (_, slug) ->
            val words = slug.split('-').filter { it.isNotEmpty() }.toMutableList()
            while (words.isNotEmpty() && words[0] in setOf("chord", "gitar", "kunci", "lirik", "lagu")) words.removeAt(0)
            while (words.lastOrNull() == "chord") words.removeAt(words.lastIndex)
            if (words.isEmpty() || slug.startsWith("category") || slug.startsWith("tag") || slug.startsWith("author")) {
                false
            } else {
                val hit = wanted.count { w -> words.any { sameWord(w, it) } }
                hit * 2 > wanted.size && (artistMatches(words, artist) && nameWords(artist).any { a -> words.any { sameWord(a, it) } } ||
                    hit == wanted.size && wanted.size >= 2 || nameWords(artist).isEmpty())
            }
        }
        .map { it.first }.distinct().toList()
}

/** Web codes turned back into characters: the shared decoder, plus the named quotes and dashes article pages use. */
private fun decodeHtmlEntities(s: String): String = decodeEntities(s)
    .replace("&rsquo;", "’").replace("&lsquo;", "‘").replace("&rdquo;", "”").replace("&ldquo;", "“")
    .replace("&hellip;", "…").replace("&mdash;", "—").replace("&ndash;", "–").replace("&middot;", "·")

/** HTML read as the text a reader sees: line breaks where the markup breaks lines, tags gone, web codes decoded. */
private fun htmlToText(html: String): String {
    val text = html
        .replace(Regex("""(?is)<(script|style|noscript)\b[^>]*>.*?</\1>"""), " ")
        .replace(Regex("""(?i)<br\s*/?>"""), "\n")
        .replace(Regex("""(?i)</(p|div|li|tr|h[1-6]|pre|blockquote|section|article)>"""), "\n")
        .replace(Regex("""<[^>]+>"""), "")
    return decodeHtmlEntities(text).replace('\u00A0', ' ')
        .lines().joinToString("\n") { it.trimEnd() }
}

/**
 * The article text of a Chordtela page: the preformatted block carrying the most chord rows when there is one (that
 * is where the sheet sits, columns and all), else the article body with the page around it cut away.
 */
internal fun chordtelaText(html: String): String {
    val pres = Regex("""(?is)<pre\b[^>]*>(.*?)</pre>""").findAll(html).map { htmlToText(it.groupValues[1]) }.toList()
    val bestPre = pres.maxByOrNull { pre -> pre.lines().count(::isChordLine) * 1000 + pre.length }
    if (bestPre != null && bestPre.lines().count(::isChordLine) >= 2) return bestPre
    var start = html.indexOf("entry-content")
    if (start < 0) start = html.indexOf("<article")
    if (start < 0) start = 0
    val end = listOf("entry-footer", "post-navigation", "comments-area", "sharedaddy", "jp-relatedposts", "</article", "site-footer")
        .map { html.indexOf(it, start + 1) }.filter { it > start }.minOrNull() ?: html.length
    return htmlToText(html.substring(start, end))
}

/** [value] as the slug these sites file it under: lower-case words joined by dashes, accents and punctuation off. */
internal fun slugOf(value: String): String = wordsOf(value).joinToString("-")

/**
 * The slugs [value] may be filed under: the plain one, and the one with apostrophes closed up first, since one
 * site files "Don't" as "don-t" and another as "dont".
 */
private fun slugVariants(value: String): List<String> =
    listOf(slugOf(value), slugOf(value.replace("'", "").replace("’", "")))
        .filter { it.isNotEmpty() }.distinct()

/**
 * Whether an <artist>-<title> slug is strictly this song: some split of it is the whole artist (one act of a
 * multi-act credit, word for word) and the rest is the title by [titleMatches]. A slug that merely contains the
 * title's words somewhere — another artist's song of the same name, a sequel — does not pass. An unknown artist
 * leaves the whole slug to the title test.
 */
internal fun artistTitleSlugMatches(slug: String, title: String, artist: String): Boolean {
    val words = slug.split('-').filter { it.isNotEmpty() }
    if (words.isEmpty()) return false
    val acts = artist.split(Regex("""\s*(?:,|&|;|/|\s+and\s+|\s+x\s+|\s+with\s+|\s+feat\.?\s+|\s+ft\.?\s+)\s*""", RegexOption.IGNORE_CASE))
        .map(::nameWords).filter { it.isNotEmpty() }
    if (acts.isEmpty()) return titleMatches(slugTitleWords(slug), title)
    for (act in acts) {
        // the artist's words at the slug's head, little words ("the") the site kept allowed for
        for (head in act.size..minOf(words.size - 1, act.size + 1)) {
            val headWords = words.take(head).filter { it !in STOP_WORDS }.ifEmpty { words.take(head) }
            if (headWords.size != act.size) continue
            if (!act.indices.all { sameWord(act[it], headWords[it]) }) continue
            if (titleMatches(slugTitleWords(words.drop(head).joinToString("-")), title)) return true
        }
    }
    return false
}

/** The Chords.web.id sheets on a search page that are this song: /chord/<artist>-<title> addresses only. */
internal fun chordsWebIdCandidates(html: String, title: String, artist: String): List<String> =
    Regex("""href\s*=\s*["']((?:https?://(?:www\.)?chords\.web\.id)?/chord/([a-z0-9][a-z0-9\-]*)/?)["']""")
        .findAll(html)
        .filter { artistTitleSlugMatches(it.groupValues[2], title, artist) }
        .map { m ->
            val href = m.groupValues[1]
            if (href.startsWith("/")) "https://chords.web.id$href" else href
        }
        .distinct().toList()

/**
 * The Chords.id sheets on a search page that are this song: /<artist>-<title>/<id> addresses only, which leaves
 * its lyric-translation, artist and category pages out. Any transpose query the search carried is dropped, so
 * the sheet is read in the key the page itself names.
 */
internal fun chordsIdCandidates(html: String, title: String, artist: String): List<String> =
    Regex("""href\s*=\s*["']((?:https?://(?:www\.)?chords\.id)?/([a-z0-9][a-z0-9\-]*)/(\d+))(?:\?[^"']*)?["']""")
        .findAll(html)
        .filter { artistTitleSlugMatches(it.groupValues[2], title, artist) }
        .map { "https://www.chords.id/${it.groupValues[2]}/${it.groupValues[3]}" }
        .distinct().toList()

/**
 * The ChordIndonesia addresses a song may live at, likeliest first: chord-<artist>-<title>, then the bare
 * <artist>-<title> some of its sheets use, each with the apostrophe variants of artist and title. Kept short,
 * since every guess is a request inside the site's few seconds.
 */
internal fun chordIndonesiaUrls(title: String, artist: String): List<String> {
    val artists = slugVariants(artist).ifEmpty { listOf("") }
    val titles = slugVariants(title)
    val slugs = mutableListOf<String>()
    for (a in artists) for (t in titles) {
        val base = listOf(a, t).filter { it.isNotEmpty() }.joinToString("-")
        slugs += "chord-$base"
        slugs += base
    }
    return slugs.distinct().take(4).map { "https://www.chordindonesia.com/$it" }
}

/**
 * Whether a page's own title names this song: every word of the title is in it, and the artist is named too.
 * This is the check that keeps a guessed address that landed on a home, search or other song's page — all of
 * which answer 200 — from being read as this song's sheet. No title, no sheet.
 */
internal fun pageTitleMatches(html: String, title: String, artist: String): Boolean {
    val pageTitle = Regex("""(?is)<title[^>]*>(.*?)</title>""").find(html)?.groupValues?.get(1) ?: return false
    val words = wordsOf(decodeHtmlEntities(pageTitle.replace(Regex("""<[^>]+>"""), " ")))
    val wanted = nameWords(title)
    if (wanted.isEmpty() || !wanted.all { w -> words.any { sameWord(w, it) } }) return false
    val artistWords = nameWords(artist)
    return artistWords.isEmpty() ||
        (artistMatches(words, artist) && artistWords.any { a -> words.any { sameWord(a, it) } })
}

/**
 * Chords a page marks up as chords — Chords.id's span.tt, a bold chord run elsewhere — turned into the [C]
 * markers the plain-text parser already reads, before the rest of the markup is stripped. Only runs that are
 * nothing but chords (and section words riding along) are marked; bold lyric words stay words.
 */
private fun markMarkedChords(html: String): String {
    fun marked(content: String): String {
        val text = decodeHtmlEntities(content.replace(Regex("""<[^>]+>"""), " "))
        return text.trim().split(Regex("""\s+""")).filter { it.isNotEmpty() }
            .joinToString(" ") { token ->
                val chord = token.trimStart('-')
                if (isChordToken(chord)) "[${bareToken(chord)}]" else token
            }
    }
    val spanned = Regex("""(?is)<span\b[^>]*class\s*=\s*["'][^"']*\btt\b[^"']*["'][^>]*>(.*?)</span>""")
        .replace(html) { m -> " ${marked(m.groupValues[1])} " }
    return Regex("""(?is)<(b|strong)\b[^>]*>([^<]{1,60})</\1>""").replace(spanned) { m ->
        val tokens = decodeHtmlEntities(m.groupValues[2]).trim().split(Regex("""\s+""")).filter { it.isNotEmpty() }
        if (tokens.isNotEmpty() && tokens.all { isChordToken(it.trimStart('-')) }) " ${marked(m.groupValues[2])} "
        else m.value
    }
}

/**
 * The sheet text of one of the Indonesian chord pages: marked chords turned to [C] markers, then the
 * preformatted block carrying the most chord lines when there is one (columns and all), else the article body.
 */
internal fun indonesianSheetText(html: String): String {
    val marked = markMarkedChords(html)
    fun score(text: String) = text.lines().count { line ->
        isChordLine(line) || inlineBracketSegments(line) != null || inlineChordSegments(line) != null
    }
    val pres = Regex("""(?is)<pre\b[^>]*>(.*?)</pre>""").findAll(marked).map { htmlToText(it.groupValues[1]) }.toList()
    val bestPre = pres.maxByOrNull { pre -> score(pre) * 1000 + pre.length }
    if (bestPre != null && score(bestPre) >= 2) return bestPre
    var start = marked.indexOf("entry-content")
    if (start < 0) start = marked.indexOf("<article")
    if (start < 0) start = marked.indexOf("<main")
    if (start < 0) start = 0
    val end = listOf(
        "entry-footer", "post-navigation", "comments-area", "sharedaddy", "jp-relatedposts",
        "</article", "</main", "site-footer",
    ).map { marked.indexOf(it, start + 1) }.filter { it > start }.minOrNull() ?: marked.length
    return htmlToText(marked.substring(start, end))
}

private val SHEET_END_MARKERS = listOf(
    "ringkasan chord", "video dan info", "tentang lagu", "analisis chord", "diagram kunci",
    "frequently asked", "rating:", "lagu lain", "baca juga", "chord lainnya", "kumpulan chord",
)

/**
 * Sheet text read into a sheet, or null when it carries hardly a chord. These pages print an easy version first
 * and the original after an "ORIGINAL CHORD" marker; the original is the sheet (the app makes its own easy
 * version, and a capo'd easy sheet would sound in the wrong key), so when that section holds a real sheet it
 * alone is read. The article around the sheet — capo notes, separators, the summary and links after it — is cut.
 */
internal fun sheetFromText(text: String, sourceName: String, url: String, tonality: String?): ChordSheet? {
    var lines = text.replace("\r\n", "\n").replace('\r', '\n').lines()
    val endAt = lines.indexOfFirst { line ->
        val low = line.trim().lowercase()
        SHEET_END_MARKERS.any { low.startsWith(it) }
    }
    if (endAt >= 0) lines = lines.take(endAt)
    val originalAt = lines.indexOfFirst { "original chord" in it.lowercase() }
    if (originalAt >= 0) {
        val original = lines.drop(originalAt + 1)
        val chordsThere = original.sumOf { line ->
            line.split(Regex("""\s+""")).count { isChordToken(it.trim('[', ']').trimStart('-')) }
        }
        if (chordsThere >= 4) lines = original
    }
    val kept = lines.filter { line ->
        val trimmed = line.trim()
        !(trimmed.length >= 3 && trimmed.all { it in "=-+|_ " } && trimmed.any { it == '=' || it == '-' }) &&
            !trimmed.lowercase().startsWith("capo") &&
            !trimmed.lowercase().startsWith("ganti nada dasar")
    }
    val sheetLines = trimSheet(parseChordsOverWords(kept.joinToString("\n")))
    if (sheetLines.sumOf { line -> line.segments.count { it.chord != null } } < 4) return null
    return ChordSheet(sourceName, url, tonality, sheetLines)
}

/** A Chords.web.id sheet page read into a sheet; its "Nada Dasar" names the easy version's key, so none is claimed. */
internal fun parseChordsWebIdPage(html: String, url: String): ChordSheet? =
    sheetFromText(indonesianSheetText(html), "Chords.web.id", url, null)

/** A ChordIndonesia page read into a sheet, only when its title names this song (see [pageTitleMatches]). */
internal fun parseChordIndonesiaPage(html: String, url: String, title: String, artist: String): ChordSheet? =
    if (!pageTitleMatches(html, title, artist)) null
    else sheetFromText(indonesianSheetText(html), "ChordIndonesia", url, null)

/** A Chords.id sheet page read into a sheet, with the key its title names ("… (Nada Dasar G#)") when it names one. */
internal fun parseChordsIdPage(html: String, url: String): ChordSheet? {
    val pageTitle = Regex("""(?is)<title[^>]*>(.*?)</title>""").find(html)?.groupValues?.get(1).orEmpty()
    val tonality = Regex("""(?i)nada\s+dasar\s+([A-G][#b]?m?)\b""")
        .find(decodeHtmlEntities(pageTitle))?.groupValues?.get(1)
    return sheetFromText(indonesianSheetText(html), "Chords.id", url, tonality)
}

/**
 * The words a chord site is searched with. Punctuation comes off first: Ultimate Guitar's search reads
 * "Chop Suey! System of a Down" (and "B.Y.O.B. …") as no such song and answers with the artist's popular
 * sheets instead, while the same words without the marks find the sheet at once. Dots between letters
 * close up ("B.Y.O.B." is searched as "BYOB", the slug the sheet lives under); apostrophes stay.
 */
internal fun chordSearchQuery(title: String, artist: String): String {
    // a part subtitle ("Pt. 2: Heretic") is how recordings are named, not how sheets are filed:
    // Ultimate Guitar finds nothing for "… Pt 2 Heretic …" and the sheet at once for "… Part 2 …"
    val marks = Regex("""(?i)\b(?:pt|part)\.?\s*([0-9]+|[ivx]+)\b""").findAll(title).toList()
    val main = when {
        // a combined recording ("… Pt. 1: Prelude / Pt. 2: Heretic") is searched by its last part,
        // the one with the singing; the core title before the first marker stays
        marks.size > 1 -> title.substring(0, marks.first().range.first) + "Part " + marks.last().groupValues[1]
        marks.size == 1 && title.contains(':') -> title.substringBefore(':')
        else -> title
    }
    val words = "$main $artist".replace(Regex("""(?<=\p{L})\.(?=\p{L})"""), "")
        .replace(Regex("""[^\p{L}\p{N}']+"""), " ")
        .replace(Regex("""\s+"""), " ").trim().split(' ')
    return words.mapIndexed { i, w ->
        when {
            w.equals("pt", true) -> "Part"
            i > 0 && (words[i - 1].equals("pt", true) || words[i - 1].equals("part", true)) ->
                ROMAN_PARTS[w.lowercase()] ?: w
            else -> w
        }
    }.joinToString(" ")
}

/**
 * The GuitarTuna sheet pages its search API names for this song: a result counts only when its title and
 * artist both name the song, and its address is the page the site files it under,
 * /chords/<title>-<artist>-easy-guitar-chords-<id>.
 */
internal fun guitarTunaCandidates(json: String, title: String, artist: String): List<String> {
    val songs = runCatching { JSONObject(json).optJSONArray("songs") }.getOrNull() ?: return emptyList()
    val urls = mutableListOf<String>()
    for (i in 0 until songs.length()) {
        val song = songs.optJSONObject(i) ?: continue
        val songTitle = optText(song, "title") ?: continue
        val songArtist = optText(song, "artist_name").orEmpty()
        val id = optText(song, "_id")?.removePrefix("songid_")?.takeIf { it.all { c -> c.isLetterOrDigit() } }
            ?: continue
        if (!titleMatches(slugTitleWords(slugOf(songTitle)), title)) continue
        if (!artistMatches(wordsOf(songArtist), artist)) continue
        val slug = listOf(slugOf(songTitle), slugOf(songArtist)).filter { it.isNotEmpty() }.joinToString("-")
        urls += "https://guitartuna.com/chords/$slug-easy-guitar-chords-$id"
    }
    return urls.distinct()
}

/** A spelled-out chord name as its symbol: "G minor" is Gm, "B flat major" is Bb, "F sharp" is F#. */
private fun spelledChord(name: String): String? {
    val words = name.trim().lowercase().split(Regex("""\s+"""))
    val root = words.firstOrNull()?.uppercase()?.takeIf { it.length == 1 && it[0] in 'A'..'G' } ?: return null
    var symbol = root
    var rest = words.drop(1)
    when (rest.firstOrNull()) {
        "flat" -> { symbol += "b"; rest = rest.drop(1) }
        "sharp" -> { symbol += "#"; rest = rest.drop(1) }
    }
    symbol += when (rest.firstOrNull()) {
        "minor" -> "m"
        "diminished" -> "dim"
        "augmented" -> "aug"
        else -> ""
    }
    return symbol.takeIf(::isChordToken)
}

/**
 * A GuitarTuna sheet page read into a sheet, only when its title names this song. The page marks each
 * chord twice: as a data-chord symbol over the line and as a spelled-out name inside the lyric at the
 * exact place it changes, so the lyric's marks become the [C] markers the plain parser reads, in the
 * symbols' order. Sections are its part labels. The copy of the sheet in the page's script payload is
 * cut away first, so no line is read twice.
 */
internal fun parseGuitarTunaPage(html: String, url: String, title: String, artist: String): ChordSheet? {
    if (!pageTitleMatches(html, title, artist)) return null
    val body = html.substringBefore("self.__next_f")
    val marker = Regex("""<div class="part_type">([^<]*)</div>|<div class="line"[^>]*>""")
    val marks = marker.findAll(body).toList()
    if (marks.isEmpty()) return null
    val text = StringBuilder()
    marks.forEachIndexed { i, mark ->
        val section = mark.groupValues[1]
        if (section.isNotEmpty()) {
            text.append('\n').append(decodeHtmlEntities(section).trim()).append('\n')
            return@forEachIndexed
        }
        val chunk = body.substring(mark.range.last + 1, marks.getOrNull(i + 1)?.range?.first ?: body.length)
        val chords = Regex("""data-chord="([^"]*)"""").findAll(chunk)
            .map { it.groupValues[1].trim() }.filter(::isChordToken).toList()
        val lyricHtml = Regex("""(?s)<span></span><div>(.*?)</div><div></div>""")
            .find(chunk)?.groupValues?.get(1).orEmpty()
        var at = 0
        val marked = Regex("""<span class="sr-only">\s*\(([^)]*)\)\s*</span>""").replace(lyricHtml) { m ->
            val chord = chords.getOrNull(at++) ?: spelledChord(m.groupValues[1])
            if (chord == null) "" else "[$chord]"
        }
        val lyric = decodeHtmlEntities(marked.replace(Regex("""<[^>]+>"""), "")).replace('\u00A0', ' ')
        when {
            lyric.isNotBlank() -> text.append(lyric.trim()).append('\n')
            chords.isNotEmpty() -> text.append(chords.joinToString(" ")).append('\n')
        }
    }
    val lines = trimSheet(parseChordsOverWords(text.toString()))
    if (lines.sumOf { line -> line.segments.count { it.chord != null } } < 4) return null
    return ChordSheet("GuitarTuna", url, null, lines)
}

// The words a chord article's title wraps around the song's name, never part of it — unless the song itself
// is called that, which the raw segment is tried for first (see [kompilasiTitleMatches]).
private val ARTICLE_PACKAGING = setOf(
    "chord", "chords", "kunci", "gitar", "lirik", "lagu", "dasar", "nada", "mudah", "original", "easy",
    "versi", "version", "ver", "acoustic", "akustik", "lyrics", "mp3", "download", "terbaru", "full",
)

/**
 * Whether a KompilasiChord article title names strictly this song: one of its dash- or bar-separated parts is
 * the title — as written, with the article packaging ("Chord Gitar … Kunci Dasar Mudah") taken off, or with
 * the artist's name taken off too — and the artist is named somewhere in it. A part that is merely a longer
 * title containing this one ("Cinta Terlarang" for "Cinta"), or a sequel ("Satru 2" for "Satru"), never
 * passes: [titleMatches] holds the part to the title word for word, numbers included.
 */
internal fun kompilasiTitleMatches(articleTitle: String, title: String, artist: String): Boolean {
    val segments = decodeHtmlEntities(articleTitle).split(Regex("""\s*[-–—|:]\s*"""))
        .map(::wordsOf).filter { it.isNotEmpty() }
    if (segments.isEmpty()) return false
    val artistWords = nameWords(artist)
    val artistNamed = artistWords.isEmpty() || segments.any { segment ->
        artistMatches(segment, artist) && artistWords.any { a -> segment.any { sameWord(a, it) } }
    }
    if (!artistNamed) return false
    return segments.any { segment ->
        val unpacked = segment.filter { it !in ARTICLE_PACKAGING }
        titleMatches(segment, title) || titleMatches(unpacked, title) ||
            titleMatches(unpacked.filter { word -> artistWords.none { sameWord(word, it) } }, title)
    }
}

/**
 * The sheet in one KompilasiChord article's HTML: the preformatted block the site marks with the key it is
 * written in (data-key), chords over words, read by the plain parser. The marked block carrying the most
 * chord rows wins; an unmarked pre is only a fallback. The key is claimed only when it reads as one.
 */
internal fun kompilasiSheet(html: String, url: String): ChordSheet? {
    val pres = Regex("""(?is)<pre\b([^>]*)>(.*?)</pre>""").findAll(html).map { m ->
        val key = Regex("""(?i)data-key\s*=\s*["']([^"']*)["']""").find(m.groupValues[1])?.groupValues?.get(1)?.trim()
        key to htmlToText(m.groupValues[2])
    }.toList()
    fun score(text: String) = text.lines().count(::isChordLine) * 1000 + text.length
    val best = pres.filter { it.first != null }.maxByOrNull { score(it.second) }
        ?: pres.maxByOrNull { score(it.second) }
        ?: return null
    val tonality = best.first?.takeIf { Regex("""[A-G][#b]?m?""").matches(it) }
    return sheetFromText(best.second, ChordProvider.KOMPILASI_CHORD.displayName, url, tonality)
}

/**
 * A KompilasiChord posts feed read into a sheet: the first entry whose title names this song strictly and
 * whose article holds a real sheet. The entry's own address is the credit link.
 */
internal fun parseKompilasiChordFeed(json: String, title: String, artist: String): ChordSheet? {
    val entries = runCatching { JSONObject(json).optJSONObject("feed")?.optJSONArray("entry") }.getOrNull()
        ?: return null
    for (i in 0 until entries.length()) {
        val entry = entries.optJSONObject(i) ?: continue
        val articleTitle = optText(entry.optJSONObject("title"), "\$t") ?: continue
        if (!kompilasiTitleMatches(articleTitle, title, artist)) continue
        val content = optText(entry.optJSONObject("content"), "\$t") ?: continue
        val links = entry.optJSONArray("link")
        var url = "https://www.kompilasichord.com"
        if (links != null) for (j in 0 until links.length()) {
            val link = links.optJSONObject(j) ?: continue
            if (link.optString("rel") == "alternate") optText(link, "href")?.let { url = it }
        }
        kompilasiSheet(content, url)?.let { return it }
    }
    return null
}

/** The ChordYes sheets on a search page that are this song: /chord/<artist>-<title> addresses only. */
internal fun chordYesCandidates(html: String, title: String, artist: String): List<String> =
    Regex("""href\s*=\s*["']((?:https?://(?:www\.)?chordyes\.com)?/chord/([a-z0-9][a-z0-9\-]*)/?)(?:\?[^"']*)?["']""")
        .findAll(html)
        .filter { artistTitleSlugMatches(it.groupValues[2], title, artist) }
        .map { "https://chordyes.com/chord/${it.groupValues[2]}" }
        .distinct().toList()

/**
 * The HTML inside the element carrying [id], found by balancing its own tag, or null when the page has no
 * such element. The rest of the page — menus, other songs, the footer — never reaches the sheet parser.
 */
private fun elementById(html: String, id: String): String? {
    val open = Regex("""(?is)<([a-z][a-z0-9]*)\b[^>]*\bid\s*=\s*["']${Regex.escape(id)}["'][^>]*>""").find(html)
        ?: return null
    val tag = open.groupValues[1].lowercase()
    var depth = 1
    for (m in Regex("""(?is)</?$tag\b[^>]*>""").findAll(html, open.range.last + 1)) {
        if (m.value.startsWith("</")) {
            if (--depth == 0) return html.substring(open.range.last + 1, m.range.first)
        } else if (!m.value.endsWith("/>")) depth++
    }
    return html.substring(open.range.last + 1)
}

/**
 * A ChordYes sheet page read into a sheet: its original-chord block, each marked chord turned into the [C]
 * marker the plain parser already reads, standing inline where the site put it. Only a marked run that is
 * nothing but a chord is marked; anything else stays words.
 */
internal fun parseChordYesPage(html: String, url: String): ChordSheet? {
    val block = elementById(html, "originalChordContent") ?: return null
    val marked = Regex("""(?is)<span\b[^>]*class\s*=\s*["'][^"']*\bchord\b[^"']*["'][^>]*>(.*?)</span>""")
        .replace(block) { m ->
            val text = decodeHtmlEntities(m.groupValues[1].replace(Regex("""<[^>]+>"""), " ")).trim()
            val chords = text.split(Regex("""\s+""")).filter { it.isNotEmpty() }
            if (chords.isNotEmpty() && chords.all(::isChordToken)) {
                chords.joinToString(" ") { "[${bareToken(it)}]" }
            } else text
        }
    return sheetFromText(htmlToText(marked), ChordProvider.CHORD_YES.displayName, url, null)
}
