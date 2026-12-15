package com.volvasight.muvyn.data.source

import com.volvasight.muvyn.data.HttpCaps
import com.volvasight.muvyn.data.Prefs
import com.volvasight.muvyn.data.stringCapped
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException

/**
 * The playback pass Monochrome's lossless server asks for on every request, got the way Monochrome's own Android app does:
 * a check page gives a token, the server swaps it for a pass that lasts hours. Kept in [prefs] so a restart needs no new check.
 */
class PlaybackSession(
    private val client: OkHttpClient,
    private val prefs: Prefs,
    /** A Turnstile token from the check page, or null when no check can run now (app not on screen) or it failed. */
    private val token: suspend () -> String?,
    private val endpoint: String = "https://apiv2.monochrome.st/session",
    private val now: () -> Long = System::currentTimeMillis,
    /** The check runs here, so it outlives a caller that gives up waiting (a Cloudflare tap can take a while). */
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {
    private var renewing: Deferred<Unit>? = null
    @Volatile private var failedAt = Long.MIN_VALUE / 2

    /** The pass to send, or null (none, not enforced, or no check possible). Runs at most one check at a time. */
    suspend fun get(): String? {
        val check = synchronized(this) {
            if (isFresh() || paused()) null else renewing?.takeIf { it.isActive } ?: scope.async { renew() }.also { renewing = it }
        }
        check?.await()
        return prefs.getString(KEY, null)?.ifEmpty { null }
    }

    /** The stored pass without starting a check, or null. */
    fun current(): String? = prefs.getString(KEY, null)?.ifEmpty { null }

    /** When the stored pass runs out, in ms; 0 when none is stored. */
    fun expiresAtMs(): Long = prefs.getLong(EXPIRES, 0) * 1000

    /** True when a stored pass has more than 30 min left. */
    fun isFresh(): Boolean = prefs.getLong(EXPIRES, 0) - RENEW_MARGIN_S > now() / 1000

    /** The server refused [session]: forget it, unless a newer one was already stored. */
    @Synchronized fun drop(session: String) {
        if (prefs.getString(KEY, null) == session) prefs.edit().remove(KEY).remove(EXPIRES).apply()
    }

    /** The person asked to try again: lift the pause after a failed check. */
    fun retry() { failedAt = Long.MIN_VALUE / 2 }

    private fun paused() = now() - failedAt < PAUSE_MS

    private suspend fun renew() {
        val t = withTimeoutOrNull(TOKEN_WAIT_MS) { token() }
        if (t == null || !exchange(t)) failedAt = now()
    }

    private suspend fun exchange(token: String): Boolean = try {
        val req = Request.Builder().url(endpoint).header("User-Agent", OkHttpDownloader.USER_AGENT)
            .post(JSONObject().put("token", token).toString().toRequestBody("application/json; charset=utf-8".toMediaType())).build()
        withContext(Dispatchers.IO) {
            client.newCall(req).read { r ->
                if (!r.isSuccessful) return@read false
                val o = JSONObject(r.body!!.stringCapped(HttpCaps.SMALL_BYTES, "the lossless server"))
                val s = o.optString("session")
                // not enforced: an empty pass is kept for hours like a real one, so nobody asks again at once
                val expires = if (s.isEmpty()) now() / 1000 + NOT_ENFORCED_S else o.optLong("expires")
                synchronized(this@PlaybackSession) { prefs.edit().putString(KEY, s).putLong(EXPIRES, expires).apply() }
                true
            }
        }
    } catch (_: IOException) { false } catch (_: org.json.JSONException) { false }

    private companion object {
        const val KEY = "session"
        const val EXPIRES = "expires"
        const val RENEW_MARGIN_S = 30 * 60L
        const val NOT_ENFORCED_S = 3 * 60 * 60L
        const val PAUSE_MS = 15_000L
        const val TOKEN_WAIT_MS = 90_000L
    }
}
