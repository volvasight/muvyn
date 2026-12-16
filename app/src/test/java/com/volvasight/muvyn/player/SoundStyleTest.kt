package com.volvasight.muvyn.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random

class SoundStyleTest {
    @Test fun theStylesAreTheSixInOrder() {
        assertEquals(
            listOf("Normal", "Sped up", "Slowed + reverb", "Nightcore", "8D", "Konser"),
            SoundStyle.entries.map { it.label },
        )
    }

    @Test fun eachStyleMapsToItsSpeedPitchAndEffects() {
        fun check(s: SoundStyle, speed: Float, steps: Float, wet: Float, pan: Float, widen: Float) {
            assertEquals(speed, s.speed, 0f)
            assertEquals(steps, s.pitchSteps, 0f)
            assertEquals(wet, s.reverbWet, 0f)
            assertEquals(pan, s.panSeconds, 0f)
            assertEquals(widen, s.widen, 0f)
        }
        check(SoundStyle.Normal, 1f, 0f, 0f, 0f, 1f)
        check(SoundStyle.SpedUp, 1.25f, 3.86f, 0f, 0f, 1f)
        check(SoundStyle.SlowedReverb, .8f, -3.86f, .38f, 0f, 1f)
        check(SoundStyle.Nightcore, 1.3f, 6f, 0f, 0f, 1f)
        check(SoundStyle.EightD, 1f, 0f, .2f, 12f, 1f)
        check(SoundStyle.Konser, 1f, 0f, .45f, 0f, 1.35f)
        // the bigger the room, the longer it rings: Konser over Slowed over 8D
        assertTrue(SoundStyle.Konser.reverbRoom > SoundStyle.SlowedReverb.reverbRoom)
        assertTrue(SoundStyle.SlowedReverb.reverbRoom > SoundStyle.EightD.reverbRoom)
    }

    @Test fun normalIsTheIdentityOverTheListenersOwnSettings() {
        assertFalse(SoundStyle.Normal.active)
        assertEquals(1.5f, SoundStyle.Normal.effectiveSpeed(1.5f), 0f)
        assertEquals(.5f, SoundStyle.Normal.effectiveSpeed(.5f), 0f)
        assertEquals(2.0.pow(2 / 12.0).toFloat(), SoundStyle.Normal.effectivePitch(2), 0f)
        assertEquals(1f, SoundStyle.Normal.effectivePitch(0), 0f)
        val fx = StyleFx()
        assertFalse(fx.active)
        fx.process(.3f, -.7f)
        assertEquals(.3f, fx.outL, 0f); assertEquals(-.7f, fx.outR, 0f)
    }

    @Test fun aStyleSitsOnTopOfSpeedAndPitchInsteadOfReplacingThem() {
        assertEquals(1.875f, SoundStyle.SpedUp.effectiveSpeed(1.5f), 0f)
        assertEquals(1.25f, SoundStyle.SpedUp.effectiveSpeed(1f), 0f)
        assertEquals(.8f, SoundStyle.SlowedReverb.effectiveSpeed(1f), 0f)
        // the listener's +2 steps are still in there under Slowed's -3.86
        assertEquals(2.0.pow((2 - 3.86) / 12.0).toFloat(), SoundStyle.SlowedReverb.effectivePitch(2), 1e-6f)
        assertEquals(2f, SoundStyle.Nightcore.effectivePitch(6), 1e-6f)
        // even stacked on the fastest setting the player is handed a sane speed
        assertEquals(2.6f, SoundStyle.Nightcore.effectiveSpeed(2f), 1e-6f)
        assertEquals(.4f, SoundStyle.SlowedReverb.effectiveSpeed(.5f), 1e-6f)
    }

    @Test fun spedUpAndNightcoreLeaveTheSoundPathAlone() {
        // their whole effect is speed and pitch; the processor copies the buffer through
        for (s in listOf(SoundStyle.SpedUp, SoundStyle.Nightcore)) {
            val fx = StyleFx().apply { set(s) }
            assertFalse(s.label, fx.active)
            fx.process(.3f, -.7f)
            assertEquals(.3f, fx.outL, 0f); assertEquals(-.7f, fx.outR, 0f)
        }
    }

