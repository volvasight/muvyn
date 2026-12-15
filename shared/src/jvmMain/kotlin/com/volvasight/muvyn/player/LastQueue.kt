package com.volvasight.muvyn.player

import com.volvasight.muvyn.data.source.Song
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream

/** What was playing, kept on the phone so the app can pick up where it left off after it was closed. */
data class LastQueue(
    val songs: List<Song>, val index: Int, val positionMs: Long,
    val shuffle: Boolean, val repeatMode: Int, val from: String?,
    /** Smart shuffle was on: its suggested songs are in [songs] (each marked [Song.suggested]). */
    val smart: Boolean = false,
    /** Play order from [index] on, as queue positions, when shuffle was on; null otherwise. */
    val order: List<Int>? = null,
) {
    fun encode(): String = JSONObject()
        .put("index", index).put("positionMs", positionMs).put("shuffle", shuffle).put("repeatMode", repeatMode).put("from", from ?: JSONObject.NULL)
        .put("smart", smart)
        .put("order", order?.let { JSONArray(it) } ?: JSONObject.NULL)
        .put("songs", JSONArray(songs.map {
            JSONObject().put("id", it.id).put("title", it.title).put("artist", it.artist).put("durationSec", it.durationSec)
                .put("thumbnailUrl", it.thumbnailUrl ?: JSONObject.NULL).put("localThumbPath", it.localThumbPath ?: JSONObject.NULL).put("streamUrl", it.streamUrl ?: JSONObject.NULL)
                    .put("artistUrl", it.artistUrl ?: JSONObject.NULL).put("suggested", it.suggested)
        }))
        .toString()

    companion object {
        /** Null for anything unreadable or empty, so a broken file just means a fresh start. */
        fun decode(text: String): LastQueue? = runCatching {
            val o = JSONObject(text)
            val a = o.getJSONArray("songs")
            val songs = (0 until a.length()).map { a.getJSONObject(it) }.map {
                Song(it.getString("id"), it.getString("title"), it.getString("artist"), it.getLong("durationSec"),
                    it.optStringOrNull("thumbnailUrl"), it.optStringOrNull("localThumbPath"), streamUrl = it.optStringOrNull("streamUrl"),
                    artistUrl = it.optStringOrNull("artistUrl"),
                    // files written before suggested/smart/order were kept simply have none of them
                    suggested = it.optBoolean("suggested", false))
            }
            if (songs.isEmpty()) return null
            val index = o.getInt("index").coerceIn(songs.indices)
            // only an order that still fits this queue and starts at the playing song is trusted
            val order = o.optJSONArray("order")?.let { arr -> (0 until arr.length()).map { arr.getInt(it) } }
                ?.takeIf { it.isNotEmpty() && it.first() == index && it.distinct().size == it.size && it.all { i -> i in songs.indices } }
            LastQueue(songs, index, o.getLong("positionMs").coerceAtLeast(0),
                o.getBoolean("shuffle"), o.getInt("repeatMode"), o.optStringOrNull("from"),
                smart = o.optBoolean("smart", false), order = order)
        }.getOrNull()

        private fun JSONObject.optStringOrNull(k: String) = if (isNull(k)) null else optString(k)
    }
}

/**
 * Writes [text] to [file] atomically (temp file in the same folder, then rename), so a reader or a
 * killed app never sees half a queue. A null [text] means the queue is empty: the file is removed,
 * so an emptied queue cannot come back on the next start.
 */
fun writeLastQueue(file: File, text: String?) {
    val tmp = File(file.parentFile, file.name + ".tmp")
    if (text == null) {
        tmp.delete()
        file.delete()
        return
    }
    file.parentFile?.mkdirs()
    FileOutputStream(tmp).use { out ->
        out.write(text.toByteArray(Charsets.UTF_8))
        out.fd.sync()
    }
    if (!tmp.renameTo(file)) {
        // some filesystems refuse to rename over an existing file
        file.delete()
        check(tmp.renameTo(file)) { "could not replace ${file.name}" }
    }
}
