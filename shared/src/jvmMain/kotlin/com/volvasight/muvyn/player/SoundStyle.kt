package com.volvasight.muvyn.player

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The one-tap sound styles. A style is a layer over the listener's own speed, pitch, equalizer and spatial
 * settings, never a replacement for them: [speed] multiplies their speed and [pitchSteps] adds to their pitch,
 * while the reverb, the 8D pan and the widening run in [StyleFx] after their tuning. [Normal] is the identity on
 * every one of those, so picking it brings back exactly what they had set, with nothing left over.
 *
 * Sped up and Slowed move pitch with speed the way tape does (1.25x is +3.86 steps, 0.8x is -3.86), which is the
 * sound those edits are known for; Nightcore goes further up than tape would. [reverbWet] 0 is no reverb,
 * [reverbRoom] 0..1 is how long it rings, [reverbDamp] how dark the tail gets, [panSeconds] one full swing of the
 * 8D pan (0 is no pan) and [widen] the stereo width, 1 as recorded.
 */
enum class SoundStyle(
    val label: String, val speed: Float, val pitchSteps: Float,
    val reverbWet: Float, val reverbRoom: Float, val reverbDamp: Float,
    val panSeconds: Float, val widen: Float,
) {
    Normal("Normal", 1f, 0f, 0f, 0f, 0f, 0f, 1f),
    SpedUp("Sped up", 1.25f, 3.86f, 0f, 0f, 0f, 0f, 1f),
    SlowedReverb("Slowed + reverb", .8f, -3.86f, .38f, .8f, .45f, 0f, 1f),
    Nightcore("Nightcore", 1.3f, 6f, 0f, 0f, 0f, 0f, 1f),
    EightD("8D", 1f, 0f, .2f, .55f, .35f, 12f, 1f),
    Konser("Konser", 1f, 0f, .45f, 1f, .3f, 0f, 1.35f);

    val active get() = this != Normal

    /** The speed actually played: the listener's own, scaled by the style. Normal leaves it untouched. */
    fun effectiveSpeed(userSpeed: Float): Float = (userSpeed * speed).coerceIn(.25f, 4f)

    /** The pitch multiplier actually played, from the listener's steps plus the style's. Normal is theirs alone. */
    fun effectivePitch(userSteps: Int): Float = 2.0.pow((userSteps + pitchSteps) / 12.0).toFloat()
}

/**
 * The part of a [SoundStyle] that is not speed and pitch: a small Freeverb-style reverb (eight damped combs into
 * four allpasses a side), the slow 8D pan and Konser's widening, on samples -1..1 one frame at a time. Results
 * are left in [outL] and [outR]. Only two-channel sound goes through it, as with the spatial step.
 *
 * Picking a style never clicks and never leaves anything behind: the wet level, width and pan glide to the new
 * style over a few tens of milliseconds, so going back to Normal fades the tail out and then the sound passes
 * exactly as it came in ([active] false, [process] the identity). A flush (a seek, a new song) empties the
 * reverb, because what it remembers belongs to sound left behind.
 */
class StyleFx {
    var style = SoundStyle.Normal
        private set
    var outL = 0f; private set
    var outR = 0f; private set

    private var rate = 44_100
    private var smoothK = 0.0
    // the values in use right now, gliding toward the style's
    private var wet = 0.0
    private var widen = 1.0
    private var panDepth = 0.0
    private var feedback = 0.0
    private var damp = 0.0
    private var phase = 0.0
    private var panSeconds = 0f

    private var combL = emptyArray<FloatArray>()
    private var combR = emptyArray<FloatArray>()
    private var combAtL = IntArray(0)
    private var combAtR = IntArray(0)
    private var combLpL = DoubleArray(0)
    private var combLpR = DoubleArray(0)
    private var passL = emptyArray<FloatArray>()
    private var passR = emptyArray<FloatArray>()
    private var passAtL = IntArray(0)
    private var passAtR = IntArray(0)

    init { configure(rate) }

    /** True while samples have to go through [process]; false means they pass exactly as they are. */
    val active get() = style.reverbWet > 0f || style.panSeconds > 0f || style.widen != 1f ||
        wet > .001 || panDepth > .001 || abs(widen - 1.0) > .001

    /** Any thread: the style to glide to. The 8D pan starts from the middle each time it is picked. */
    fun set(s: SoundStyle) {
        if (s == style) return
        if (s.panSeconds > 0f) { phase = 0.0; panSeconds = s.panSeconds }
        style = s
    }

