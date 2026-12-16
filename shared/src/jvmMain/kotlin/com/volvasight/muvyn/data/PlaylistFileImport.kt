package com.volvasight.muvyn.data

import com.volvasight.muvyn.data.source.Song

/** One song from an imported file: a title to look up, a YouTube video already known, or a file on the phone to match. */
data class PlaylistFileEntry(val track: SpotifyTrack, val youtubeId: String? = null, val localPath: String? = null)

/** [skipped]: rows that held no usable song. [capped]: the file held more than [PlaylistFileImport.MAX_ENTRIES] songs. */
data class PlaylistFile(val name: String, val entries: List<PlaylistFileEntry>, val skipped: Int, val capped: Boolean)

/**
 * Reads a playlist file the listener picked: M3U/M3U8 or CSV (the lists other apps export).
 * Defensive throughout: the file is untrusted, so its size, line and field lengths and song count are
 * all capped, and a broken row is skipped rather than failing the whole import.
 */
object PlaylistFileImport {
    /** Bigger than any playlist a person made; the picker refuses a larger file before reading it. */
    const val MAX_BYTES = 2_000_000
    const val MAX_ENTRIES = 1_000
    private const val MAX_CHARS = 2_000_000
    private const val MAX_LINES = 20_000
    private const val MAX_ROWS = 10_000
    private const val MAX_LINE = 4_096
    private const val MAX_FIELD = 300
    private const val MAX_COLS = 32
    private const val MAX_DURATION_SEC = 6L * 60 * 60

    /** The playlist in [text], read as M3U or CSV by [fileName]'s ending, or by its contents when that says nothing. */
    fun parse(fileName: String, text: String): PlaylistFile {
        val body = text.removePrefix("\uFEFF").take(MAX_CHARS)
        val ext = fileName.substringAfterLast('.', "").lowercase()
        val m3u = ext == "m3u" || ext == "m3u8" || (ext != "csv" && ext != "tsv" && looksM3u(body))
        return if (m3u) parseM3u(fileName, body) else parseCsv(fileName, body)
    }

    private fun looksM3u(body: String): Boolean {
        val head = body.take(2_000)
        return head.lineSequence().any { val l = it.trim(); l.startsWith("#EXTM3U") || l.startsWith("#EXTINF") }
    }

    /** The playlist's name from the file's: "my_songs.m3u" becomes "my songs". */
    private fun nameFromFile(fileName: String): String =
        clean(fileName.substringAfterLast('/').substringAfterLast('\\').substringBeforeLast('.').replace('_', ' '))
            .take(80).ifEmpty { "Imported playlist" }

    /** Trimmed, control characters gone, never longer than a song title has any business being. */
    private fun clean(s: String): String =
        s.filter { !it.isISOControl() || it == ' ' }.trim().take(MAX_FIELD).trim()

    /** "Artist - Title" split in two; a label with no dash is all title. */
    private fun splitArtistTitle(label: String): Pair<String, String> {
        for (dash in listOf(" - ", " – ", " — ")) {
            val i = label.indexOf(dash)
            if (i > 0) return clean(label.substring(0, i)) to clean(label.substring(i + dash.length))
        }
        return "" to clean(label)
    }

    /** The video id in a YouTube address (watch, short, embed, live or youtu.be), or null for anything else. */
    fun youtubeIdIn(text: String): String? {
        val t = text.trim()
        val id = Regex("""youtu\.be/([A-Za-z0-9_-]{11})(?![A-Za-z0-9_-])""").find(t)?.groupValues?.get(1)
            ?: Regex("""youtube(?:-nocookie)?\.com/(?:shorts|embed|live|v)/([A-Za-z0-9_-]{11})(?![A-Za-z0-9_-])""").find(t)?.groupValues?.get(1)
            ?: Regex("""youtube(?:-nocookie)?\.com/watch\?(?:[^#\s]*&)?v=([A-Za-z0-9_-]{11})(?![A-Za-z0-9_-])""").find(t)?.groupValues?.get(1)
        return id
    }

    // ---- M3U ----

