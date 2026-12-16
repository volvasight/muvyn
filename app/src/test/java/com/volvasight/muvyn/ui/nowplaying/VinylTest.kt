package com.volvasight.muvyn.ui.nowplaying

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.hypot

class VinylTest {
    // a phone's full screen: 411 dp wide, 891 dp tall
    private val geo = vinylGeometry(411f, 891f)

    @Test fun theDeckIsSizedLikeSonoras() {
        // the deck across the top, the disc 1.22 widths across with its centre at 17%
        assertEquals(1.28f * 411f, geo.deckHeight, .01f)
        assertEquals(1.22f * 411f, geo.radius * 2, .01f)
        assertEquals(.17f * 411f, geo.center.x, .01f)
        assertEquals(geo.deckHeight / 2, geo.center.y, .01f)
        // left side off screen, right rim near 78% of the width, bottom near 59% of the height
        assertTrue(geo.center.x - geo.radius < 0f)
        assertTrue(geo.center.x + geo.radius in 411f * .76f..411f * .80f)
        assertTrue(geo.center.y + geo.radius in 891f * .56f..891f * .61f)
        // the cover label is 54% of the disc across, its left side cropped by the screen edge
        assertEquals(.54f * geo.radius * 2, geo.labelRadius * 2, .01f)
        assertTrue(geo.center.x - geo.labelRadius < 0f)
        assertTrue(geo.center.x + geo.labelRadius < 411f)
        // the tonearm pivots at 90% across and 13% down the deck, 71% of the deck long
        assertEquals(.90f * 411f, geo.pivot.x, .01f)
        assertEquals(.13f * geo.deckHeight, geo.pivot.y, .01f)
        assertEquals(.71f * geo.deckHeight, geo.armLength, .01f)
        assertEquals(19f, geo.armRest, .001f)
        assertEquals(25f, geo.armPlay, .001f)
    }

    @Test fun turnedSidewaysTheDeckTakesTheLeftPane() {
        val wide = vinylGeometry(891f, 411f)
        assertEquals(411f, wide.deckHeight, .01f)
        // Sonora caps the disc at .997 of the deck height, which binds before 1.02 pane widths here
        assertEquals(.997f * 411f, wide.radius * 2, .5f)
        assertEquals(.245f * .52f * 891f, wide.center.x, .01f)
        assertEquals(.925f * .52f * 891f, wide.pivot.x, .01f)
        assertEquals(29f, wide.armRest, .001f)
        assertEquals(35f, wide.armPlay, .001f)
        // the needle still rides the groove, clear of the label, at both ends of a song
        for (p in listOf(0f, .5f, 1f)) {
            val groove = vinylGrooveRadius(p, wide)
            assertTrue(groove in wide.labelRadius * 1.05f..wide.radius)
        }
    }

    @Test fun theNeedleWalksFromTheOuterGrooveTowardTheLabel() {
        // at rest the needle sits on the outer groove; playing, it walks in over the song
        val rest = vinylNeedle(geo.armRest, geo)
        fun groove(n: VinylPoint) = hypot(n.x - geo.center.x, n.y - geo.center.y)
        assertTrue(groove(rest) in geo.radius * .92f..geo.radius)
        val start = vinylNeedle(vinylArmAngle(0f, geo), geo)
        val middle = vinylNeedle(vinylArmAngle(.5f, geo), geo)
        val end = vinylNeedle(vinylArmAngle(1f, geo), geo)
        assertEquals(vinylGrooveRadius(0f, geo), groove(start), .5f)
        assertTrue(groove(start) > groove(middle) && groove(middle) > groove(end))
        // always exactly one arm's length from the pivot, like a real tonearm
        for (n in listOf(rest, start, middle, end)) {
            assertEquals(geo.armLength, hypot(n.x - geo.pivot.x, n.y - geo.pivot.y), .5f)
            assertTrue(n.x in 0f..411f && n.y in 0f..891f)
        }
        // and it never walks onto the label itself
        assertTrue(groove(end) > geo.labelRadius * 1.1f)
    }

    @Test fun theArmAngleSwingsSixDegreesAndClamps() {
        assertEquals(25f, vinylArmAngle(0f, geo), .001f)
        assertEquals(28f, vinylArmAngle(.5f, geo), .001f)
        assertEquals(31f, vinylArmAngle(1f, geo), .001f)
        // past either end of the song the needle stays on the first or last groove
        assertEquals(vinylArmAngle(0f, geo), vinylArmAngle(-2f, geo), .001f)
        assertEquals(vinylArmAngle(1f, geo), vinylArmAngle(3f, geo), .001f)
    }

    @Test fun progressIsClampedAndRadioSitsAtTheStart() {
        assertEquals(0f, vinylProgress(0, 200_000), .001f)
        assertEquals(.5f, vinylProgress(100_000, 200_000), .001f)
        assertEquals(1f, vinylProgress(400_000, 200_000), .001f)
        assertEquals(0f, vinylProgress(-5_000, 200_000), .001f)
        assertEquals(0f, vinylProgress(50_000, 0), .001f)
    }

    @Test fun playingSpinsUpToFifteenDegreesASecondAndPausingCoastsToRest() {
        var spin = VinylSpin()
        repeat(120) { spin = advanceVinylSpin(spin, playing = true, dtMs = 16f) }
        assertEquals(15f, VINYL_FULL_SPEED, .001f)
        assertEquals(VINYL_FULL_SPEED, spin.speedDegPerSec, .001f)
        val atPause = spin.angleDeg
        var coasted = 0f
        repeat(240) {
            val next = advanceVinylSpin(spin, playing = false, dtMs = 16f)
            coasted += (next.angleDeg - spin.angleDeg + 360f) % 360f
            spin = next
        }
        assertEquals(0f, spin.speedDegPerSec, .001f)
        // it travelled a few degrees while coasting, and never went backwards
        assertTrue(coasted in 2f..12f)
        assertTrue(spin.angleDeg != atPause)
    }

    @Test fun resumingContinuesFromTheCoastedAngleWithoutJumping() {
        var spin = VinylSpin(angleDeg = 200f, speedDegPerSec = VINYL_FULL_SPEED)
        repeat(30) { spin = advanceVinylSpin(spin, playing = false, dtMs = 16f) }
        val resumed = advanceVinylSpin(spin, playing = true, dtMs = 16f)
        val moved = (resumed.angleDeg - spin.angleDeg + 360f) % 360f
        // one frame's worth of turn at most, from exactly where the coast left it
        assertTrue(moved in 0f..(VINYL_FULL_SPEED * .016f + .01f))
        assertTrue(resumed.speedDegPerSec > spin.speedDegPerSec)
    }

    @Test fun reducedMotionHoldsTheLabelStill() {
        val spin = VinylSpin(angleDeg = 123f, speedDegPerSec = VINYL_FULL_SPEED)
        val held = advanceVinylSpin(spin, playing = true, dtMs = 16f, reducedMotion = true)
        assertEquals(123f, held.angleDeg, .001f)
        assertEquals(0f, held.speedDegPerSec, .001f)
    }

    @Test fun aLongFrameGapDoesNotTeleportTheLabel() {
        val spin = VinylSpin(angleDeg = 10f, speedDegPerSec = VINYL_FULL_SPEED)
        val next = advanceVinylSpin(spin, playing = true, dtMs = 60_000f)
        assertTrue(next.angleDeg - spin.angleDeg <= VINYL_FULL_SPEED * .1f + .01f)
    }
}
