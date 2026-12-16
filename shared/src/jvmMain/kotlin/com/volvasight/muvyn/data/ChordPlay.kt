package com.volvasight.muvyn.data

// Playing along with a chord sheet: where each chord stands over the words, when it starts sounding, the easier
// capo version of the same song, and how the chord is fingered. All plain maths over the sheet the lookup found —
// no network, no library — so it can be tested on its own and costs the player nothing while a song plays.

/** A chord name taken apart: root and bass as pitch classes (C = 0), the suffix as sheets write it ("m7", "sus4"). */
internal class ParsedChord(val rootName: String, val root: Int, val suffix: String, val bassName: String?, val bass: Int?)

/** [chord] taken apart, or null when it is not a chord ("N.C.", a word). The suffix is tidied: "min7" and "M7" read "m7" and "maj7". */
internal fun parseChord(chord: String): ParsedChord? {
    val m = CHORD.matchEntire(chord.trim()) ?: return null
    fun value(root: String, accidental: String) =
        ((NOTE_VALUE.getValue(root[0]) + when (accidental) { "#" -> 1; "b" -> -1; else -> 0 }) % 12 + 12) % 12
    var suffix = m.groupValues[3]
    suffix = Regex("(?i)min").replace(suffix, "m")
    suffix = Regex("(?i)maj").replace(suffix, "maj")
    suffix = Regex("(?i)dim|aug|sus|add").replace(suffix) { it.value.lowercase() }
    if (suffix.length > 1 && suffix[0] == 'M' && suffix[1].isDigit()) suffix = "maj" + suffix.substring(1)
    suffix = suffix.replace("ø", "m7b5").replace("°", "dim").replace("+", "aug")
    if (suffix == "-") suffix = "m"
    suffix += m.groupValues[4] // a "/9" tail, as in "C6/9"
    val bassRoot = m.groupValues[5]
    return ParsedChord(
        rootName = m.groupValues[1] + m.groupValues[2],
        root = value(m.groupValues[1], m.groupValues[2]),
        suffix = suffix,
        bassName = if (bassRoot.isEmpty()) null else bassRoot + m.groupValues[6],
        bass = if (bassRoot.isEmpty()) null else value(bassRoot, m.groupValues[6]),
    )
}

/**
 * One column over a lyric line: the [chords] starting here (usually one, more when several changes land on the
 * same word) over [text], which begins [offset] characters into the line. Columns come from segment
 * [segmentIndex] of the mapped line; their texts join back into the line. An [ownRow] column is an intro,
 * interlude or outro chord with no word under it, drawn on a row of its own so it never pushes the words aside.
 */
data class ChordColumn(
    val chords: List<String>,
    val text: String,
    val offset: Int,
    val segmentIndex: Int,
    val ownRow: Boolean = false,
) {
    /** The first chord starting here, when one does. */
    val chord: String? get() = chords.firstOrNull()
}

private val COLUMN_PIECE = Regex("""\s+|\S+\s*""")

/**
 * A mapped line's [segments] split into columns that can flow and wrap like words: each segment's text is cut after
 * every word (its trailing spaces stay with it), and the segment's chord stands over its first word — never over
 * the spaces before it, and a chord that starts inside a word keeps its place inside that word, because the pieces
 * before it end exactly where it begins. A chord with no text of its own joins the next word's column, so several
 * changes on one word share that word instead of each taking a column that shoves the lyric sideways; only an
 * intro, interlude or outro chord ([ChordSegment.ownRow]) keeps a column — and a row — of its own. The first
 * word's column therefore starts at the line's left margin, exactly where a line without chords starts.
 */
