package com.volvasight.muvyn.data.source

import com.volvasight.muvyn.data.Settings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import java.util.concurrent.ConcurrentHashMap

/**
 * The lossless sources ready for [ChoosingSource]: the built-in HiFi and Monochrome, and the add-ons the listener
 * set up, in the listener's order. One [AddOnSource] per add-on, so its status and what it found last while the
 * app is open.
 */
class AddOns(
    private val client: OkHttpClient,
    private val settings: Settings,
    private val monochrome: suspend (Song) -> ResolvedStream?,
    /** On mobile data (or any connection that counts data): "Only on Wi-Fi" add-ons wait. */
    val metered: () -> Boolean,
    private val log: (String) -> Unit = {},
    private val now: () -> Long = System::currentTimeMillis,
    /** The built-in HiFi source; left out where there is none, and its row then never asks. */
    private val hifi: suspend (Song) -> ResolvedStream? = { null },
) {
    private val sources = ConcurrentHashMap<String, AddOnSource>()

    /** Its source, made again when its link changed. */
    private fun source(a: AddOn): AddOnSource =
        sources.compute(a.key) { _, old -> if (old != null && old.addOn.base == a.base) old else AddOnSource(client, a, now, log) }!!

    /** The ones that may be asked now, best first: switched on, Wi-Fi allowing, not left alone after failing. */
    fun inOrder(): List<Lossless> {
        val installed = settings.addOns.value.associateBy { it.origin }
        sources.keys.retainAll(installed.values.map { it.key }.toSet())
        return settings.losslessOrder.value.mapNotNull { o ->
            when (o) {
                Settings.HIFI -> Lossless(o, hifi).takeIf { settings.hifi.value }
                Settings.MONOCHROME -> Lossless(o, monochrome).takeIf { settings.monochrome.value }
                else -> installed[o]?.takeIf { it.on && !(it.wifiOnly && metered()) }?.let(::source)?.takeUnless { it.skipped() }?.let { s -> Lossless(o, s::find) }
            }
        }
    }

    fun status(key: String): StateFlow<AddOnStatus> =
        settings.addOns.value.firstOrNull { it.key == key }?.let { source(it).status } ?: MutableStateFlow(AddOnStatus.Unknown)

    fun name(key: String): String? = settings.addOnNames.value[key]

    /** For where a song came from: "Hi-Fi Box · add-on", "· removed add-on", or null. */
    fun label(key: String): String? = addOnLabel(key, settings.addOnNames.value, settings.addOns.value.map { it.key }.toSet())

    /** Reads the add-on behind [link], with a key no installed add-on has. */
    suspend fun read(link: String): AddOn = readAddOn(client, link, settings.addOns.value.map { it.key }.toSet())
}

/** How a row shows its status: the words, and whether it is fine, failing or resting. */
enum class StatusTone { OK, BAD, IDLE, PLAIN }

/** The words under an add-on's name. */
fun addOnStatusText(a: AddOn, s: AddOnStatus, metered: Boolean, now: Long): Pair<String, StatusTone> = when {
    !a.on -> "Off" to StatusTone.IDLE
    a.wifiOnly && metered -> "Waiting for Wi-Fi" to StatusTone.IDLE
    s is AddOnStatus.NotAnswering && now < s.retryAtMs -> "Not answering · tries again in ${(s.retryAtMs - now + 59_999) / 60_000} min" to StatusTone.BAD
    s == AddOnStatus.Working -> "Working" to StatusTone.OK
    s == AddOnStatus.NoMatch -> "No match for the last song" to StatusTone.PLAIN
    else -> "Not asked yet" to StatusTone.PLAIN
}

/** "FLAC from HiFi, Monochrome and 3 add-ons · 3 on", or "FLAC from HiFi and Monochrome · 2 on" without add-ons. */
fun losslessSummary(hifi: Boolean, monochrome: Boolean, addOns: List<AddOn>): String {
    val builtIn = listOf("HiFi" to hifi, "Monochrome" to monochrome)
    val on = addOns.count { it.on } + builtIn.count { it.second }
    if (addOns.isEmpty()) return "FLAC from HiFi and Monochrome · ${if (on == 0) "Off" else "$on on"}"
    return "FLAC from HiFi, Monochrome and ${addOns.size} add-on${if (addOns.size == 1) "" else "s"} · $on on"
}

/** "hifi.example.net", or "192.168.1.20:8080" when the port isn't the usual one. */
fun addOnHost(base: String): String = base.toHttpUrlOrNull()?.let { u -> if (u.port == HttpUrl.defaultPort(u.scheme)) u.host else "${u.host}:${u.port}" } ?: base

/** "1st", "2nd", "3rd", "4th"… */
fun ordinal(n: Int): String = "$n" + if (n % 100 in 11..13) "th" else when (n % 10) { 1 -> "st"; 2 -> "nd"; 3 -> "rd"; else -> "th" }
