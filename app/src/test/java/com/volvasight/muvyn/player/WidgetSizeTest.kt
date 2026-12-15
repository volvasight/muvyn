package com.volvasight.muvyn.player

import com.volvasight.muvyn.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WidgetSizeTest {
    // what the launcher does: the biggest entry that fits, else the smallest
    private fun pick(w: Int, h: Int) = Widget.sizes.filter { it.w <= w && it.h <= h }.maxByOrNull { it.w * it.h }

    /** Padding, gaps and buttons as laid out in the widget XML, plus 40 dp of text beside them in the row and side layouts. */
    private fun buttonsWidth(s: Widget.Size) = when (s.layout) {
        R.layout.widget_row -> 22f + (if (s.cover) 54f else 0f) + (if (s.prev) 48f else 0f) + 8f + s.playDp + 48f + 40f
        R.layout.widget_card_side -> 30f + 4f + (if (s.prev) 52f else 0f) + 8f + s.playDp + 52f + 40f
        else -> 30f + 44f + s.playDp + 44f
    }

    @Test fun everySizeHasALayoutThatFits() {
        for (w in 200..400) for (h in 50..400) {
            val s = pick(w, h)
            assertTrue("no layout for $w x $h", s != null)
            assertTrue("buttons overflow at ${s!!.w} x ${s.h}", buttonsWidth(s) <= s.w)
        }
    }

    @Test fun unchangedStateDoesNotRedrawAndBlankMeansNothingPlaying() {
        assertFalse(widgetChanged("a", "T", "A", true, "a", "T", "A", true))
        assertTrue(widgetChanged("a", "T", "A", true, "a", "T", "A", false)) // play/pause always lands
        assertTrue(widgetChanged("a", "T", "A", true, "b", "T", "A", true))
        assertTrue(widgetChanged("a", "T", "A", false, null, "", "", false))
        assertEquals("MUVYN", widgetTitle(""))
        assertEquals("MUVYN", widgetTitle(null))
        assertEquals("Tap to open", widgetArtist(" "))
        assertEquals("Hits FM", widgetTitle("Hits FM"))
    }
}
