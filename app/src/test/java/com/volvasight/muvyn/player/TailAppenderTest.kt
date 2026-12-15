package com.volvasight.muvyn.player

import androidx.media3.common.Player
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TailAppenderTest {
    private val off = Player.REPEAT_MODE_OFF

    @Test fun falseInRepeatAll() = assertFalse(shouldAppend(8, 10, Player.REPEAT_MODE_ALL, null, "z"))
    @Test fun falseInRepeatOne() = assertFalse(shouldAppend(8, 10, Player.REPEAT_MODE_ONE, null, "z"))
    @Test fun trueForASingleSongInRepeatAll() = assertTrue(shouldAppend(0, 1, Player.REPEAT_MODE_ALL, null, "z"))
    @Test fun falseForASingleSongInRepeatOne() = assertFalse(shouldAppend(0, 1, Player.REPEAT_MODE_ONE, null, "z"))
    /** onRepeatModeChanged asks again mid-song: one song left in repeat-one gets nothing, then fills when repeat goes off, once. */
    @Test fun repeatTurnedOffMidSongFillsOnce() {
        assertFalse(shouldAppend(0, 1, Player.REPEAT_MODE_ONE, null, "z"))
        assertTrue(shouldAppend(0, 1, off, null, "z"))
        assertFalse(shouldAppend(0, 1, off, "z", "z"))
    }
    @Test fun falseAtStartOfLongQueue() = assertFalse(shouldAppend(0, 10, off, null, "z"))
    @Test fun trueNearTailWithRepeatOff() = assertTrue(shouldAppend(8, 10, off, null, "z"))
    @Test fun falseWhenAlreadyRequestedForThisTail() = assertFalse(shouldAppend(8, 10, off, "z", "z"))
    @Test fun falseOnEmptyQueue() = assertFalse(shouldAppend(0, 0, off, null, ""))

    @Test fun aRelatedLookupIsRetriedOnceThenGivesUp() = runBlocking {
        var calls = 0
        val found = relatedWithRetry(pauseMs = 0) { calls++; if (calls < 2) error("dropped") else listOf("x") }
        assertEquals(listOf("x"), found)
        assertEquals(2, calls)
        calls = 0
        assertNull(relatedWithRetry(pauseMs = 0) { calls++; error("offline") })
        assertEquals(2, calls) // bounded: never a retry loop
    }
}
