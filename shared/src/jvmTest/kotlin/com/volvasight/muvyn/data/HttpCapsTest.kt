package com.volvasight.muvyn.data

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

class HttpCapsTest {
    @Test fun anAnswerAtTheCapIsReadWhole() {
        val body = "x".repeat(100).toResponseBody("text/plain".toMediaType())
        assertEquals(100, body.readCapped(100, "test").size)
    }

    @Test fun anAnswerOverTheCapIsRefused() {
        val body = "x".repeat(101).toResponseBody("text/plain".toMediaType())
        try {
            body.readCapped(100, "test")
            fail("over the cap should throw")
        } catch (e: ResponseTooLarge) {
            assertEquals(100L, e.limitBytes)
        }
    }

    @Test fun textIsReadInTheAnswersCharset() {
        val text = "café".toByteArray(Charsets.ISO_8859_1).toResponseBody("text/plain; charset=ISO-8859-1".toMediaType())
        assertEquals("café", text.stringCapped(100, "test"))
        val utf8 = "café".toResponseBody("application/json".toMediaType())
        assertEquals("café", utf8.stringCapped(100, "test"))
    }

    @Test fun copyingStopsAtTheCap() {
        val out = ByteArrayOutputStream()
        assertEquals(5L, ByteArrayInputStream(ByteArray(5)).copyCapped(out, 5))
        assertArrayEquals(ByteArray(5), out.toByteArray())
        assertNull(ByteArrayInputStream(ByteArray(6)).copyCapped(ByteArrayOutputStream(), 5))
    }
}