    fun parseM3u(fileName: String, text: String): PlaylistFile {
        var name = nameFromFile(fileName)
        val entries = mutableListOf<PlaylistFileEntry>()
        var skipped = 0
        var capped = false
        fun add(e: PlaylistFileEntry) {
            // a title of pure punctuation is a broken row, not a song (a known YouTube address needs no title)
            if (e.youtubeId == null && e.track.title.none { it.isLetterOrDigit() }) { skipped++; return }
            if (entries.size < MAX_ENTRIES) entries += e else capped = true
        }
        var pending: SpotifyTrack? = null
        // an #EXTINF whose file line never came: its title can still be looked up
        fun flushPending() { pending?.takeIf { it.title.isNotBlank() }?.let { add(PlaylistFileEntry(it)) }; pending = null }

        for (raw in text.removePrefix("\uFEFF").take(MAX_CHARS).lineSequence().take(MAX_LINES)) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            when {
                line.startsWith("#EXTINF", ignoreCase = true) -> {
                    flushPending()
                    pending = extinf(line.take(MAX_LINE)) ?: run { skipped++; null }
                }
                line.startsWith("#PLAYLIST:", ignoreCase = true) ->
                    clean(line.substringAfter(':')).take(80).takeIf { it.isNotEmpty() }?.let { name = it }
                line.startsWith("#") -> Unit // #EXTM3U and friends: nothing a song needs
                line.length > MAX_LINE -> { skipped++; pending = null }
                else -> {
                    val yt = youtubeIdIn(line)
                    val known = pending
                    when {
                        yt != null -> add(PlaylistFileEntry(known ?: SpotifyTrack("", "", 0), youtubeId = yt))
                        line.startsWith("http://", true) || line.startsWith("https://", true) ->
                            // some other site's stream: only its #EXTINF title can be used, by looking the song up
                            if (known != null && known.title.isNotBlank()) add(PlaylistFileEntry(known)) else skipped++
                        else -> {
                            val fromName = trackFromFileName(line)
                            val track = when {
                                known != null && known.title.isNotBlank() -> known
                                fromName != null -> fromName.copy(durationSec = known?.durationSec ?: 0)
                                else -> null
                            }
                            if (track == null) skipped++ else add(PlaylistFileEntry(track, localPath = line))
                        }
                    }
                    pending = null
                }
            }
        }
        flushPending()
        return PlaylistFile(name, entries, skipped, capped)
    }

    /** `#EXTINF:213,Artist - Title` (attributes may sit between the length and the comma); null when there is no comma. */
    private fun extinf(line: String): SpotifyTrack? {
        val rest = line.substringAfter(':', "")
        var comma = -1
        var quoted = false
        for (i in rest.indices) {
            when (rest[i]) {
                '"' -> quoted = !quoted
                ',' -> if (!quoted) { comma = i; break }
            }
        }
        if (comma < 0) return null
        val seconds = rest.substring(0, comma).trim().substringBefore(' ').toDoubleOrNull()?.toLong() ?: 0
        val (artist, title) = splitArtistTitle(rest.substring(comma + 1))
        return SpotifyTrack(title, artist, if (seconds in 1..MAX_DURATION_SEC) seconds else 0)
    }

    /** "Music/Dewa 19 - Kangen.mp3" as a song; null when the file name holds nothing. */
    private fun trackFromFileName(path: String): SpotifyTrack? {
        val base = path.substringAfterLast('/').substringAfterLast('\\')
        val stem = if ('.' in base && base.substringAfterLast('.').length <= 5) base.substringBeforeLast('.') else base
        val (artist, title) = splitArtistTitle(clean(stem.replace('_', ' ')))
        return title.takeIf { it.isNotBlank() }?.let { SpotifyTrack(it, artist, 0) }
    }

    /**
     * The song file on this phone an M3U path points at: the same title (and artist, when both are known),
     * or a file name that is the title, or artist and title together. Null when the phone holds no such song.
     */
    fun localMatch(entry: PlaylistFileEntry, local: List<Song>): Song? {
        if (local.isEmpty()) return null
        fun norm(s: String) = s.lowercase().map { if (it.isLetterOrDigit()) it else ' ' }
            .joinToString("").split(' ').filter { it.isNotEmpty() }.joinToString(" ")
        val title = norm(entry.track.title)
        val artist = norm(entry.track.artist)
        val stem = entry.localPath?.let { path ->
            val base = path.substringAfterLast('/').substringAfterLast('\\')
            norm(if ('.' in base && base.substringAfterLast('.').length <= 5) base.substringBeforeLast('.') else base)
        }.orEmpty()
        return local.firstOrNull { s ->
            val lt = norm(s.title)
            val la = norm(s.artist)
            lt.isNotEmpty() && (
                (title.isNotEmpty() && lt == title &&
                    (artist.isEmpty() || la.isEmpty() || la == artist || la.contains(artist) || artist.contains(la))) ||
                    (stem.isNotEmpty() && (stem == lt || stem == "$la $lt" || stem == "$lt $la"))
                )
        }
    }

    // ---- CSV ----

    private val TITLE_COLS = setOf("title", "trackname", "songname", "name", "song", "track", "judul", "lagu", "namalagu", "judullagu")
    private val ARTIST_COLS = setOf("artist", "artists", "artistname", "artistnames", "artis", "penyanyi", "creator", "uploader", "channel", "band", "performer")
    private val DURATION_COLS = setOf("duration", "durationsec", "durationseconds", "length", "durasi")
    private val DURATION_MS_COLS = setOf("durationms", "trackdurationms")
    private val URL_COLS = setOf("url", "link", "youtube", "youtubeurl", "videourl", "uri", "trackuri")

    fun parseCsv(fileName: String, text: String): PlaylistFile {
        val body = text.removePrefix("\uFEFF").take(MAX_CHARS)
        val rows = csvRows(body, delimiterOf(body))
        if (rows.isEmpty()) return PlaylistFile(nameFromFile(fileName), emptyList(), 0, false)

        fun key(cell: String) = cell.lowercase().filter { it.isLetterOrDigit() }
        val head = rows.first().map(::key)
        val hasHeader = head.any { it in TITLE_COLS }
        val titleCol = if (hasHeader) head.indexOfFirst { it in TITLE_COLS } else 0
        val artistCol = if (hasHeader) head.indexOfFirst { it in ARTIST_COLS } else 1
        val durationCol = if (hasHeader) head.indexOfFirst { it in DURATION_COLS } else -1
        val durationMsCol = if (hasHeader) head.indexOfFirst { it in DURATION_MS_COLS } else -1
        val urlCol = if (hasHeader) head.indexOfFirst { it in URL_COLS } else -1

        val entries = mutableListOf<PlaylistFileEntry>()
        var skipped = 0
        var capped = false
        for (row in if (hasHeader) rows.drop(1) else rows) {
            if (row.all { it.isBlank() }) continue
            fun cell(i: Int) = if (i in row.indices) clean(row[i]) else ""
            var title = cell(titleCol)
            var artist = cell(artistCol)
            val yt = youtubeIdIn(title)
                ?: (if (urlCol >= 0) youtubeIdIn(cell(urlCol)) else null)
                ?: row.firstNotNullOfOrNull { youtubeIdIn(it) }
            if (yt != null && (title.isBlank() || youtubeIdIn(title) != null)) title = ""
            if (yt == null && title.none { it.isLetterOrDigit() }) { skipped++; continue }
            if (artist.isBlank() && title.isNotBlank()) splitArtistTitle(title).let { (a, t) -> artist = a; title = t }
            val seconds = when {
                durationMsCol >= 0 -> ((cell(durationMsCol).toDoubleOrNull() ?: 0.0) / 1000).toLong()
                durationCol >= 0 -> durationOf(cell(durationCol))
                // no header to say which column is the length, so only a clock-shaped cell counts (a year must not)
                else -> row.drop(2).firstNotNullOfOrNull { cell -> durationOf(cell).takeIf { s -> s > 0 && ':' in cell } } ?: 0
            }
            val entry = PlaylistFileEntry(
                SpotifyTrack(title, artist, if (seconds in 1..MAX_DURATION_SEC) seconds else 0),
                youtubeId = yt,
            )
            if (entries.size < MAX_ENTRIES) entries += entry else capped = true
        }
        return PlaylistFile(nameFromFile(fileName), entries, skipped, capped)
    }

    /** Seconds from "3:45", "1:02:03" or a plain number; 0 for anything else. */
    private fun durationOf(s: String): Long {
        val t = s.trim()
        if (t.isEmpty()) return 0
        if (':' in t) {
            val parts = t.split(':')
            if (parts.size !in 2..3) return 0
            var total = 0L
            for (p in parts) {
                val n = p.trim().toLongOrNull() ?: return 0
                if (n < 0 || n > 10_000) return 0
                total = total * 60 + n
            }
            return total
        }
        return t.toDoubleOrNull()?.toLong()?.takeIf { it in 1..MAX_DURATION_SEC } ?: 0
    }

    /** The separator the first line uses most, outside quotes; comma when it uses none (a plain list of titles). */
    private fun delimiterOf(body: String): Char {
        val first = body.lineSequence().firstOrNull { it.isNotBlank() }?.take(MAX_LINE).orEmpty()
        val counts = listOf(';', '\t', ',').associateWith { d ->
            var n = 0; var quoted = false
            for (c in first) when {
                c == '"' -> quoted = !quoted
                c == d && !quoted -> n++
            }
            n
        }
        return counts.maxByOrNull { it.value }?.takeIf { it.value > 0 }?.key ?: ','
    }

    /**
     * Rows of fields, quotes honoured (a quoted field may hold the separator, a doubled quote, even a
     * newline). Lenient about a quote that never closes: what was read is the field. Fields and rows capped.
     */
    private fun csvRows(body: String, delim: Char): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        var row = mutableListOf<String>()
        val field = StringBuilder()
        var quoted = false
        var fieldStart = true
        var i = 0
        fun endField() {
            if (row.size < MAX_COLS) row += field.toString()
            field.setLength(0); fieldStart = true
        }
        fun endRow() { endField(); rows += row; row = mutableListOf() }
        while (i < body.length && rows.size < MAX_ROWS) {
            val c = body[i]
            when {
                quoted -> when {
                    c == '"' && i + 1 < body.length && body[i + 1] == '"' -> { if (field.length < MAX_FIELD) field.append('"'); i++ }
                    c == '"' -> quoted = false
                    else -> if (field.length < MAX_FIELD) field.append(c)
                }
                c == '"' && fieldStart -> { quoted = true; fieldStart = false }
                c == delim -> endField()
                c == '\n' -> endRow()
                c == '\r' -> { if (i + 1 < body.length && body[i + 1] == '\n') i++; endRow() }
                else -> { if (field.length < MAX_FIELD) field.append(c); fieldStart = false }
            }
            i++
        }
        if (field.isNotEmpty() || row.isNotEmpty()) endRow()
        return rows
    }
}
