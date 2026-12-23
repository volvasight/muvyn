package com.volvasight.muvyn.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SplashTest {
    @Test fun playsOnAColdStartOnly() {
        assertTrue(shouldPlaySplash(fresh = true, playedBefore = false, animationsOff = false))
        assertFalse("turned, recreated or restored: saved state", shouldPlaySplash(fresh = false, playedBefore = false, animationsOff = false))
        assertFalse("back to a living app", shouldPlaySplash(fresh = true, playedBefore = true, animationsOff = false))
    }

    @Test fun withAnimationsOffThereIsNoSplash() {
        assertFalse(shouldPlaySplash(fresh = true, playedBefore = false, animationsOff = true))
    }

    @Test fun theRibbonDrawsThenTheTaglineThenTheFade() {
        assertEquals(0f, logoReveal(0f), 0f)
        assertEquals(1f, logoReveal(SplashTime.DRAWN), 0f)
        assertTrue("eased, past half way at half time", logoReveal(SplashTime.DRAWN / 2) > .5f)
        assertEquals(0f, taglineIn(380f), 0f)
        assertEquals(1f, taglineIn(SplashTime.TAGLINE), 0f)
        // the tagline only starts once the ribbon is mostly drawn
        assertTrue(logoReveal(380f) > .8f)
        assertEquals(1f, endFade(SplashTime.FADE0), 0f)
        assertEquals(0f, endFade(SplashTime.END), 0f)
        // shorter than the old fork animation it replaced, so opening the app is never slowed down
        assertTrue(SplashTime.END < 1660f)
        assertTrue(SplashTime.CAP_MS > SplashTime.END)
    }
}
