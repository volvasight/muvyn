package com.volvasight.muvyn.data.source

import com.volvasight.muvyn.data.AppVersion
import com.volvasight.muvyn.data.HttpCaps
import com.volvasight.muvyn.data.ResponseTooLarge
import com.volvasight.muvyn.data.stringCapped
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * A server the listener added by its link, asked for a lossless copy of the song alongside Monochrome.
 * [key] is short and filename-safe: it ends the origin, and the desktop keeps copies with the origin as the extension.
 */
data class AddOn(
    val key: String, val base: String, val name: String, val version: String = "", val on: Boolean = true, val wifiOnly: Boolean = false,
    /** The quality names its manifest offers, as written there; empty when it says none. Asked highest first, see [addOnQualityOrder]. */
    val qualities: List<String> = emptyList(),
) {
    val origin get() = "addon-$key"
}

/** Why a link can't be added. [hint] is the sentence after it, for the listener. */
enum class AddOnProblem(val text: String, val hint: String) {
    NOT_AN_ADD_ON("Not an add-on link", "Check that you copied the whole link."),
    MISSING("Missing search or stream", "This add-on can't find or play songs, so MUVYN can't use it."),
    BITCHORD_ONLY("Only works in the official BitChord app", "This add-on needs BitChord's own sign-in, so MUVYN can't use it."),
    NOT_SAFE("Use an https link", "Plain http only works for a server on your home network."),
    UNREACHABLE("Couldn't reach it. Check the link.", ""),
}

class AddOnRefused(val problem: AddOnProblem) : Exception(problem.text)

/** The add-on's address however it was pasted (spaces, `/manifest.json`, a slash at the end), or null when it can't be one. */
fun addOnBase(link: String): String? {
    val base = link.trim().trimEnd('/').removeSuffix("/manifest.json").trimEnd('/')
    val url = base.toHttpUrlOrNull() ?: return null
    // no sign-in details, query or fragment: the base is only ever a place paths are added to
    if (url.username.isNotEmpty() || url.password.isNotEmpty() || url.query != null || url.fragment != null) return null
    if (url.scheme == "http" && !isHomeHost(url.host)) return null
    return base
}

/** The host (and port, when it isn't the usual one) an add-on is asked at, for showing the listener where it points. */
val AddOn.host: String
    get() = base.toHttpUrlOrNull()?.let { if (it.port == if (it.scheme == "https") 443 else 80) it.host else "${it.host}:${it.port}" } ?: base

/**
 * This add-on checked again against the rules for adding one by hand, or null when it breaks them: an https address
 * (plain http only at home), a short filename-safe key, a name. Reading stored add-ons and restoring a backup both
 * go through here, so a value that never passed the add-by-hand checks can't slip in either way.
 */
fun AddOn.validated(): AddOn? {
    if (!KEY.matches(key)) return null
    val checkedBase = addOnBase(base) ?: return null
    return copy(
        base = checkedBase, name = name.trim().take(200).ifEmpty { key }, version = version.trim().take(50),
        qualities = qualities.map { it.trim().take(40) }.filter { it.isNotEmpty() }.distinct().take(8),
    )
}

private val KEY = Regex("[a-z0-9]([a-z0-9-]{0,22}[a-z0-9])?")

/** Plain http is fine only inside the home network, where nobody else sits between. */
private fun isHomeHost(host: String): Boolean {
    if (host == "localhost" || host.endsWith(".local")) return true
    val n = host.split('.').mapNotNull { it.toIntOrNull() }.takeIf { it.size == 4 } ?: return false
    return n[0] == 10 || n[0] == 127 || (n[0] == 192 && n[1] == 168) || (n[0] == 172 && n[1] in 16..31)
}

/** A short safe key from the manifest's [id], with `-2`, `-3`… when one of the [taken] keys has it. */
fun addOnKey(id: String, taken: Set<String>): String {
    val slug = id.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').take(24).trim('-').ifEmpty { "addon" }
    if (slug !in taken) return slug
    var n = 2
    while (true) {
        val k = slug.take(24 - "-$n".length).trimEnd('-') + "-$n"
        if (k !in taken) return k
        n++
    }
}