fun chordColumns(segments: List<ChordSegment>): List<ChordColumn> {
    val out = mutableListOf<ChordColumn>()
    var offset = 0
    // chords with no word yet, waiting for the next word to stand over
    val waiting = mutableListOf<String>()
    segments.forEachIndexed { index, segment ->
        if (segment.text.isEmpty()) {
            val chord = segment.chord ?: return@forEachIndexed
            if (segment.ownRow) out += ChordColumn(listOf(chord), "", offset, index, ownRow = true)
            else waiting += chord
            return@forEachIndexed
        }
        var chordPlaced = segment.chord == null && waiting.isEmpty()
        for (piece in COLUMN_PIECE.findAll(segment.text)) {
            val text = piece.value
            val carries = !chordPlaced && text.isNotBlank()
            val chords = if (carries) {
                chordPlaced = true
                waiting.toList() + listOfNotNull(segment.chord)
            } else emptyList()
            if (carries) waiting.clear()
            out += ChordColumn(chords, text, offset, index)
            offset += text.length
        }
        // a segment of nothing but spaces still has to show its chord somewhere: over the next word
        if (!chordPlaced) segment.chord?.let { waiting += it }
    }
    // chords left waiting past the last word close the line on a row of their own
    if (waiting.isNotEmpty()) {
        out += ChordColumn(waiting.toList(), "", offset, segments.lastIndex.coerceAtLeast(0), ownRow = true)
    }
    return out
}

/** When the line after [index] starts, or a few seconds past this one for the last line: where this line's singing ends. */
fun lyricLineEndMs(lines: List<LyricLine>, index: Int): Long {
    val line = lines[index]
    val next = lines.getOrNull(index + 1)?.atMs
    if (next != null && next > line.atMs) return next
    val wordEnd = line.words.maxOfOrNull { it.endMs } ?: 0L
    return if (wordEnd > line.atMs) wordEnd else line.atMs + 5_000L
}

/**
 * When the character at [offset] in [line] is sung. With word times, the word the character stands in gives the
 * moment, spread through the word by where the character sits in it. Without them, the line's span (to [lineEndMs])
 * is spread over its characters, so a chord half-way along the words starts half-way through the line.
 */
fun lyricTimeAtOffset(line: LyricLine, lineEndMs: Long, offset: Int): Long {
    val words = line.words
    if (words.isNotEmpty()) {
        val full = words.joinToString("") { it.text }
        if (full.trim() == line.text) {
            val lead = full.length - full.trimStart().length
            var at = 0
            for (word in words) {
                val start = (at - lead).coerceIn(0, line.text.length)
                val end = (at + word.text.length - lead).coerceIn(0, line.text.length)
                at += word.text.length
                if (offset < end || word === words.last()) {
                    if (offset <= start) return word.startMs
                    if (offset >= end) return maxOf(word.endMs, word.startMs)
                    val through = (offset - start).toDouble() / (end - start)
                    return word.startMs + ((maxOf(word.endMs, word.startMs) - word.startMs) * through).toLong()
                }
            }
        }
    }
    val length = line.text.length.coerceAtLeast(1)
    val span = (lineEndMs - line.atMs).coerceAtLeast(0L)
    return line.atMs + span * offset.coerceIn(0, length) / length
}

/** A chord starting to sound: the column it stands over, and when. */
data class ChordMoment(val lineIndex: Int, val columnIndex: Int, val startMs: Long)

/**
 * Every chord of [chordLines] (a sheet matched onto [lines]) with the moment it starts, in playing order. A chord
 * starts where its column's words start (see [lyricTimeAtOffset]). Chord-only columns opening a line — an intro's
 * chords — are spread over the gap before the line when there is a gap to spread them in, so each one gets its
 * moment instead of all of them landing on the first word; with no gap they start with the line.
 */
fun chordTimeline(lines: List<LyricLine>, chordLines: List<List<ChordSegment>>): List<ChordMoment> {
    val out = mutableListOf<ChordMoment>()
    lines.forEachIndexed { index, line ->
        val segments = chordLines.getOrNull(index).orEmpty()
        if (segments.none { it.chord != null }) return@forEachIndexed
        val columns = chordColumns(segments)
        val endMs = lyricLineEndMs(lines, index)
        val starts = columns.map { column ->
            if (column.chords.isEmpty()) null else lyricTimeAtOffset(line, endMs, column.offset)
        }.toMutableList()
        // opening own-row columns (an intro progression): spread backwards from the first sung moment over the
        // gap before it, so each intro chord gets its moment instead of all landing on the first word
        val firstText = columns.indexOfFirst { it.text.isNotBlank() }
        val openers = columns.indices.filter {
            it < (if (firstText < 0) columns.size else firstText) && columns[it].ownRow && columns[it].chords.isNotEmpty()
        }
        if (openers.size > 1) {
            val sungFrom = if (firstText >= 0) lyricTimeAtOffset(line, endMs, columns[firstText].offset) else line.atMs
            val bound = if (index == 0) 0L else {
                val prev = lines[index - 1]
                (prev.words.maxOfOrNull { it.endMs } ?: (prev.atMs + 1_000L)).coerceAtMost(line.atMs)
            }
            val span = minOf(openers.size * 2_000L, (sungFrom - bound).coerceAtLeast(0L))
            openers.forEachIndexed { k, columnIndex ->
                starts[columnIndex] = sungFrom - span + span * k / openers.size
            }
        }
        columns.forEachIndexed { columnIndex, column ->
            val start = starts[columnIndex] ?: return@forEachIndexed
            // playing order never steps backwards, whatever the sheet or the word times claimed
            out += ChordMoment(index, columnIndex, maxOf(start, out.lastOrNull()?.startMs ?: start))
        }
    }
    return out
}

