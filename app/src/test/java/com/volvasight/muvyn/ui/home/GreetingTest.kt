package com.volvasight.muvyn.ui.home

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GreetingTest {
    private val accent = Color(0xFFC6FF3D)

    @Test fun theOnboardingNameIsGreetedInTheAccentColourOnly() {
        val text = greetingText(23, accent, "abah")
        assertEquals("Good night Abah.", text.text)
        // exactly one coloured span, over the name alone, in the accent the listener chose
        assertEquals(1, text.spanStyles.size)
        val span = text.spanStyles.single()
        assertEquals("Abah", text.text.substring(span.start, span.end))
        assertEquals(accent, span.item.color)
    }

    @Test fun theNameIsTheListenersOwnNeverAFixedOne() {
        assertEquals("Good morning Sari.", greetingText(8, accent, "sari").text)
        assertEquals("Good evening Kyra.", greetingText(19, accent, "Kyra").text)
        // another accent choice colours the name in that accent instead
        val other = Color(0xFF7C4DFF)
        val text = greetingText(23, other, "abah")
        assertEquals(other, text.spanStyles.single().item.color)
    }

    @Test fun noNameKeepsThePlainGreeting() {
        val text = greetingText(23, accent, "")
        assertEquals("Good night.", text.text)
        val span = text.spanStyles.single()
        assertEquals(".", text.text.substring(span.start, span.end))
        assertEquals(accent, span.item.color)
        assertEquals("Good night.", greetingText(23, accent, "   ").text)
    }

    @Test fun aStoredNameWithMessySpacingStillGreetsCleanly() {
        val text = greetingText(23, accent, "  abah\n")
        assertEquals("Good night Abah.", text.text)
        assertTrue(text.spanStyles.single().let { text.text.substring(it.start, it.end) == "Abah" })
    }
}