/** The User-Agent add-ons see: the app and its version, nothing about the listener. */
internal fun addOnUserAgent() = "MUVYN/${AppVersion.name}"

/** Reads the add-on behind [link]; throws [AddOnRefused] with the reason when it can't be used. */
suspend fun readAddOn(client: OkHttpClient, link: String, taken: Set<String>): AddOn {
    val base = addOnBase(link) ?: throw AddOnRefused(
        if (link.trim().startsWith("http://", ignoreCase = true) && link.trim().toHttpUrlOrNull() != null) AddOnProblem.NOT_SAFE else AddOnProblem.NOT_AN_ADD_ON,
    )
    val request = Request.Builder().url("$base/manifest.json").header("User-Agent", addOnUserAgent()).build()
    val body = try {
        client.guardedForAddOn(base.toHttpUrl()).newBuilder().callTimeout(10, TimeUnit.SECONDS).build().newCall(request).read { r ->
            if (r.isSuccessful) r.body!!.stringCapped(HttpCaps.SMALL_BYTES, "the add-on") else throw AddOnRefused(AddOnProblem.NOT_AN_ADD_ON)
        }
    } catch (_: ResponseTooLarge) { throw AddOnRefused(AddOnProblem.NOT_AN_ADD_ON) } catch (_: IOException) { throw AddOnRefused(AddOnProblem.UNREACHABLE) }
    val m = runCatching { JSONObject(body) }.getOrNull() ?: throw AddOnRefused(AddOnProblem.NOT_AN_ADD_ON)
    // an add-on that asks for BitChord's own sign-in can only ever answer inside that app; say so plainly
    // instead of adding it and letting every song quietly fail
    fun bitchordAuth(o: JSONObject?) = o != null && (o.optBoolean("bitchordAuth") || o.optString("bitchordAuth").equals("true", true))
    if (bitchordAuth(m) || bitchordAuth(m.optJSONObject("behaviorHints"))) throw AddOnRefused(AddOnProblem.BITCHORD_ONLY)
    val id = m.optString("id").ifEmpty { throw AddOnRefused(AddOnProblem.NOT_AN_ADD_ON) }
    val res = m.optJSONArray("resources") ?: JSONArray()
    // resources come as plain names or as objects with a name, depending on who wrote the add-on
    val names = List(res.length()) { i -> res.optJSONObject(i)?.optString("name") ?: res.optString(i) }.toSet()
    if ("search" !in names || "stream" !in names) throw AddOnRefused(AddOnProblem.MISSING)
    val qualities = m.optJSONArray("qualities")?.let { q -> List(q.length()) { q.optString(it) } }.orEmpty()
    return AddOn(addOnKey(id, taken), base, m.optString("name").ifEmpty { id }, m.optString("version"), qualities = qualities).validated()
        ?: throw AddOnRefused(AddOnProblem.NOT_AN_ADD_ON)
}

/**
 * The qualities to ask an add-on for, highest first. When its manifest names them, only those are asked, in
 * hi-res, max, lossless, FLAC order however the manifest listed them; when it names none, the usual hi-res
 * names are tried before plain lossless. At most three: each is another call, and the race's minute is shared.
 */
fun addOnQualityOrder(qualities: List<String>): List<String> {
    if (qualities.isEmpty()) return listOf("HI_RES_LOSSLESS", "max", "LOSSLESS")
    fun rank(q: String): Int {
        val n = q.lowercase().replace(Regex("[^a-z]"), "")
        return when {
            "hires" in n -> 4
            n == "max" || "maximum" in n -> 3
            "lossless" in n -> 2
            "flac" in n -> 1
            else -> 0
        }
    }
    return qualities.sortedByDescending(::rank).take(3)
}
