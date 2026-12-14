package com.volvasight.muvyn.desktop

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** An add-on's copy is kept and found like Monochrome's, under its own origin. */
class ReplayOriginTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun anAddOnCopyIsKeptAndFound() {
        val dir = tmp.newFolder("replay")
        val store = ReplayStore(OkHttpClient(), CoroutineScope(SupervisorJob() + Dispatchers.IO), dir) { 0 }
        try {
            assertTrue(store.install("yt:1", "youtube", store.incoming("yt:1", "youtube").apply { writeText("opus") }))
            assertTrue(store.install("yt:1", "addon-hifi-box", store.incoming("yt:1", "addon-hifi-box").apply { writeText("flac") }))
            assertEquals(File(dir, "yt_1.addon-hifi-box").path to "addon-hifi-box", store.best("yt:1"))
            assertFalse("the poorer copy went", File(dir, "yt_1.youtube").exists())
        } finally { store.close() }
    }
}
