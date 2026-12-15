package com.volvasight.muvyn.data

import com.volvasight.muvyn.data.source.Song
import com.volvasight.muvyn.data.source.isLocal
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * Short playlist links: a playlist is stored on a share server and sent as one link with a 7-character code.
 * MUVYN has no share server of its own yet, so making new links is off (the default [BASE] is a placeholder
 * for a future MUVYN server and must not be written to yet).
 */
object PlaylistLink {
    const val BASE = "https://muvyn.volvasight.workers.dev"

    /** [left] is how many phone files were left out of the link. */
    data class Made(val link: String, val left: Int)

    private val inText = Regex("(?:https?://)?" + Regex.escape(BASE.substringAfter("://")) + "/([0-9a-zA-Z]{7})(?![0-9a-zA-Z])")

    // limits of the share server (share/worker.js)
    private const val MAX_SONGS = 2000
    private const val MAX_NAME = 100
    private const val MAX_TEXT = 200
    private val validCode = Regex("[0-9a-zA-Z]{7}")

    fun codeIn(text: String): String? = inText.find(text)?.groupValues?.get(1)

    /** Hosts that are placeholders or examples, never a real share server: nothing is fetched from them. */
    private val placeholderHosts = setOf(
        BASE.substringAfter("://").substringBefore('/'),
        "example.com", "example.org", "example.net", "example", "placeholder.example",
    )

    /**
     * Whether [base] may be fetched at all: a plain https origin (http only for a loopback dev/test
     * server), no userinfo, path, query or fragment, and not a placeholder/example host. [BASE] is
     * still a placeholder for a server MUVYN does not have yet, so links naming it — shared text,
     * a tapped link, a copied link — are never auto-fetched; they simply do not open.
     */
    internal fun fetchableBase(base: String): Boolean {
        val url = base.trim().trimEnd('/').toHttpUrlOrNull() ?: return false
        val host = url.host.lowercase()
        val loopback = host == "localhost" || host == "127.0.0.1" || host == "::1"
        return (url.scheme == "https" || (url.scheme == "http" && loopback)) &&
            url.username.isEmpty() && url.password.isEmpty() &&
            url.encodedPath == "/" && url.query == null && url.fragment == null &&
            host !in placeholderHosts &&
            !host.endsWith(".example") && !host.endsWith(".example.com") && !host.endsWith(".example.org") && !host.endsWith(".example.net") &&
            !host.endsWith(".invalid") && !host.endsWith(".test") &&
            "placeholder" !in host
    }

    suspend fun make(client: OkHttpClient, name: String, songs: List<Song>, base: String = BASE): Made {
        require(fetchableBase(base)) { "Playlist links are off in MUVYN for now." }
        val (phone, all) = songs.partition { it.isLocal }
        require(all.isNotEmpty()) { "None of these songs have a link." }
        val linkable = all.take(MAX_SONGS)
        val left = phone.size + all.size - linkable.size
        val body = buildJsonObject {
            put("name", name.trim().take(MAX_NAME).trim().ifEmpty { "Playlist" })
            put("songs", buildJsonArray {
                linkable.forEach { add(buildJsonObject { put("id", it.id); put("title", it.title.take(MAX_TEXT)); put("artist", it.artist.take(MAX_TEXT)) }) }
            })
        }.toString().toRequestBody("application/json".toMediaType())
        val code = withContext(Dispatchers.IO) {
            client.newCall(Request.Builder().url("${base.trim().trimEnd('/')}/api/lists").post(body).build()).execute().use {
                if (!it.isSuccessful) throw IOException("The share server answered ${it.code}.")
                // anything but a well-formed answer (e.g. a Wi-Fi login page) reads as a server failure
                val c = try { Json.parseToJsonElement(it.body!!.stringCapped(HttpCaps.SMALL_BYTES, "the share server")).jsonObject["code"]?.jsonPrimitive?.content } catch (e: IllegalArgumentException) { null }
                if (c == null || !validCode.matches(c)) throw IOException("The share server sent an unexpected answer.")
                c
            }
        }
        return Made("${base.trim().trimEnd('/')}/$code", left)
    }

    suspend fun open(client: OkHttpClient, code: String, base: String = BASE): ShareText.Shared? {
        // never fetch a placeholder/example host, and never put an unchecked code in the path
        if (!fetchableBase(base) || !validCode.matches(code)) return null
        return try {
        withContext(Dispatchers.IO) {
            client.newCall(Request.Builder().url("${base.trim().trimEnd('/')}/api/lists/$code").build()).execute().use {
                if (!it.isSuccessful) return@use null
                val json = Json.parseToJsonElement(it.body!!.stringCapped(HttpCaps.LIST_BYTES, "the share server")).jsonObject
                val songs = json["songs"]!!.jsonArray.map { s ->
                    val o = s.jsonObject
                    val id = o["id"]!!.jsonPrimitive.content
                    Song(id, o["title"]!!.jsonPrimitive.content, o["artist"]!!.jsonPrimitive.content, 0, "https://i.ytimg.com/vi/$id/mqdefault.jpg")
                }
                ShareText.Shared(json["name"]!!.jsonPrimitive.content, songs, 0)
            }
        }
        } catch (e: CancellationException) { throw e
        } catch (e: Exception) { null } // any failure (network, bad body) reads as "no such playlist"
    }

    fun message(name: String, count: Int, made: Made) = buildString {
        append("$name · $count ${if (count == 1) "song" else "songs"}\n${made.link}")
        when (made.left) {
            0 -> {}
            1 -> append("\n1 song on your phone isn't in the link.")
            else -> append("\n${made.left} songs on your phone aren't in the link.")
        }
    }
}
