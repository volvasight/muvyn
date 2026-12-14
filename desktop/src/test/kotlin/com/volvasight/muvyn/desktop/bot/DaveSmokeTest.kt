package com.volvasight.muvyn.desktop.bot

import org.junit.Assert.assertTrue
import org.junit.Test

/** Skia and Discord's voice encryption each carry C++ stream code: loaded after Skia, the encryption's crashes the app. */
class DaveSmokeTest {
    @Test fun voiceEncryptionLoadedBeforeSkiaWorks() {
        assertTrue(loadVoiceEncryption())
        org.jetbrains.skia.Surface.makeRasterN32Premul(10, 10).close()
        // what joining a voice channel does; before the fix the whole test JVM died here
        daveFactory().createDaveSession(noDaveCallbacks(), 1576277236971999343L, 1L).destroy()
    }
}
