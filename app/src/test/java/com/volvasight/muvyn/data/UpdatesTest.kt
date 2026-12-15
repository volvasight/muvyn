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
            updates.apkFetcher = { r ->
                downloaded += r.version
                File.createTempFile("muvyn-${r.version}", ".apk").apply { writeBytes(byteArrayOf(1)); deleteOnExit() }
            }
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
        assertEquals(1, fake.installed.size)
        assertTrue(fake.installed[0].startsWith("muvyn-0.1.9"))
    }

    @Test fun aFailedRecheckStillDownloadsWhatWasOffered() {
        val fake = FakeGitHub({ release("0.1.8") }, { error("offline") })
        fake.updates.check()
        fake.awaitState("0.1.8 offered") { it is UpdateState.Available }
        fake.updates.update()
        fake.awaitState("0.1.8 ready") { it is UpdateState.Ready && it.release.version == "0.1.8" }
        assertEquals(listOf("0.1.8"), fake.downloaded)
    }

    @Test fun onlyGithubHostsMayServeAnUpdate() {
        assertTrue(updateHostAllowed("https://github.com/volvasight/muvyn/releases/download/v0.2.0/MUVYN.apk"))
        assertTrue(updateHostAllowed("https://objects.githubusercontent.com/github-production-release-asset/x"))
        assertTrue(updateHostAllowed("https://release-assets.githubusercontent.com/x"))
        assertFalse(updateHostAllowed("http://github.com/volvasight/muvyn/releases/download/v0.2.0/MUVYN.apk"))
        assertFalse(updateHostAllowed("https://github.com.evil.example/MUVYN.apk"))
        assertFalse(updateHostAllowed("https://evil.example/MUVYN.apk"))
        assertFalse(updateHostAllowed("not a link"))
    }

    @Test fun theChecksumListIsReadByName() {
        val hex = "a".repeat(64)
        val other = "b".repeat(64)
        assertEquals(hex, checksumFor("$hex  MUVYN.apk\n", "MUVYN.apk"))
        assertEquals(hex, checksumFor("$other  notes.txt\n$hex *MUVYN.apk\n", "MUVYN.apk"))
        // the only APK in the list is the one, whatever this release calls it
        assertEquals(hex, checksumFor("$hex  muvyn-0.2.0.apk\n", "MUVYN.apk"))
        assertNull(checksumFor("$other  notes.txt\n", "MUVYN.apk"))
        assertNull(checksumFor("not a checksum list", "MUVYN.apk"))
        assertTrue(checksumMatches(hex, hex.uppercase()))
        assertFalse(checksumMatches(hex, other))
        assertFalse(checksumMatches(null, hex))
        assertFalse(checksumMatches("short", hex))
    }

    @Test fun aReleaseCarriesItsChecksumAndSumsLink() {
        val hex = "c".repeat(64)
        val json = """
            {"tag_name":"v0.2.0","body":"notes",
             "assets":[{"name":"MUVYN.apk","browser_download_url":"https://github.com/x/MUVYN.apk","size":10,"digest":"sha256:$hex"},
                       {"name":"SHA256SUMS.txt","browser_download_url":"https://github.com/x/SHA256SUMS.txt","size":80}]}
        """.trimIndent()
        val r = parseRelease(json)!!
        assertEquals("MUVYN.apk", r.apkName)
        assertEquals(hex, r.sha256)
        assertEquals("https://github.com/x/SHA256SUMS.txt", r.sumsUrl)
    }

    @Test fun aWithdrawnOfferIsNotInstalled() {
        // 0.1.9 was offered, then withdrawn: GitHub's newest is 0.1.8 again, and that is what Update goes to
        val fake = FakeGitHub({ release("0.1.9") }, { release("0.1.8") })
        fake.updates.check()
        fake.awaitState("0.1.9 offered") { it is UpdateState.Available && it.release.version == "0.1.9" }
        fake.updates.update()
        fake.awaitState("0.1.8 ready") { it is UpdateState.Ready && it.release.version == "0.1.8" }
        assertEquals(listOf("0.1.8"), fake.downloaded)
    }

    @Test fun aDownloadedFileThatWentBadIsFetchedAgain() {
        val fake = FakeGitHub({ release("0.1.8") }, { release("0.1.8") }, { release("0.1.8") })
        fake.updates.check()
        fake.awaitState("0.1.8 offered") { it is UpdateState.Available }
        fake.updates.update()
        fake.awaitState("0.1.8 ready") { it is UpdateState.Ready }
        // the file on the phone is damaged after the download: the next tap fetches it again, not installs it
        (fake.updates.state.value as UpdateState.Ready).file.writeBytes(byteArrayOf(1, 2, 3))
        fake.updates.update()
        fake.awaitState("0.1.8 downloaded again") { fake.downloaded.size == 2 && it is UpdateState.Ready }
        assertEquals(listOf("0.1.8", "0.1.8"), fake.downloaded)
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
        assertEquals(2, fake.installed.size)
        assertEquals(fake.installed[0], fake.installed[1])
        assertEquals(listOf("0.1.8"), fake.downloaded)
        // and once 0.1.9 is out, the next tap downloads that instead of installing the old file
        fake.updates.update()
        fake.awaitState("0.1.9 ready") { it is UpdateState.Ready && it.release.version == "0.1.9" }
        assertEquals(listOf("0.1.8", "0.1.9"), fake.downloaded)
    }
}