/** Which moment of [timeline] is sounding at [positionMs]: the last one that has started, or -1 before the first. */
fun activeChordMoment(timeline: List<ChordMoment>, positionMs: Long): Int {
    var lo = 0
    var hi = timeline.size
    while (lo < hi) {
        val mid = (lo + hi) ushr 1
        if (timeline[mid].startMs <= positionMs) lo = mid + 1 else hi = mid
    }
    return lo - 1
}

/**
 * How [lineIndex]'s chords stand at [positionMs]: [CHORDS_AHEAD] while the sounding chord is still before this
 * line (or none has started), [CHORDS_PAST] once it has moved past it, else the sounding column's index — columns
 * before it have been played, columns after it are still to come.
 */
fun lineChordState(timeline: List<ChordMoment>, lineIndex: Int, positionMs: Long): Int {
    val active = activeChordMoment(timeline, positionMs)
    if (active < 0) return CHORDS_AHEAD
    val moment = timeline[active]
    return when {
        moment.lineIndex < lineIndex -> CHORDS_AHEAD
        moment.lineIndex > lineIndex -> CHORDS_PAST
        else -> moment.columnIndex
    }
}

const val CHORDS_AHEAD = -1
const val CHORDS_PAST = -2

// How hard a chord is under the fingers, roughly: the open shapes every beginner learns first are cheap, a barre
// is dear, an altered or extended chord dearer still. Only the comparison between versions matters, not the unit.
private val OPEN_CHORD_COST = mapOf(
    "C" to 1, "G" to 1, "D" to 1, "A" to 1, "E" to 1, "Am" to 1, "Em" to 1, "Dm" to 1,
    "A7" to 2, "D7" to 2, "E7" to 2, "G7" to 2, "Am7" to 2, "Em7" to 2, "Dm7" to 2,
    "Cmaj7" to 2, "Fmaj7" to 2, "Asus2" to 2, "Asus4" to 2, "Dsus2" to 2, "Dsus4" to 2, "Esus4" to 2,
    "Cadd9" to 2, "G6" to 2, "C7" to 3, "B7" to 3, "Gmaj7" to 3, "Amaj7" to 3, "Dmaj7" to 3, "Emaj7" to 3,
    "Csus2" to 3, "Csus4" to 3, "Gsus2" to 3, "Gsus4" to 3, "Esus2" to 3,
    "Gadd9" to 3, "Eadd9" to 3, "Aadd9" to 3, "Dadd9" to 3,
    "G/B" to 2, "C/E" to 2, "C/G" to 2, "D/A" to 2, "D/F#" to 3, "Am/G" to 3, "F/A" to 3, "A/C#" to 4, "E/G#" to 4,
)

/** How hard [chord] is to play: 1 for an open shape, up to about 12 for a barre with alterations. "N.C." costs nothing. */
fun chordDifficulty(chord: String): Int {
    val parsed = parseChord(chord) ?: return if (chord.trim().equals("N.C.", true)) 0 else 6
    OPEN_CHORD_COST[chord.trim()]?.let { return it }
    val suffix = parsed.suffix
    val root = parsed.rootName
    var cost = when {
        "dim" in suffix -> 9
        "aug" in suffix -> 8
        // a minor outside Am, Em, Dm is a barre wherever it sits
        suffix.startsWith("m") && !suffix.startsWith("maj") -> 7
        root.length > 1 -> 8 // a sharp or flat root is a barre shape
        root == "F" -> 6 // the first barre everyone learns, still a barre
        root == "B" -> 7
        else -> 3 // a C, G, D, A or E shape with a suffix the open table does not know
    }
    if ("m7b5" in suffix || "b5" in suffix || "#5" in suffix || "b9" in suffix || "#9" in suffix) cost += 4
    if ("11" in suffix || "13" in suffix || "/9" in suffix) cost += 3
    if ("add9" in suffix) cost += 2 else if (suffix.endsWith("9")) cost += 2
    if ("maj7" in suffix && cost < 6) cost += 1
    if ("sus" in suffix && cost < 6) cost += 1
    // a bass note that is not the root is one more finger to find, unless it is one of the common walks above
    if (parsed.bass != null && parsed.bass != parsed.root) cost += 3
    return cost
}

