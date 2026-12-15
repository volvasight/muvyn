package com.volvasight.muvyn.player

import androidx.media3.common.Player
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackRulesTest {
    @Test fun rejectedLinkIsRetriedOncePerSong() {
        val r = OneRetryPerSong()
        assertTrue(r.allow("a"))
        assertFalse(r.allow("a"))
        assertTrue(r.allow("b"))
    }

    @Test fun successGivesTheSongAnotherRetry() {
        val r = OneRetryPerSong()
        r.allow("a")
        r.reset("a")
        assertTrue(r.allow("a"))
    }

    @Test fun idlePlayerMustBePreparedBeforePlay() {
        assertTrue(needsPrepare(Player.STATE_IDLE))
        assertFalse(needsPrepare(Player.STATE_READY))
        assertFalse(needsPrepare(Player.STATE_BUFFERING))
    }

    @Test fun radioReconnectIsBoundedAndEarnedBack() {
        val r = RadioReconnect()
        assertEquals(2_000L, r.nextPauseMs())
        assertEquals(5_000L, r.nextPauseMs())
        assertEquals(10_000L, r.nextPauseMs())
        assertNull(r.nextPauseMs()) // a dead station is left failed, not reconnected forever
        r.reset()
        assertEquals(2_000L, r.nextPauseMs())
    }

    @Test fun onlyConnectionErrorsReconnectRadio() {
        val net = androidx.media3.common.PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED
        val http = androidx.media3.common.PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS
        assertTrue(radioReconnectable(net, emptySequence()))
        assertTrue(radioReconnectable(http, sequenceOf(java.net.UnknownHostException())))
        assertFalse(radioReconnectable(http, sequenceOf(java.io.IOException("HTTP 404"))))
    }

    @Test fun aLongRadioPauseResumesAtTheLiveEdge() {
        assertFalse(shouldJumpToLive(30_000))
        assertTrue(shouldJumpToLive(60_000))
        assertTrue(shouldJumpToLive(3_600_000))
    }
}