    /** A new format or a seek: the reverb starts empty and the style applies at once, with no glide. */
    fun configure(sampleRate: Int) {
        rate = sampleRate
        smoothK = 1 - exp(-1.0 / (rate * GLIDE_SECONDS))
        fun scaled(base: IntArray, spread: Int) = Array(base.size) { FloatArray(((base[it] + spread) * rate / 44_100.0).roundToInt().coerceAtLeast(1)) }
        combL = scaled(COMBS, 0); combR = scaled(COMBS, SPREAD)
        combAtL = IntArray(COMBS.size); combAtR = IntArray(COMBS.size)
        combLpL = DoubleArray(COMBS.size); combLpR = DoubleArray(COMBS.size)
        passL = scaled(PASSES, 0); passR = scaled(PASSES, SPREAD)
        passAtL = IntArray(PASSES.size); passAtR = IntArray(PASSES.size)
        phase = 0.0
        if (style.panSeconds > 0f) panSeconds = style.panSeconds
        wet = style.reverbWet.toDouble(); widen = style.widen.toDouble()
        panDepth = if (style.panSeconds > 0f) PAN_DEPTH else 0.0
        feedback = feedbackFor(style.reverbRoom); damp = style.reverbDamp.toDouble()
    }

    fun process(l: Float, r: Float) {
        wet += (style.reverbWet - wet) * smoothK
        widen += (style.widen - widen) * smoothK
        panDepth += ((if (style.panSeconds > 0f) PAN_DEPTH else 0.0) - panDepth) * smoothK
        feedback += (feedbackFor(style.reverbRoom) - feedback) * smoothK
        damp += (style.reverbDamp - damp) * smoothK
        if (!active) {
            // the glide home is done: snap to exact identity and drop whatever the tail still held
            if (wet != 0.0 || panDepth != 0.0 || widen != 1.0) {
                wet = 0.0; panDepth = 0.0; widen = 1.0
                combL.forEach { it.fill(0f) }; combR.forEach { it.fill(0f) }
                passL.forEach { it.fill(0f) }; passR.forEach { it.fill(0f) }
                combLpL.fill(0.0); combLpR.fill(0.0)
            }
            outL = l; outR = r; return
        }
        var a = l.toDouble(); var b = r.toDouble()
        if (widen != 1.0) { val m = (a + b) / 2; val s = (a - b) / 2 * widen; a = m + s; b = m - s }
        if (wet > 0.0) {
            // the combs are fed less the longer they ring, so a bigger room is not also a louder one
            val into = (a + b) / 2 * .18 * (1 - feedback)
            val revL = allpasses(passL, passAtL, combs(combL, combAtL, combLpL, into))
            val revR = allpasses(passR, passAtR, combs(combR, combAtR, combLpR, into))
            val dry = 1 - .6 * wet
            a = a * dry + revL * wet * 3
            b = b * dry + revR * wet * 3
        }
        if (panDepth > 0.0 && panSeconds > 0f) {
            phase += 1.0 / (rate * panSeconds)
            if (phase >= 1.0) phase -= 1.0
            // constant-power swing of the mixed-down sound, blended in by depth so the far ear never goes silent
            val angle = (sin(2 * PI * phase) + 1) * PI / 4
            val m = (a + b) / 2
            a += (m * cos(angle) * SQRT2 - a) * panDepth
            b += (m * sin(angle) * SQRT2 - b) * panDepth
        }
        outL = a.toFloat(); outR = b.toFloat()
    }

    private fun combs(buf: Array<FloatArray>, at: IntArray, lp: DoubleArray, input: Double): Double {
        var sum = 0.0
        for (i in buf.indices) {
            val line = buf[i]; val pos = at[i]; val y = line[pos].toDouble()
            lp[i] += (y - lp[i]) * (1 - damp)
            line[pos] = (input + lp[i] * feedback).toFloat()
            at[i] = if (pos + 1 == line.size) 0 else pos + 1
            sum += y
        }
        return sum
    }

    private fun allpasses(buf: Array<FloatArray>, at: IntArray, input: Double): Double {
        var x = input
        for (i in buf.indices) {
            val line = buf[i]; val pos = at[i]
            val y = -x + line[pos]
            line[pos] = (x + y * .5).toFloat()
            at[i] = if (pos + 1 == line.size) 0 else pos + 1
            x = y
        }
        return x
    }

    private companion object {
        /** Comb and allpass lengths at 44.1 kHz, the classic Freeverb set; the right side runs [SPREAD] samples longer. */
        val COMBS = intArrayOf(1116, 1188, 1277, 1356, 1422, 1491, 1557, 1617)
        val PASSES = intArrayOf(556, 441, 341, 225)
        const val SPREAD = 23
        const val PAN_DEPTH = .9
        const val GLIDE_SECONDS = .03
        val SQRT2 = sqrt(2.0)
        fun feedbackFor(room: Float) = .72 + .22 * room
    }
}
