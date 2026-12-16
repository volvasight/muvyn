package com.volvasight.muvyn.data.source

/** A copy from one of the listener's add-ons: `addon-<key>`. */
fun isAddOnOrigin(origin: String?): Boolean = origin?.startsWith("addon-") == true

/**
 * Where a song comes from, in the listener's words. [local] and [saved] are each app's own wording; [addOnLabel] gives
 * an add-on's name by its key, as [addOnLabel] below writes it, or null when it was never known.
 */
fun originName(origin: String?, local: String, saved: String, addOnLabel: (String) -> String? = { null }): String =
    if (isAddOnOrigin(origin)) addOnLabel(origin!!.removePrefix("addon-")) ?: "Removed add-on"
    else when (origin) {
        "hifi" -> "HiFi"; "monochrome" -> "Monochrome"; "saavn" -> "JioSaavn"; "youtube" -> "YouTube"
        "local" -> local; "saved" -> saved; else -> "Not known yet"
    }

/** "Hi-Fi Box · add-on", or "· removed add-on" once it is gone; null for a key never seen. */
fun addOnLabel(key: String, names: Map<String, String>, installed: Set<String>): String? =
    names[key]?.let { if (key in installed) "$it · add-on" else "$it · removed add-on" }
