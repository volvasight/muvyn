package id.volvasight.muvyn.player

import android.content.SharedPreferences
import id.volvasight.muvyn.data.asPrefs
import okhttp3.OkHttpClient

fun Trims(prefs: SharedPreferences) = Trims(prefs.asPrefs())
fun SmartTrims(prefs: SharedPreferences, client: OkHttpClient) = SmartTrims(prefs.asPrefs(), client)
