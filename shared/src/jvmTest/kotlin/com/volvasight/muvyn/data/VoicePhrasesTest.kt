package com.volvasight.muvyn.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The listener's own voice phrases: cleaned to the limits Settings keeps, wake always present. */
class VoicePhrasesTest {
    @Test fun defaultsToHeyMuvyn() {
        assertEquals(mapOf("wake" to "hey muvyn"), cleanVoicePhrases(emptyMap()))
        assertEquals("hey muvyn", decodeVoicePhrases(null)["wake"])
        assertEquals("hey muvyn", cleanVoicePhrases(mapOf("wake" to "  "))["wake"])
    }

    @Test fun unknownActionsAndDuplicatesGo() {
        val cleaned = cleanVoicePhrases(mapOf("next" to "sabanjure, Sabanjure, gas", "bogus" to "x"))
        assertEquals("sabanjure, gas", cleaned["next"])
        assertFalse("bogus" in cleaned)
    }

    @Test fun countAndLengthAreBounded() {
        val many = (1..20).joinToString(",") { "frasa$it" }
        val cleaned = cleanVoicePhrases(mapOf("next" to many, "pause" to "x".repeat(200)))
        assertEquals(VOICE_PHRASE_MAX_COUNT, cleaned.getValue("next").split(", ").size)
        assertEquals(VOICE_PHRASE_MAX_LENGTH, cleaned.getValue("pause").length)
    }

    @Test fun roundTripsThroughStorage() {
        val phrases = mapOf("wake" to "hei bro", "next" to "sabanjure, gas", "pause" to "mandheg")
        assertEquals(cleanVoicePhrases(phrases), decodeVoicePhrases(encodeVoicePhrases(phrases)))
        // a crafted backup value is cleaned the same way, never stored raw
        val crafted = decodeVoicePhrases("next=${"y".repeat(500)}\nunknown=zzz\nwake=")
        assertTrue(crafted.getValue("next").length <= VOICE_PHRASE_MAX_LENGTH)
        assertEquals("hey muvyn", crafted["wake"])
    }
}
