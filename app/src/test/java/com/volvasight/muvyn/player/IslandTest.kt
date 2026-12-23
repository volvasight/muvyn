package com.volvasight.muvyn.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IslandTest {
    @Test
    fun tapTogglesPillAndMiniPlayer() {
        assertEquals(IslandMode.Expanded, islandTap(IslandMode.Pill))
        assertEquals(IslandMode.Pill, islandTap(IslandMode.Expanded))
        // a hidden island does not answer taps it never received
        assertEquals(IslandMode.Hidden, islandTap(IslandMode.Hidden))
    }

    @Test
    fun swipeUpHidesFromEitherSize() {
        assertEquals(IslandMode.Hidden, islandSwipeUp(IslandMode.Pill))
        assertEquals(IslandMode.Hidden, islandSwipeUp(IslandMode.Expanded))
    }

    @Test
    fun newSongBringsHiddenIslandBackAsPillOnly() {
        assertEquals(IslandMode.Pill, islandSongChanged(IslandMode.Hidden))
        assertEquals(IslandMode.Pill, islandSongChanged(IslandMode.Pill))
        // an open mini player keeps its size across songs
        assertEquals(IslandMode.Expanded, islandSongChanged(IslandMode.Expanded))
    }

    @Test
    fun islandStartsOnlyWhenSwitchAndOverlayPermissionAreBothOn() {
        assertEquals(IslandStartDecision.Start, islandStartDecision(enabled = true, canDraw = true))
        // Permission not granted yet: keep the switch on and retry on resume,
        // rather than treating it as off or starting without permission.
        assertEquals(
            IslandStartDecision.WaitForPermission,
            islandStartDecision(enabled = true, canDraw = false),
        )
        assertEquals(IslandStartDecision.Stop, islandStartDecision(enabled = false, canDraw = true))
        assertEquals(IslandStartDecision.Stop, islandStartDecision(enabled = false, canDraw = false))
    }

    @Test
    fun lockLyricsOnlyWhileEnabledPlayingWithALine() {
        assertTrue(lockLyricsVisible(enabled = true, playing = true, line = "baris ini"))
        assertFalse(lockLyricsVisible(enabled = false, playing = true, line = "baris ini"))
        assertFalse(lockLyricsVisible(enabled = true, playing = false, line = "baris ini"))
        assertFalse(lockLyricsVisible(enabled = true, playing = true, line = null))
        assertFalse(lockLyricsVisible(enabled = true, playing = true, line = "  "))
    }
}