/**
 * The easier way to play the same song: put a capo on fret [capo] and play shapes shifted by [shapeShift]
 * semitones, so shape plus capo sounds exactly the sheet's chords. [score] is the shapes' total difficulty,
 * [originalScore] the sheet's own; [easier] says the capo version really is easier, not just different.
 */
data class EasyChordVersion(val capo: Int, val shapeShift: Int, val score: Int, val originalScore: Int, val easier: Boolean)

/**
 * The easiest capo version of a sheet's [chords] (capo 0 to 7), keeping the sounding key: the shapes move down by
 * the capo, so what rings out is still the song as written. Every distinct chord counts once, plus a point per
 * distinct chord — fewer shapes to learn is easier — and a high capo is charged a little, so a capo is only
 * suggested when the shapes it buys are worth it. When nothing beats the sheet as written, capo 0 comes back.
 */
fun easyChordVersion(chords: Collection<String>): EasyChordVersion {
    val distinct = chords.map { it.trim() }.filter { parseChord(it) != null }.distinct()
    fun score(shift: Int) = distinct.sumOf { chordDifficulty(transposeChord(it, shift)) } + distinct.size
    val original = score(0)
    var bestCapo = 0
    var bestTotal = original
    for (capo in 1..7) {
        val total = score(-capo) + capo / 3
        if (total < bestTotal) {
            bestTotal = total
            bestCapo = capo
        }
    }
    val best = score(-bestCapo)
    return EasyChordVersion(bestCapo, -bestCapo, best, original, bestCapo > 0 && best < original)
}

/**
 * How a chord is fingered on a guitar: [frets] per string from the low E to the high e — -1 not played, 0 open,
 * else the fret pressed. [baseFret] is the first fret a diagram shows (1 with the nut), [barreFret] the fret one
 * finger bars across, when there is one.
 */
data class ChordDiagram(val frets: List<Int>, val baseFret: Int, val barreFret: Int?) {
    /** Fret rows a diagram needs: at least four, more for a shape that stretches. */
    val rows: Int get() = maxOf(4, (frets.maxOrNull() ?: baseFret) - baseFret + 1)
}

