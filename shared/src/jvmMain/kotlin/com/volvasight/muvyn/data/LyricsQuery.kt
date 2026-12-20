package com.volvasight.muvyn.data

/**
 * The name a lyrics site has filed a song under, from the name YouTube gave it. Taken off: credits and packaging
 * ("(feat. X)", "(Official Video)", "| OFFICIAL VIDEO", a leading "Artist - "). Left on: anything that names another
 * recording ("(Remix)", "(Live)", "(Acoustic)", "(Sped Up)"), because lyrics for the wrong recording are worse than none.
 * Inspired by BitChord's lyrics search.
 */
fun titleForLyrics(title: String, artist: String = ""): String {
    var name = title.replace(HASHTAGS, " ")
    TITLE_NOISE.forEach { name = it.replace(name, " ") }
    name = name.replace(SPACES, " ").trim().trimEnd(',', '-', '–', '—').trim()
    // "Artist - Song": the part before the dash is dropped only when it names the artist. Done before a trailing
    // "feat. X" is cut, so "Artist feat. Other - Song" keeps the song
    val dash = name.indexOf(" - ")
    if (dash > 0) {
        val words = artist.lowercase().split(NOT_WORD).filter { it.length >= 3 }
        val left = name.substring(0, dash).lowercase().split(NOT_WORD)
        val right = name.substring(dash + 3).lowercase().split(NOT_WORD)
        // and "Song - Artist", the other way round, loses the artist after the dash
        if (words.any { it in left }) name = name.substring(dash + 3).trim()
        else if (words.any { it in right }) name = name.substring(0, dash).trim()
    }
    name = TRAILING_FEAT.replace(name, " ").replace(SPACES, " ").trim().trimEnd(',', '-', '–', '—').trim()
    return name.ifBlank { title.trim() }
}

/**
 * "Artist - Song" from a channel named after neither (a fan channel called "SLOWED"): the song and the artist as the
 * title gives them, else null. Tried only when the channel's name finds nothing.
 */
fun artistInTitle(title: String, artist: String): Pair<String, String>? {
    val name = titleForLyrics(title, artist)
    val dash = name.indexOf(" - ").takeIf { it > 0 } ?: return null
    return name.substring(dash + 3).trim().ifEmpty { return null } to name.substring(0, dash).trim()
}

/**
 * A music-video upload's title as a lyrics site files it: [titleForLyrics], plus the packaging video
 * uploads add without brackets — "KALA – Stone Never Polished | Dark Cinematic…" is "Stone Never
 * Polished", "Song Official Music Video 4K" is "Song". En/em dashes count as the artist dash, and a
 * quoted title loses its quotes. Lyrics only: the shown title never changes, and the chord lookup
 * keeps its own cleaning.
 */
fun videoTitleForLyrics(title: String, artist: String = ""): String {
    // everything after a pipe is the uploader's packaging, as in titleForLyrics; cut it first so a
    // marker before the pipe ("Song Official Video | Artist") is at the end where it can come off
    var name = title.substringBefore('|').replace(DASHES, " - ")
    repeat(3) { name = TRAILING_PACKAGING.replace(name, " ") }
    name = titleForLyrics(name, artist)
    // Artist - "Song": the quotes are packaging too, but only a matching pair around the whole title
    if (name.length > 2 && name.first() in QUOTES && name.last() in QUOTES) name = name.substring(1, name.length - 1).trim()
    return name.ifBlank { title.trim() }
}

/** [artistInTitle] for a music-video upload, whose dash may be an en dash: "KALA – Stone…" from another channel. */
fun artistInVideoTitle(title: String, artist: String): Pair<String, String>? {
    val name = videoTitleForLyrics(title, artist)
    val dash = name.indexOf(" - ").takeIf { it > 0 } ?: return null
    return name.substring(dash + 3).trim().ifEmpty { return null } to name.substring(0, dash).trim()
}

