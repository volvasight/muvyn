package com.volvasight.muvyn.data

import kotlin.math.pow

/**
 * Auto-offset, adapted from the idea in Mochy Music (realidkroo/Mochy-Music, GPL-3.0; credit
 * kept): the app listens to the song as it plays and lines the lyrics up itself. MUVYN's
 * version is deliberately smaller — a manual button, on-device only, and the answer is a
 * suggestion the listener can refuse, never applied behind their back.
 *
 * The sung clock is position + shift, so a line starting at L should light when the voice
 * actually starts at O: shift = L - O. [estimateLyricsShift] votes with every (onset, line)
 * pair inside ±3 s and takes the shift the most lines agree on.
 */
data class ShiftSuggestion(val shiftMs: Int, val linesMatched: Int, val sure: Boolean)

fun estimateLyricsShift(lineStartsMs: List<Long>, onsetsMs: List<Long>): ShiftSuggestion? {
    if (lineStartsMs.size < 3 || onsetsMs.size < 3) return null
    // bin candidate shifts to 100 ms; a line votes once per bin however many onsets land in it
    val votes = HashMap<Int, MutableSet<Int>>()
    val diffs = HashMap<Int, MutableList<Long>>()
    lineStartsMs.forEachIndexed { line, start ->
        for (onset in onsetsMs) {
            val shift = start - onset
            if (shift in -3_000..3_000) {
                val bin = (shift / 100).toInt()
                votes.getOrPut(bin) { mutableSetOf() }.add(line)
                diffs.getOrPut(bin) { mutableListOf() }.add(shift)
            }
        }
    }
    val ranked = votes.entries.sortedByDescending { it.value.size }
    val best = ranked.firstOrNull() ?: return null
    if (best.value.size < 3) return null
    val runnerUp = ranked.getOrNull(1)?.value?.size ?: 0
    val inBin = diffs[best.key].orEmpty().sorted()
    val median = inBin[inBin.size / 2]
    // round to the same tenth-of-a-second step the manual buttons use
    val shift = (median / 100 * 100).toInt()
    return ShiftSuggestion(shift, best.value.size, sure = best.value.size >= 5 && best.value.size > runnerUp + 1)
}

/**
 * Voice onsets from spectrum pictures (30 a second, [com.volvasight.muvyn.player.Spectrum]
 * bands): the vocal range (about 300 Hz–3.4 kHz) jumping up after being quieter. Beats jump
 * too, which is why the estimator asks many lines to agree before it suggests anything.
 * Returns onset times in milliseconds from the first frame.
 */
fun vocalOnsets(frames: List<FloatArray>, frameMs: Long = 33): List<Long> {
    if (frames.size < 10) return emptyList()
    val energy = frames.map { frame ->
        var sum = 0.0
        for (b in 10..22) if (b < frame.size) sum += 10.0.pow(frame[b] / 10.0)
        sum
    }
    val out = mutableListOf<Long>()
    var floor = energy.take(10).average()
    var lastOnset = -10
    for (i in 2 until energy.size) {
        floor = floor * .97 + energy[i] * .03
        val rise = energy[i] / (energy[i - 2] + 1e-12)
        if (energy[i] > floor * 2.2 && rise > 1.8 && i - lastOnset >= 8) {
            out.add(i * frameMs)
            lastOnset = i
        }
    }
    return out
}