// The open shapes as every chord chart draws them, low E first: -1 muted, 0 open.
private val OPEN_SHAPES = mapOf(
    "C" to listOf(-1, 3, 2, 0, 1, 0), "Cmaj7" to listOf(-1, 3, 2, 0, 0, 0), "C7" to listOf(-1, 3, 2, 3, 1, 0),
    "Cadd9" to listOf(-1, 3, 2, 0, 3, 3), "Csus2" to listOf(-1, 3, 0, 0, 3, 3), "Csus4" to listOf(-1, 3, 3, 0, 1, 1),
    "G" to listOf(3, 2, 0, 0, 0, 3), "G7" to listOf(3, 2, 0, 0, 0, 1), "Gmaj7" to listOf(3, 2, 0, 0, 0, 2),
    "G6" to listOf(3, 2, 0, 0, 0, 0), "Gadd9" to listOf(3, 2, 0, 2, 0, 3),
    "Gsus2" to listOf(3, 0, 0, 0, 3, 3), "Gsus4" to listOf(3, 3, 0, 0, 1, 3),
    "D" to listOf(-1, -1, 0, 2, 3, 2), "Dm" to listOf(-1, -1, 0, 2, 3, 1), "D7" to listOf(-1, -1, 0, 2, 1, 2),
    "Dmaj7" to listOf(-1, -1, 0, 2, 2, 2), "Dm7" to listOf(-1, -1, 0, 2, 1, 1),
    "Dsus2" to listOf(-1, -1, 0, 2, 3, 0), "Dsus4" to listOf(-1, -1, 0, 2, 3, 3), "Dadd9" to listOf(-1, -1, 0, 2, 5, 2),
    "A" to listOf(-1, 0, 2, 2, 2, 0), "Am" to listOf(-1, 0, 2, 2, 1, 0), "A7" to listOf(-1, 0, 2, 0, 2, 0),
    "Amaj7" to listOf(-1, 0, 2, 1, 2, 0), "Am7" to listOf(-1, 0, 2, 0, 1, 0),
    "Asus2" to listOf(-1, 0, 2, 2, 0, 0), "Asus4" to listOf(-1, 0, 2, 2, 3, 0), "Aadd9" to listOf(-1, 0, 2, 4, 2, 0),
    "E" to listOf(0, 2, 2, 1, 0, 0), "Em" to listOf(0, 2, 2, 0, 0, 0), "E7" to listOf(0, 2, 0, 1, 0, 0),
    "Emaj7" to listOf(0, 2, 1, 1, 0, 0), "Em7" to listOf(0, 2, 0, 0, 0, 0),
    "Esus4" to listOf(0, 2, 2, 2, 0, 0), "Esus2" to listOf(0, 2, 4, 4, 0, 0), "Eadd9" to listOf(0, 2, 4, 1, 0, 0),
    "F" to listOf(1, 3, 3, 2, 1, 1), "Fmaj7" to listOf(-1, -1, 3, 2, 1, 0), "Fm" to listOf(1, 3, 3, 1, 1, 1),
    "F7" to listOf(1, 3, 1, 2, 1, 1), "Fsus4" to listOf(1, 3, 3, 3, 1, 1), "Fadd9" to listOf(-1, -1, 3, 2, 1, 3),
    "B7" to listOf(-1, 2, 1, 2, 0, 2), "Bm" to listOf(-1, 2, 4, 4, 3, 2), "B" to listOf(-1, 2, 4, 4, 4, 2),
    "G/B" to listOf(-1, 2, 0, 0, 0, 3), "C/E" to listOf(0, 3, 2, 0, 1, 0), "D/F#" to listOf(2, 0, 0, 2, 3, 2),
    "Am/G" to listOf(3, 0, 2, 2, 1, 0), "C/G" to listOf(3, 3, 2, 0, 1, 0), "F/A" to listOf(-1, 0, 3, 2, 1, 1),
    "A/C#" to listOf(-1, 4, 2, 2, 2, 0), "E/G#" to listOf(4, 2, 2, 1, 0, 0), "D/A" to listOf(-1, 0, 0, 2, 3, 2),
    "Am/E" to listOf(0, 0, 2, 2, 1, 0), "G/F#" to listOf(2, 2, 0, 0, 0, 3), "C/B" to listOf(-1, 2, 2, 0, 1, 0),
    "D/C" to listOf(-1, 3, 0, 2, 3, 2), "Em/B" to listOf(-1, 2, 2, 0, 0, 0), "Bb/D" to listOf(-1, 5, 3, 3, 3, -1),
)

// Movable shapes, as fret offsets from the barre fret f. The E shape's root sits on the low E string, the A
// shape's on the A string; sliding either up the neck gives every root. -1 is a string left out.
private fun eShape(suffix: String, f: Int): List<Int>? = when (suffix) {
    "" -> listOf(f, f + 2, f + 2, f + 1, f, f)
    "m" -> listOf(f, f + 2, f + 2, f, f, f)
    "7" -> listOf(f, f + 2, f, f + 1, f, f)
    "maj7" -> listOf(f, f + 2, f + 1, f + 1, f, f)
    "m7" -> listOf(f, f + 2, f, f, f, f)
    "6" -> listOf(f, f + 2, f + 2, f + 1, f + 2, f)
    "m6" -> listOf(f, f + 2, f + 2, f, f + 2, f)
    "9" -> listOf(f, f + 2, f, f + 1, f, f + 2)
    "sus4", "sus" -> listOf(f, f + 2, f + 2, f + 2, f, f)
    "sus2" -> listOf(f, f + 2, f + 2, f - 1, f, f)
    "add9" -> listOf(f, f + 2, f + 4, f + 1, f, f)
    "aug" -> listOf(f, f - 1, f + 2, f + 1, f + 1, f)
    "5" -> listOf(f, f + 2, f + 2, -1, -1, -1)
    else -> null
}