    @Test fun reverbRingsAfterTheSoundStopsAndThenDecays() {
        val fx = StyleFx().apply { set(SoundStyle.SlowedReverb); configure(44_100) }
        assertTrue(fx.active)
        for (n in 0 until 4_410) { // a tenth of a second of tone, both ears
            val x = (.8 * sin(2 * PI * 440 * n / 44_100)).toFloat()
            fx.process(x, x)
        }
        fun tailEnergy(frames: Int): Double {
            var e = 0.0
            repeat(frames) { fx.process(0f, 0f); e += fx.outL * fx.outL + fx.outR * fx.outR }
            return e
        }
        val early = tailEnergy(11_025) // the first quarter second of silence still rings
        repeat(33_075) { fx.process(0f, 0f) }
        val late = tailEnergy(11_025)
        assertTrue("tail rings: $early", early > 0.0)
        assertTrue("tail decays: $late after $early", late < early / 4)
    }

    @Test fun silenceThroughAStyleStaysSilence() {
        for (s in SoundStyle.entries) {
            val fx = StyleFx().apply { set(s); configure(44_100) }
            repeat(4_410) { fx.process(0f, 0f) }
            assertEquals(s.label, 0f, fx.outL, 0f)
            assertEquals(s.label, 0f, fx.outR, 0f)
        }
    }

    @Test fun noStyleBlowsUpOnFullScaleNoise() {
        for (s in SoundStyle.entries) {
            val fx = StyleFx().apply { set(s); configure(44_100) }
            val noise = Random(42)
            var peak = 0f
            repeat(88_200) {
                fx.process(noise.nextFloat() * 2 - 1, noise.nextFloat() * 2 - 1)
                peak = maxOf(peak, abs(fx.outL), abs(fx.outR))
            }
            assertTrue("${s.label} peak $peak", peak < 2.5f)
        }
    }

    @Test fun eightDSwingsFromOneEarToTheOther() {
        val fx = StyleFx().apply { set(SoundStyle.EightD); configure(44_100) }
        var rightLouder = 0f
        var leftLouder = 0f
        for (n in 0 until 44_100 * 9) {
            fx.process(.5f, .5f)
            if (n < 44_100 * 7 / 2) rightLouder = maxOf(rightLouder, fx.outR - fx.outL)
            if (n >= 44_100 * 6) leftLouder = maxOf(leftLouder, fx.outL - fx.outR)
        }
        assertTrue("swings right: $rightLouder", rightLouder > .1f)
        assertTrue("swings left: $leftLouder", leftLouder > .1f)
    }

    @Test fun konserWidensTheStereoPicture() {
        val fx = StyleFx().apply { set(SoundStyle.Konser); configure(44_100) }
        fx.process(1f, -1f) // all side, no middle: widening lifts it, the reverb is fed the middle and stays out
        assertTrue("widened: ${fx.outL}", fx.outL > .9f)
        assertEquals(-fx.outL, fx.outR, 1e-6f)
    }

    @Test fun backToNormalLeavesNothingBehind() {
        val fx = StyleFx().apply { set(SoundStyle.Konser); configure(44_100) }
        val noise = Random(7)
        repeat(22_050) { fx.process(noise.nextFloat() * 2 - 1, noise.nextFloat() * 2 - 1) }
        fx.set(SoundStyle.Normal)
        repeat(22_050) { fx.process(0f, 0f) } // the tail glides out, well under half a second
        assertFalse(fx.active)
        fx.process(0f, 0f)
        assertEquals(0f, fx.outL, 0f); assertEquals(0f, fx.outR, 0f)
        fx.process(.3f, -.7f)
        assertEquals(.3f, fx.outL, 0f); assertEquals(-.7f, fx.outR, 0f)
    }
}