/**
 * The song a live station names in its stream metadata ("Artist - Title", also with an en dash or a
 * pipe), as title to artist, cleaned the way a lyrics lookup wants them. Null when the station names
 * no song, or names it without an artist: a title alone could be another song with the same name, and
 * no lyrics are better than the wrong song's.
 */
fun radioSong(onAir: String?): Pair<String, String>? {
    val raw = onAir?.trim()?.takeIf { it.isNotEmpty() && !it.contains("http", ignoreCase = true) } ?: return null
    val split = RADIO_SPLIT.find(raw) ?: return null
    val artist = artistForLyrics(raw.substring(0, split.range.first).trim())
    val title = videoTitleForLyrics(raw.substring(split.range.last + 1).trim(), artist)
    if (artist.isBlank() || title.isBlank() || title.equals(artist, ignoreCase = true)) return null
    return title to artist
}

/** The artist without YouTube's channel labels: "Nella Kharisma Official" and "Artist - Topic" become the artist. */
fun artistForLyrics(artist: String): String =
    artist.removeSuffix(" - Topic").replace(ARTIST_LABEL, "").trim().ifBlank { artist.trim() }

/**
 * The artist's core name, without the label a channel trails: "KALA Music" is filed as "KALA" on the
 * lyrics sites, "X Records" as "X". Null when there is no such label to take off, so it is only ever
 * an extra naming to try after the channel's own name, never a replacement for it.
 */
fun coreArtist(artist: String): String? =
    ARTIST_CORE.replace(artistForLyrics(artist), "").trim().takeIf { it.isNotEmpty() && !it.equals(artistForLyrics(artist), ignoreCase = true) }

private val SPACES = Regex("""\s+""")
private val NOT_WORD = Regex("""[^\p{L}\p{N}]+""")
private val ARTIST_CORE = Regex("""\\s+\\b(music|records?|entertainment|official|vevo)\\s*$""", RegexOption.IGNORE_CASE)
private val ARTIST_LABEL = Regex("""\s*[-–|]?\s*\b(official(\s+(channel|artist))?|vevo)\s*$""", RegexOption.IGNORE_CASE)
private val HASHTAGS = Regex("""\s#[\p{L}\p{N}_]+""")
private val TRAILING_FEAT = Regex("""\s+(feat|ft|featuring)\.?\s+.*$""", RegexOption.IGNORE_CASE)
private val DASHES = Regex("""\s+[–—―]\s+""")
private val QUOTES = charArrayOf('"', '“', '”', '‘', '’', '\'')
/** A station's "Artist - Title" separator: hyphen, en/em dash or pipe, always spaced. */
private val RADIO_SPLIT = Regex("""\s+[-–—|]\s+""")
/** Packaging a video upload trails without brackets: "Song Official Music Video", "Song - Lyrics", "Song 4K". */
private val TRAILING_PACKAGING = Regex(
    """\s*[-–—]?\s*\b(official\s+(music\s+|lyric\s+|lyrics\s+)?(video|audio|visualizer)|music\s+video|lyric\s+video|video\s+musik\s+resmi|audio\s+resmi|visualizer|full\s+song|with\s+lyrics|4k|8k|hd|hq)\s*$""" +
        """|\s+[-–—]\s*(official\s*)?(lyrics?|video|audio|m/?v)\s*$""",
    RegexOption.IGNORE_CASE,
)
private val TITLE_NOISE = listOf(
    Regex("""\s*[(\[]\s*(feat|ft|featuring|with)\b[^)\]]*[)\]]""", RegexOption.IGNORE_CASE),
    Regex("""\s*[(\[]\s*(official\s*)?(music\s*)?(video|audio|visuali[sz]er|lyrics?\s*video|lyrics?|m/?v|hd|hq|4k|full\s*song)\s*[)\]]""", RegexOption.IGNORE_CASE),
    Regex("""\s*[(\[]\s*official\s*[)\]]""", RegexOption.IGNORE_CASE),
    // everything after a pipe is the uploader's packaging: "Song | Official Video | Artist"
    Regex("""\s*[|｜].*$"""),
)
