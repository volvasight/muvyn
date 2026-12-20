package com.volvasight.muvyn.data.source

data class Song(
    val id: String,
    val title: String,
    val artist: String,
    val durationSec: Long,
    val thumbnailUrl: String?,
    /** Cover file on the phone, set only for saved songs, so art still shows offline. */
    val localThumbPath: String? = null,
    /** Put in the queue by Smart shuffle, not by the listener. Lives only in the queue, never stored. */
    val suggested: Boolean = false,
    /** Set only for a live radio station: the stream to play. Such a song has no length and is never counted as a listen. */
    val streamUrl: String? = null,
    /** The artist's own channel page, when the listing that found this song carried it. Clicking the artist opens
     *  this channel, never a same-named artist found by searching the name. Null for older or shared songs. */
    val artistUrl: String? = null,
) {
    val url get() = "https://www.youtube.com/watch?v=$id"
}

/**
 * A YouTube cover at the size it is shown, without black bars. Music covers take the size in the URL (160 px for rows,
 * 1080 px for big covers, so a full-width hero isn't an upscale). Video covers default to a 4:3 frame with bars; the
 * 320 px and 720p frames have none. Other URLs pass through.
 */
fun artAt(url: String, large: Boolean): String {
    Regex("^https://i\\.ytimg\\.com/vi/([^/]+)/").find(url)?.let {
        return "https://i.ytimg.com/vi/${it.groupValues[1]}/${if (large) "hq720" else "mqdefault"}.jpg"
    }
    val size = if (large) 1080 else 160
    return url.replace(Regex("=w\\d+-h\\d+"), "=w$size-h$size")
        .replace(Regex("=s\\d+"), "=s$size")
        .replace(Regex("=w\\d+(?=$|[-?])"), "=w$size")
}

fun largeArt(url: String) = artAt(url, large = true)

/**
 * The addresses to try for a cover, best first. A big video cover tries the 1280 px frame before the
 * 720p one, but only a caller that can spot [isPlaceholderArt] may use this: YouTube answers a
 * missing maxres frame with a 120x90 placeholder and a 200, which is why [artAt] alone stays at
 * hq720 for callers (the notification) that can't check what came back.
 */
fun artCandidates(url: String, large: Boolean): List<String> {
    if (large) Regex("^https://i\\.ytimg\\.com/vi/([^/]+)/").find(url)?.let {
        // not every upload has the big frames: a small channel's video may stop at sddefault
        // (640x480, letterboxed) or hqdefault (480x360), and falling straight back to the
        // 320 px mqdefault the listing carried is the blurry hero Kyra saw
        return listOf("maxresdefault", "hq720", "sddefault", "hqdefault").map { name -> "https://i.ytimg.com/vi/${it.groupValues[1]}/$name.jpg" }
    }
    return listOf(artAt(url, large))
}

/** The 120x90 placeholder YouTube serves for a maxres frame the video doesn't have. */
fun isPlaceholderArt(url: String, width: Int, height: Int) = "maxresdefault" in url && width == 120 && height == 90

/** A song from a music file on the phone (id "local:<MediaStore id>"), not from YouTube. */
val Song.isLocal get() = id.startsWith("local:")

/** A live radio station (id "radio:<station id>"), not a song: no length, no saving, not in history or stats. */
fun isRadioId(id: String?) = id != null && id.startsWith("radio:")

val Song.isRadio get() = isRadioId(id)
