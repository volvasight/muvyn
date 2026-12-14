package com.volvasight.muvyn.desktop

import org.junit.Assert.assertEquals
import org.junit.Test

class MpvCloseTest {
    /** Closing a player (the second one, after a crossfade) breaks its socket on purpose: nothing goes to the log. */
    @Test fun closingAPlayerIsQuiet() {
        val errors = java.util.Collections.synchronizedList(mutableListOf<Throwable>())
        val before = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { _, e -> errors += e }
        try {
            repeat(5) { Mpv(listOf("--ao=null")) { _, _ -> }.apply { repeat(50) { command("get_property", "volume") }; observe(1, "volume") }.close() }
            Thread.sleep(1000)
        } finally { Thread.setDefaultUncaughtExceptionHandler(before) }
        assertEquals(emptyList<Throwable>(), errors.toList())
    }

    /** A step still running when the player closed (a crossfade, the next song) talks to the closed mpv: dropped, not a crash. */
    @Test fun commandsAfterCloseAreDropped() {
        val mpv = Mpv(listOf("--ao=null")) { _, _ -> }
        mpv.close()
        Thread.sleep(1000)
        repeat(20) { mpv.set("volume", 50.0) }
    }
}
