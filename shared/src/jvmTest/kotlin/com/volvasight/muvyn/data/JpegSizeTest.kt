package com.volvasight.muvyn.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class JpegSizeTest {
    /** SOI, an APP0 segment to skip, then SOF0 saying 90 high, 120 wide — the maxres placeholder's shape. */
    private val placeholder = byteArrayOf(
        0xFF.toByte(), 0xD8.toByte(),
        0xFF.toByte(), 0xE0.toByte(), 0, 4, 0, 0,
        0xFF.toByte(), 0xC0.toByte(), 0, 11, 8, 0, 90, 0, 120, 1, 1, 0x11, 0,
    )

    @Test fun frameHeaderGivesTheSize() {
        assertEquals(120 to 90, jpegSize(placeholder))
    }

    @Test fun notAJpegSaysNothing() {
        assertNull(jpegSize(byteArrayOf(1, 2, 3, 4)))
        assertNull(jpegSize(ByteArray(0)))
    }
}
