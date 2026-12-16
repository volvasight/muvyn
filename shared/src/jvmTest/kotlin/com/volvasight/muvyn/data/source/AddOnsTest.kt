package com.volvasight.muvyn.data.source

import com.volvasight.muvyn.data.MemoryPrefs
import com.volvasight.muvyn.data.Settings
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Test

class AddOnsTest {
    private val settings = Settings(MemoryPrefs()).apply {
        setMonochrome(true)
        addAddOn(AddOn("a", "https://a.example", "Box A"))
        addAddOn(AddOn("b", "https://b.example", "Box B", wifiOnly = true))
    }
    private var metered = false
    private val addOns = AddOns(OkHttpClient(), settings, { null }, { metered })
    private fun order() = addOns.inOrder().map { it.origin }

    @Test fun orderFollowsSettings() {
        assertEquals(listOf("hifi", "monochrome", "addon-a", "addon-b"), order())
        settings.moveLossless("addon-b", 0)
        assertEquals(listOf("addon-b", "hifi", "monochrome", "addon-a"), order())
    }

    @Test fun onlyWhatMayBeAskedNow() {
        settings.setMonochrome(false)
        assertEquals(listOf("hifi", "addon-a", "addon-b"), order())
        settings.setHifi(false)
        assertEquals(listOf("addon-a", "addon-b"), order())
        metered = true
        assertEquals(listOf("addon-a"), order())
        settings.setAddOn(settings.addOns.value.first().copy(on = false))
        assertEquals(emptyList<String>(), order())
        metered = false
        assertEquals(listOf("addon-b"), order())
    }

    @Test fun storedAddOnsAreCheckedAgainWhenRead() {
        val prefs = MemoryPrefs()
        prefs.edit().putString(Settings.ADD_ONS, """[
            {"key":"good","base":"https://a.example","name":"Good","on":true},
            {"key":"plain","base":"http://music.example.com","name":"Plain http","on":true},
            {"key":"broken","name":"No base"},
            {"key":"good","base":"https://dupe.example","name":"Dupe","on":true}
        ]""").apply()
        val read = Settings(prefs).addOns.value
        assertEquals(listOf("good"), read.map { it.key })
        assertEquals(true, read.single().on) // reading keeps the switch; only a restore import turns it off
    }

    @Test fun aRemovedAddOnKeepsItsName() {
        settings.removeAddOn("a")
        assertEquals("Box A · removed add-on", addOns.label("a"))
        assertEquals("Box B · add-on", addOns.label("b"))
        assertEquals("Removed add-on", originName("addon-zzz", "", "", addOns::label))
    }

    @Test fun summaryAndStatusInPlainWords() {
        assertEquals("FLAC from HiFi and Monochrome · 2 on", losslessSummary(true, true, emptyList()))
        assertEquals("FLAC from HiFi and Monochrome · Off", losslessSummary(false, false, emptyList()))
        assertEquals("FLAC from HiFi, Monochrome and 2 add-ons · 4 on", losslessSummary(true, true, settings.addOns.value))
        val a = settings.addOns.value.first()
        assertEquals("Not answering · tries again in 8 min", addOnStatusText(a, AddOnStatus.NotAnswering(8 * 60_000L), false, 1L).first)
        assertEquals("Waiting for Wi-Fi", addOnStatusText(a.copy(wifiOnly = true), AddOnStatus.Working, true, 0L).first)
        assertEquals("Off", addOnStatusText(a.copy(on = false), AddOnStatus.Working, false, 0L).first)
        assertEquals(listOf("1st", "2nd", "3rd", "4th", "11th", "22nd"), listOf(1, 2, 3, 4, 11, 22).map(::ordinal))
    }
}
