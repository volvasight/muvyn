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
    fun feedLinesAdvanceWithThePlayheadWhileMinimized() {
        // Kyra v0.1.67 video: one line stuck, seekbar frozen at 0:23. The
        // feed reads the live playhead each tick, so lines must move with it.
        val timed = listOf(0L to "first", 20_000L to "second", 23_000L to "third", 40_000L to "fourth")
        assertEquals("first" to "second", islandFeedLines(timed, emptyList(), 0))
        assertEquals("second" to "third", islandFeedLines(timed, emptyList(), 21_000))
        assertEquals("third" to "fourth", islandFeedLines(timed, emptyList(), 23_000))
        assertEquals("fourth" to null, islandFeedLines(timed, emptyList(), 90_000))
        assertEquals("a" to "b", islandFeedLines(emptyList(), listOf(" a ", "", "b"), 5_000))
    }

    @Test
    fun restingTouchTargetReachesFarBelowTheCamera() {
        assertEquals(56 to 96, islandTouchPadsDp(IslandMode.Rest))
        assertEquals(36 to 64, islandTouchPadsDp(IslandMode.Pill))
        assertEquals(16 to 24, islandTouchPadsDp(IslandMode.Expanded))
    }

    @Test
    fun wakeRingPulsesBreathesAndHonoursTheSwitch() {
        // flash wins while the call lands, breathing holds the window,
        // window closed means dark, and Penanda panggilan off means dark
        assertEquals(1f, islandWakeRingStrength(true, 1f, false, 0.3f), 0f)
        assertEquals(0.6f, islandWakeRingStrength(true, 0f, true, 0.6f), 0f)
        assertEquals(0f, islandWakeRingStrength(true, 0f, false, 0.6f), 0f)
        assertEquals(0f, islandWakeRingStrength(false, 1f, true, 0.6f), 0f)
    }

    @Test
    fun longLyricStaysOneLineAndShrinksToFit() {
        // Kyra v0.1.70 vs Tepi: pill too big, two lines, washed black.
        // One still line, font shrinks until it fits, pure OLED black.
        val long = "No one can save me and you know I don't want the attention"
        assertEquals(long, islandPillLyric(long))
        assertEquals(1, islandPillLyric(long).lines().size)
        assertEquals(320, ISLAND_PILL_WIDTH_DP)
        assertEquals(32, ISLAND_PILL_LYRIC_HEIGHT_DP)
        assertEquals(0xFF000000.toInt(), ISLAND_BODY_COLOR)
        // fits already: base size kept; twice too wide: half size;
        // absurdly wide: floored, never unreadable
        assertEquals(13.5f, islandPillTextSizeSp(100f, 200f, 13.5f), 0f)
        assertEquals(6.75f.coerceAtLeast(ISLAND_PILL_MIN_TEXT_SP),
            islandPillTextSizeSp(400f, 200f, 13.5f), 0f)
        assertEquals(10.8f, islandPillTextSizeSp(250f, 200f, 13.5f), 0.01f)
        assertEquals(ISLAND_PILL_MIN_TEXT_SP,
            islandPillTextSizeSp(4000f, 200f, 13.5f), 0f)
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