private fun aShape(suffix: String, f: Int): List<Int>? = when (suffix) {
    "" -> listOf(-1, f, f + 2, f + 2, f + 2, f)
    "m" -> listOf(-1, f, f + 2, f + 2, f + 1, f)
    "7" -> listOf(-1, f, f + 2, f, f + 2, f)
    "maj7" -> listOf(-1, f, f + 2, f + 1, f + 2, f)
    "m7" -> listOf(-1, f, f + 2, f, f + 1, f)
    "6" -> listOf(-1, f, f + 2, f + 2, f + 2, f + 2)
    "m6" -> listOf(-1, f, f + 2, f + 2, f + 1, f + 2)
    "sus4", "sus" -> listOf(-1, f, f + 2, f + 2, f + 3, f)
    "sus2" -> listOf(-1, f, f + 2, f + 2, f, f)
    "add9" -> listOf(-1, f, f - 1, -1, f, f)
    "dim" -> listOf(-1, f, f + 1, f + 2, f + 1, -1)
    "5" -> listOf(-1, f, f + 2, f + 2, -1, -1)
    else -> null
}

private val STRING_NOTES = listOf(4, 9, 2, 7, 11, 4) // E A D G B e, as pitch classes

private fun diagramOf(frets: List<Int>): ChordDiagram {
    val pressed = frets.filter { it > 0 }
    val base = if (frets.any { it == 0 } || (pressed.minOrNull() ?: 1) <= 1) 1 else pressed.min()
    // a barre is the lowest pressed fret held across at least two strings with nothing open or muted inside it
    val lowest = pressed.minOrNull()
    val barre = lowest?.takeIf { fret ->
        val held = frets.indices.filter { frets[it] == fret }
        held.size >= 2 && frets.none { it == 0 } && (held.first()..held.last()).all { frets[it] >= fret }
    }
    return ChordDiagram(frets, base, barre)
}

/**
 * How [chord] is fingered, from the open shapes and the two movable barre shapes — major, minor, 7, maj7, m7, 6,
 * sus2, sus4, add9, dim, aug and power chords, in any key, plus a slash bass when it fits under the shape. Null
 * when there is no honest diagram to show (an extension like 13, a half-diminished, "N.C."), rather than a guess.
 */
fun chordDiagram(chord: String): ChordDiagram? {
    val name = chord.trim()
    OPEN_SHAPES[name]?.let { return diagramOf(it) }
    val parsed = parseChord(name) ?: return null
    if (parsed.bass != null && parsed.bass != parsed.root) {
        val main = chordDiagram(name.substringBefore('/')) ?: return null
        return withBass(main, parsed.bass)
    }
    // the same shape in the position nearest the nut, E shape or A shape, whichever sits lower
    val eFret = ((parsed.root - STRING_NOTES[0]) % 12 + 12) % 12
    val aFret = ((parsed.root - STRING_NOTES[1]) % 12 + 12) % 12
    val candidates = listOfNotNull(
        eShape(parsed.suffix, eFret)?.let { it to eFret },
        aShape(parsed.suffix, aFret)?.let { it to aFret },
    ).filter { (frets, _) -> frets.all { it >= -1 } && frets.any { it > 0 } }
    val (frets, _) = candidates.minByOrNull { it.second } ?: return null
    return diagramOf(frets)
}

/** [main] with [bass] as its lowest note, when the bass fits on a spare low string or already sounds there. */
private fun withBass(main: ChordDiagram, bass: Int): ChordDiagram? {
    val frets = main.frets.toMutableList()
    for (string in 0..1) {
        val sounding = frets[string]
        if (sounding >= 0 && (STRING_NOTES[string] + sounding) % 12 == bass) {
            for (below in 0 until string) frets[below] = -1
            return diagramOf(frets)
        }
        if (sounding <= 0) {
            val needed = ((bass - STRING_NOTES[string]) % 12 + 12) % 12
            val window = main.baseFret..(main.baseFret + 3)
            val fret = listOf(needed, needed + 12).firstOrNull { it == 0 || it in window } ?: continue
            for (below in 0 until string) frets[below] = -1
            frets[string] = fret
            return diagramOf(frets)
        }
    }
    return null
}
