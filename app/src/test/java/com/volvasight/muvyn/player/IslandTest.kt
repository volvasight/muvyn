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
        // Awake size is fixed: lyric fits inside, island never follows it
        assertEquals(340, ISLAND_FIXED_WIDTH_DP)
    }

    @Test
    fun restingIslandStaysVisibleOnTheCamera() {
        // Kyra v0.1.65 video: Rest faded to alpha 0 and vanished entirely.
        // The body must stay fully visible in every mode.
        assertEquals(1f, islandBodyAlpha(IslandMode.Rest), 0f)
        assertEquals(1f, islandBodyAlpha(IslandMode.Pill), 0f)
        assertEquals(1f, islandBodyAlpha(IslandMode.Expanded), 0f)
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
    fun lyricRowStaysUpWhilePlaying() {
        assertEquals(null, islandPillRestsAfterMs(playing = true))
        assertEquals(20_000L, islandPillRestsAfterMs(playing = false))
        // Tepi panel sizes
        assertEquals(4, ISLAND_SEEK_TRACK_DP)
        assertEquals(22, ISLAND_ICON_DP)
        assertEquals(28, ISLAND_PLAY_ICON_DP)
        assertEquals(64, ISLAND_BUTTON_GAP_DP)
    }
}
