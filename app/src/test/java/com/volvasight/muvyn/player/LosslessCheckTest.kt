package com.volvasight.muvyn.player

import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LosslessCheckTest {
    private val check = LosslessCheck()

    @Test fun noHostMeansNoTokenAtOnce() = runTest {
        assertNull(check.token())
        assertEquals(0L, testScheduler.currentTime)
        assertEquals(LosslessCheck.State.Idle, check.state.value)
    }

    @Test fun aTokenEndsTheCheck() = runTest {
        check.attach()
        val t = async { check.token() }
        runCurrent()
        assertEquals(LosslessCheck.State.Running, check.state.value)
        check.onInteractive(true)
        assertEquals(LosslessCheck.State.Interactive, check.state.value)
        check.onToken("t")
        assertEquals("t", t.await())
        assertEquals(LosslessCheck.State.Idle, check.state.value)
    }

    @Test fun anErrorFailsUntilDismissed() = runTest {
        check.attach()
        val t = async { check.token() }
        runCurrent()
        check.onError()
        assertNull(t.await())
        assertEquals(LosslessCheck.State.Failed, check.state.value)
        check.dismiss()
        assertEquals(LosslessCheck.State.Idle, check.state.value)
    }

    @Test fun noAnswerIn90sFails() = runTest {
        check.attach()
        assertNull(check.token())
        assertEquals(90_000L, testScheduler.currentTime)
        assertEquals(LosslessCheck.State.Failed, check.state.value)
    }
}
