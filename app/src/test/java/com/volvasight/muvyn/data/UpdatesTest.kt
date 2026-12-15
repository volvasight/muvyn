package com.volvasight.muvyn.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Before
import org.junit.Test
import java.io.File
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class UpdatesTest {
    @Before fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())
    @After fun tearDown() = Dispatchers.resetMain()

    private fun release(version: String) = Release(version, "notes $version", "https://x/$version.apk", 1)

    /** An Updates on version 0.1.7 whose GitHub answers [answers] in turn; downloads and installs are recorded. */
    private class FakeGitHub(vararg answers: () -> Release?) {
        val queue = ArrayDeque(answers.toList())
        val downloaded = mutableListOf<String>()
        val installed = mutableListOf<String>()
        val updates: Updates

        init {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val prefs = context.getSharedPreferences("updates-test-${System.nanoTime()}", Context.MODE_PRIVATE)
            updates = Updates(context, OkHttpClient(), prefs, "0.1.7", now = { 1_000_000L })
            updates.latestFetcher = { queue.removeFirst()() }
            updates.apkFetcher = { r -> downloaded += r.version; File("muvyn-${r.version}.apk") }
            updates.installer = { f -> installed += f.name }
        }

        fun awaitState(what: String, ok: (UpdateState) -> Boolean) {
            val deadline = System.currentTimeMillis() + 5_000
            while (!ok(updates.state.value)) {
                if (System.currentTimeMillis() > deadline) throw AssertionError("waiting for $what, state is ${updates.state.value}")
                Thread.sleep(10)
            }
        }
    }
    @Test fun comparesVersionsByNumber() {
        assertTrue(isNewer("0.2.0", "0.1.0"))
        assertTrue(isNewer("v0.10.0", "0.9.2"))
        assertTrue(isNewer("1.0", "0.9.9"))
        assertFalse(isNewer("0.1.0", "0.1.0"))
        assertFalse(isNewer("v0.1.0", "0.2.0"))
    }

    @Test fun readsGithubsLatestRelease() {
        val json = """
            {"tag_name":"v0.2.0","body":"Search and order inside playlists.\n\n- More\n",
             "assets":[{"name":"notes.txt","browser_download_url":"https://x/notes.txt","size":3},
                       {"name":"muvyn-0.2.0.apk","browser_download_url":"https://x/muvyn-0.2.0.apk","size":7100000}]}
        """.trimIndent()
        val r = parseRelease(json)!!
        assertEquals("0.2.0", r.version)
        assertEquals("https://x/muvyn-0.2.0.apk", r.apkUrl)
        assertEquals(7_100_000L, r.sizeBytes)
        assertEquals("Search and order inside playlists.", r.headline)
    }

    @Test fun releaseWithoutApkIsIgnored() = assertNull(parseRelease("""{"tag_name":"v9.0.0","body":"","assets":[]}"""))

    @Test fun headlineSkipsMarkdownMarks() = assertEquals("New things", Release("1", "\n## New things\nmore", "", 0).headline)

    @Test fun skipsDesktopReleasesWhenLookingForThePhones() {
        val json = """
            [{"tag_name":"desktop-v1.1.0","body":"New Home","assets":[{"name":"MUVYN-1.1.0-x86_64.AppImage","browser_download_url":"https://x/a","size":1}]},
             {"tag_name":"android-v1.0.2","body":"Next","prerelease":true,"assets":[{"name":"muvyn-1.0.2.apk","browser_download_url":"https://x/p","size":1}]},
             {"tag_name":"android-v1.0.1","body":"Fixes","assets":[{"name":"muvyn-1.0.1.apk","browser_download_url":"https://x/b","size":2}]},
             {"tag_name":"v1.0.0","body":"First","assets":[{"name":"muvyn-1.0.0.apk","browser_download_url":"https://x/c","size":3}]}]
        """.trimIndent()
        val r = newestPhoneRelease(json)!!
        assertEquals("1.0.1", r.version)
        assertEquals("https://x/b", r.apkUrl)
        assertEquals(listOf("1.0.2", "1.0.1", "1.0.0"), parseReleases(json).map { it.version })
    }

    @Test fun checksAgainOnceTheLastAnswerIsAnHourOld() {
        val hour = 60 * 60 * 1000L
        assertFalse(shouldCheck(1_000_000L, 1_000_000L))
        assertFalse(shouldCheck(1_000_000L + hour, 1_000_000L))
        assertTrue(shouldCheck(1_000_000L + hour + 1, 1_000_000L))
        assertTrue(shouldCheck(10_000_000L, 0))
    }

    @Test fun oneTapSkipsStraightToTheNewestRelease() {
        // offered 0.1.8 by an older check; by the time Update is tapped, 0.1.9 is out
        val fake = FakeGitHub({ release("0.1.8") }, { release("0.1.9") })
        fake.updates.check()
        fake.awaitState("0.1.8 offered") { it is UpdateState.Available && it.release.version == "0.1.8" }
        fake.updates.update()
        fake.awaitState("0.1.9 ready") { it is UpdateState.Ready && it.release.version == "0.1.9" }
        assertEquals(listOf("0.1.9"), fake.downloaded)
        assertEquals(listOf("muvyn-0.1.9.apk"), fake.installed)
    }

    @Test fun aFailedRecheckStillDownloadsWhatWasOffered() {
        val fake = FakeGitHub({ release("0.1.8") }, { error("offline") })
        fake.updates.check()
        fake.awaitState("0.1.8 offered") { it is UpdateState.Available }
        fake.updates.update()
        fake.awaitState("0.1.8 ready") { it is UpdateState.Ready && it.release.version == "0.1.8" }
        assertEquals(listOf("0.1.8"), fake.downloaded)
    }

    @Test fun aDownloadedUpdateIsReplacedWhenANewerOneAppears() {
        val fake = FakeGitHub({ release("0.1.8") }, { release("0.1.8") }, { release("0.1.8") }, { release("0.1.9") })
        fake.updates.check()
        fake.awaitState("0.1.8 offered") { it is UpdateState.Available }
        fake.updates.update()
        fake.awaitState("0.1.8 ready") { it is UpdateState.Ready && it.release.version == "0.1.8" }
        // tapping again with nothing newer installs the download already on the phone, no second download
        fake.updates.update()
        val deadline = System.currentTimeMillis() + 5_000
        while (fake.installed.size < 2 && System.currentTimeMillis() < deadline) Thread.sleep(10)
        assertEquals(listOf("muvyn-0.1.8.apk", "muvyn-0.1.8.apk"), fake.installed)
        assertEquals(listOf("0.1.8"), fake.downloaded)
        // and once 0.1.9 is out, the next tap downloads that instead of installing the old file
        fake.updates.update()
        fake.awaitState("0.1.9 ready") { it is UpdateState.Ready && it.release.version == "0.1.9" }
        assertEquals(listOf("0.1.8", "0.1.9"), fake.downloaded)
    }
}
