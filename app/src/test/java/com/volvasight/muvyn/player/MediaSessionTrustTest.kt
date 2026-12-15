package com.volvasight.muvyn.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MediaSessionTrustTest {
    private val own = "id.volvasight.muvyn"
    private val ownUid = 10234

    private fun tier(pkg: String, uid: Int, trusted: Boolean = false, verified: Boolean = true) =
        controllerTier(pkg, uid, trusted, verified, own, ownUid)

    @Test fun theAppItselfIsOwn() {
        assertEquals(ControllerTier.OWN, tier(own, ownUid))
        // the same app under another profile: another uid, its verified package
        assertEquals(ControllerTier.OWN, tier(own, ownUid + 100_000))
        // an unverified claim to the package is not the app
        assertEquals(ControllerTier.THIRD_PARTY, tier(own, 10999, verified = false))
    }

    @Test fun systemAndKnownControllersAreTrusted() {
        assertEquals(ControllerTier.TRUSTED, tier("android", 1000))
        assertEquals(ControllerTier.TRUSTED, tier("com.android.systemui", 1000))
        assertEquals(ControllerTier.TRUSTED, tier("com.android.bluetooth", 1002))
        assertEquals(ControllerTier.TRUSTED, tier("com.google.android.projection.gearhead", 10123))
        // media3's word: MEDIA_CONTENT_CONTROL or an enabled notification listener
        assertEquals(ControllerTier.TRUSTED, tier("com.example.watch", 10456, trusted = true))
    }

    @Test fun anyoneElseIsAThirdParty() {
        assertEquals(ControllerTier.THIRD_PARTY, tier("com.example.other", 10456))
        assertEquals(ControllerTier.THIRD_PARTY, tier("androidx.media3.session.MediaSession.ControllerInfo.LEGACY_CONTROLLER_PACKAGE_NAME", -1))
    }

    @Test fun onlyTheAppsOwnPlaceholderItemIsTakenFromOutside() {
        assertEquals("dQw4w9WgXcQ", externalSongId("dQw4w9WgXcQ", "music://song/dQw4w9WgXcQ"))
        assertEquals("dQw4w9WgXcQ", externalSongId("dQw4w9WgXcQ", "music://song/dQw4w9WgXcQ?t=Title&a=Artist"))
        // an address of the other app's choosing, however it is dressed
        assertNull(externalSongId("dQw4w9WgXcQ", "https://example.com/song.mp3"))
        assertNull(externalSongId("dQw4w9WgXcQ", "http://192.168.1.1/admin"))
        assertNull(externalSongId("dQw4w9WgXcQ", "file:///data/data/id.volvasight.muvyn/databases/x"))
        assertNull(externalSongId("dQw4w9WgXcQ", "content://media/external/audio/1"))
        assertNull(externalSongId("dQw4w9WgXcQ", null))
        // media id and placeholder must name the same eleven-character song
        assertNull(externalSongId("dQw4w9WgXcQ", "music://song/aaaaaaaaaaa"))
        assertNull(externalSongId("short", "music://song/short"))
        assertNull(externalSongId("local:42", "music://song/local%3A42"))
        assertNull(externalSongId("radio:abc", "https://example.com/stream"))
    }
}
