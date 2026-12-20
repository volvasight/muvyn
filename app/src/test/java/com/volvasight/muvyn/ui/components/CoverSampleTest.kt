package com.volvasight.muvyn.ui.components

import org.junit.Assert.assertEquals
import org.junit.Test

class CoverSampleTest {
    @Test fun smallCoversShrinkButStaySharp() {
        assertEquals(1, sampleFor(226, large = false))  // already small
        assertEquals(2, sampleFor(544, large = false))  // 272 px
        assertEquals(4, sampleFor(1280, large = false)) // 320 px
    }

    @Test fun letterboxBarsAreCounted() {
        val black = IntArray(64) { 0xFF000000.toInt() }
        val picture = IntArray(64) { 0xFF808080.toInt() }
        // sddefault's shape: bars over a 16:9 picture
        assertEquals(60, barRows(List(60) { black } + List(360) { picture } + List(60) { black }))
        assertEquals(0, barRows(List(10) { picture }))
        // a dark picture row with a bright face in it is not a bar
        assertEquals(0, barRows(listOf(IntArray(64) { if (it < 32) 0xFF000000.toInt() else 0xFFFFFFFF.toInt() })))
    }

    @Test fun largeCoversKeepTheBigFramesWhole() {
        assertEquals(1, sampleFor(544, large = true))
        // the 1280 px frame stays whole: halving it made the full-width hero upscale 640 px
        assertEquals(1, sampleFor(1280, large = true))
        assertEquals(2, sampleFor(4000, large = true))
    }
}
