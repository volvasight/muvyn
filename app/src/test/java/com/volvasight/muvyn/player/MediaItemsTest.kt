package com.volvasight.muvyn.player

import com.volvasight.muvyn.data.source.Song
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MediaItemsTest {
    @Test fun theArtistsChannelSurvivesTheQueue() {
        val song = Song("g9XtGlfPCvw", "Beautifully Unfinished", "KALA Music", 200, null,
            artistUrl = "https://www.youtube.com/@KALA-dark")
        val back = song.toMediaItem(trim = null).toSong()
        assertEquals("https://www.youtube.com/@KALA-dark", back.artistUrl)
        assertEquals(song.id, back.id)
        assertEquals(song.artist, back.artist)
    }
}
