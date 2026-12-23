package com.volvasight.muvyn.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IslandTest {
    @Test
    fun tapWakesOpensAndRests() {
        assertEquals(IslandMode.Pill, islandTap(IslandMode.Rest))
        assertEquals(IslandMode.Expanded, islandTap(IslandMode.Pill))
        assertEquals(IslandMode.Rest, islandTap(IslandMode.Expanded))
    }

    @Test
    fun swipeDownExpandsToTheMiniPlayer() {
        assertEquals(IslandMode.Expanded, islandSwipeDown(IslandMode.Rest))
        assertEquals(IslandMode.Expanded, islandSwipeDown(IslandMode.Pill))
        assertEquals(IslandMode.Expanded, islandSwipeDown(IslandMode.Expanded))
    }

    @Test
    fun swipeUpRestsBehindTheCameraFromEitherSize() {
        assertEquals(IslandMode.Rest, islandSwipeUp(IslandMode.Pill))
        assertEquals(IslandMode.Rest, islandSwipeUp(IslandMode.Expanded))
        assertEquals(IslandMode.Rest, islandSwipeUp(IslandMode.Rest))
    }

    @Test
    fun newSongOrLineWakesRestingIslandButKeepsMiniPlayerOpen() {
        assertEquals(IslandMode.Pill, islandSongChanged(IslandMode.Rest))
        assertEquals(IslandMode.Pill, islandSongChanged(IslandMode.Pill))
        assertEquals(IslandMode.Expanded, islandSongChanged(IslandMode.Expanded))
        assertEquals(IslandMode.Pill, islandLineChanged(IslandMode.Rest))
        assertEquals(IslandMode.Expanded, islandLineChanged(IslandMode.Expanded))
    }

    @Test
    fun restingPillIsCameraSizedNotASliceOfTheScreen() {
        // Tepi proportions: ~30dp tall, ~66dp wide at rest, hiding at the camera
        assertEquals(30, ISLAND_REST_HEIGHT_DP)
        assertEquals(66, ISLAND_REST_WIDTH_DP)
        // Awake caps are Tepi's row/panel maxima, still bounded (and the code
        // further caps both to screen width minus 16dp), never a screen slice
        assertEquals(480, ISLAND_PILL_MAX_WIDTH_DP)
        assertEquals(380, ISLAND_PANEL_MAX_WIDTH_DP)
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
