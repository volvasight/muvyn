package com.volvasight.muvyn.desktop

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MuvynWrappedStoryTest {
    @Test fun sunAndMoonStayInTheSky() {
        for (w in listOf(800f, 1280f, 2560f)) for (h in listOf(500f, 800f, 1440f)) {
            var hour = 0f
            while (hour < 24f) {
                val at = skyArc(hour, w, h)
                assertTrue("x at $hour", at.x >= w * .07f - .01f && at.x <= w * .93f + .01f)
                assertTrue("y at $hour", at.y >= h * .45f - .01f && at.y <= h * .76f + .01f)
                hour += .25f
            }
        }
    }

    @Test fun cloudsShowByDayOnly() {
        assertEquals(0f, cloudsAt(3f))
        assertEquals(0f, cloudsAt(6f))
        assertEquals(1f, cloudsAt(12f))
        assertEquals(.5f, cloudsAt(17.75f), .001f)
        assertEquals(0f, cloudsAt(21f))
    }

    @Test fun hoursAskForAClick() {
        assertEquals("Your nine most played. Click one.", stackHint(9))
        assertEquals("Your most played. Click it.", stackHint(1))
    }

    @Test fun dayLines() {
        assertEquals("So Easy", plainTitle("So Easy (To Fall In Love)"))
        assertEquals("You played it 16 times that day.", dayTimes(16))
        assertEquals("You played it twice that day.", dayTimes(2))
        assertEquals("More than one a day.", pace(49, 29))
    }

    @Test fun typePageFollowsTheTheme() {
        val colours = cardColours(Color(0xFF2FA2D2))
        val light = typePage(colours, Look(dark = false, black = false)).luminance()
        val dark = typePage(colours, Look(dark = true, black = false)).luminance()
        val black = typePage(colours, Look(dark = true, black = true)).luminance()
        assertTrue(light > .7f)
        assertTrue(dark < .1f && black < dark)
    }
}
