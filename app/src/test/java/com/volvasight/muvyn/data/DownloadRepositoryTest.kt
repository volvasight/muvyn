package com.volvasight.muvyn.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.volvasight.muvyn.data.db.AppDatabase
import com.volvasight.muvyn.data.db.toEntity
import com.volvasight.muvyn.data.source.MusicSource
import com.volvasight.muvyn.data.source.ResolvedStream
import com.volvasight.muvyn.data.source.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DownloadRepositoryTest {
    private lateinit var db: AppDatabase
    private lateinit var server: MockWebServer
    private lateinit var dir: File
    private val source = FakeMusicSource()
    private lateinit var repo: DownloadRepository
    private val audio = ByteArray(300_000) { (it % 251).toByte() }

    @Before fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), AppDatabase::class.java)
            .allowMainThreadQueries().build()
        server = MockWebServer().also { it.start() }
        dir = createTempDir("dlrepo")
        source.streamUrl = server.url("/a").toString()
        repo = DownloadRepository(dir, OkHttpClient(), StreamResolver(source) { 1_000L }, db.songs(), retryPauseMs = 0)
    }
    @After fun tearDown() { server.shutdown(); db.close(); dir.deleteRecursively() }

    private fun body() = MockResponse().setBody(Buffer().write(audio))

    @Test fun savesCompleteFile() = runBlocking {
        server.enqueue(body())
        repo.save(testSong)
        assertEquals(DownloadState.Saved, repo.state(testSong.id).value)
        val row = db.songs().get(testSong.id)!!
        assertNotNull(row.filePath)
        assertArrayEquals(audio, File(row.filePath!!).readBytes())
    }

    @Test fun interruptedDownloadFails() = runBlocking {
        repeat(4) { server.enqueue(body().setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY)) } // the first try and three retries
        repo.save(testSong)
        assertTrue(repo.state(testSong.id).value is DownloadState.Failed)
        assertNull(db.songs().get(testSong.id)?.filePath)
        assertEquals(emptyList<String>(), File(dir, "songs").listFiles().orEmpty().map { it.name })
    }

    @Test fun removeDeletesFile() = runBlocking {
        server.enqueue(body())
        repo.save(testSong)
        val path = db.songs().get(testSong.id)!!.filePath!!
        repo.remove(testSong.id)
        assertFalse(File(path).exists())
        assertNull(db.songs().get(testSong.id)!!.filePath)
        assertEquals(DownloadState.Idle, repo.state(testSong.id).value)
    }

    @Test fun leftoverPartFilesCleanedOnStart() = runBlocking {
        val songs = File(dir, "songs").apply { mkdirs() }
        File(songs, "old.part").writeText("half")
        val keep = File(songs, "keep.m4a").apply { writeText("whole") }
        // a whole file a saved row points at is kept; unreferenced ones are orphans (see orphanSongFiles)
        db.songs().upsert(Song("keep", "Keep", "Artist", 200, null).toEntity())
        db.songs().markSaved("keep", keep.absolutePath, null, 5)
        DownloadRepository(dir, OkHttpClient(), StreamResolver(source) { 1_000L }, db.songs())
        assertEquals(listOf("keep.m4a"), songs.listFiles()!!.map { it.name })
    }

    @Test fun progressNeverGoesBackwardsAndEndsSaved() = runBlocking {
        server.enqueue(body())
        val seen = mutableListOf<DownloadState>()
        val job = launch(Dispatchers.Unconfined) { repo.state(testSong.id).collect { seen += it } }
        repo.save(testSong)
        job.cancel()
        val progress = seen.filterIsInstance<DownloadState.Downloading>().map { it.progress }
        assertEquals(progress.sorted(), progress)
        assertTrue(progress.all { it in 0f..1f })
        assertEquals(DownloadState.Saved, seen.last())
    }

    private fun slowBody() = MockResponse().setBody(Buffer().write(audio)).throttleBody(100_000, 100, java.util.concurrent.TimeUnit.MILLISECONDS)

    @Test fun downloadSurvivesTheCallerGoingAway() = runBlocking<Unit> {
        server.enqueue(slowBody())
        val caller = launch(Dispatchers.Default) { repo.save(testSong) }
        kotlinx.coroutines.delay(150)
        caller.cancel() // the screen that started the save is gone
        withContext(Dispatchers.Default) { withTimeout(5_000) { repo.state(testSong.id).first { it == DownloadState.Saved } } }
        assertNotNull(db.songs().get(testSong.id)!!.filePath)
    }

    @Test fun secondSaveWhileDownloadingDoesNothing() = runBlocking<Unit> {
        server.enqueue(slowBody())
        val a = launch(Dispatchers.Default) { repo.save(testSong) }
        kotlinx.coroutines.delay(100)
        repo.save(testSong) // double tap
        a.join()
        assertEquals(1, server.requestCount)
        assertEquals(DownloadState.Saved, repo.state(testSong.id).value)
    }

    @Test fun asksForTheFileWithARangeSoYouTubeDoesNotThrottleIt() = runBlocking<Unit> {
        server.enqueue(body())
        repo.save(testSong)
        // measured: a plain GET crawls at ~33 KB/s, the same URL with range=0- arrives at ~12 MB/s
        assertTrue(server.takeRequest().path!!.contains("range=0-"))
    }

    @Test fun pendingListShowsTheSongTheMomentSaveStarts() = runBlocking<Unit> {
        server.enqueue(slowBody())
        val a = launch(Dispatchers.Default) { repo.save(testSong) }
        kotlinx.coroutines.delay(100)
        assertEquals(listOf(testSong.id), repo.pending.value.map { it.id })
        a.join()
        assertEquals(emptyList<String>(), repo.pending.value.map { it.id })
    }

    @Test fun removingWhileDownloadingDoesNotBringTheSongBack() = runBlocking<Unit> {
        server.enqueue(slowBody())
        val a = launch(Dispatchers.Default) { repo.save(testSong) }
        kotlinx.coroutines.delay(100)
        repo.remove(testSong.id)
        a.join()
        assertNull(db.songs().get(testSong.id)?.filePath)
        assertEquals(emptyList<String>(), File(dir, "songs").listFiles().orEmpty().map { it.name })
    }

    @Test fun failedDownloadAnnouncesTheSong() = runBlocking<Unit> {
        repeat(4) { server.enqueue(body().setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY)) }
        val seen = kotlinx.coroutines.CompletableDeferred<String>()
        val job = launch(Dispatchers.Unconfined) { repo.failures.collect { seen.complete(it.id) } }
        repo.save(testSong)
        assertEquals(testSong.id, withTimeout(5_000) { seen.await() })
        job.cancel()
    }

    @Test fun quietSaveFailsWithoutItsOwnMessage() = runBlocking<Unit> {
        repeat(4) { server.enqueue(body().setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY)) }
        val seen = java.util.concurrent.CopyOnWriteArrayList<String>()
        val job = launch(Dispatchers.Unconfined) { repo.failures.collect { seen.add(it.id) } }
        repo.save(testSong, quiet = true)
        job.cancel()
        assertEquals(listOf(testSong.id), repo.failed.value.map { it.id })
        assertEquals(emptyList<String>(), seen.toList())
    }

    @Test fun leftoverCancelMarkDoesNotDropTheNextSave() = runBlocking<Unit> {
        // a cancel that lands just after the last save ended leaves its mark behind
        @Suppress("UNCHECKED_CAST")
        (DownloadRepository::class.java.getDeclaredField("userCancelled").apply { isAccessible = true }.get(repo) as MutableSet<String>).add(testSong.id)
        server.enqueue(body())
        repo.save(testSong)
        assertEquals(DownloadState.Saved, repo.state(testSong.id).value)
        assertNotNull(db.songs().get(testSong.id)!!.filePath)
    }

    /** First request gets [cut] bytes of a longer promise and then the line drops; later ones go to [then]. */
    private fun dropsAfter(cut: Int, then: (RecordedRequest) -> MockResponse) {
        var first = true
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                if (first) { first = false; MockResponse().setBody(Buffer().write(audio, 0, cut)).setHeader("Content-Length", audio.size).setSocketPolicy(SocketPolicy.DISCONNECT_AT_END) } else then(request)
        }
    }

    @Test fun aDroppedConnectionContinuesWhereItStopped() = runBlocking<Unit> {
        dropsAfter(100_000) { r ->
            assertEquals("bytes=100000-", r.getHeader("Range"))
            MockResponse().setResponseCode(206).setBody(Buffer().write(audio, 100_000, audio.size - 100_000))
        }
        repo.save(testSong)
        assertEquals(DownloadState.Saved, repo.state(testSong.id).value)
        assertArrayEquals(audio, File(db.songs().get(testSong.id)!!.filePath!!).readBytes())
    }

    @Test fun anExpiredLinkMidSaveStartsTheFileOver() = runBlocking<Unit> {
        var second = true
        dropsAfter(100_000) { r ->
            if (second) { second = false; MockResponse().setResponseCode(403) } // the link died while the save was cut off
            // the new link is another copy: asked from byte 100000 it would hand over the rest of a different file
            else if (r.getHeader("Range") != null) MockResponse().setResponseCode(206).setBody(Buffer().write(ByteArray(200_000) { 7 }))
            else body()
        }
        repo.save(testSong)
        assertEquals(DownloadState.Saved, repo.state(testSong.id).value)
        assertArrayEquals(audio, File(db.songs().get(testSong.id)!!.filePath!!).readBytes())
    }

    @Test fun aServerThatIgnoresTheRangeSendsItAllAgain() = runBlocking<Unit> {
        dropsAfter(100_000) { body() }
        repo.save(testSong)
        assertEquals(DownloadState.Saved, repo.state(testSong.id).value)
        assertArrayEquals(audio, File(db.songs().get(testSong.id)!!.filePath!!).readBytes())
    }

    /** Waits (up to 5 s) until [check] holds. */
    private suspend fun until(check: () -> Boolean) = withContext(Dispatchers.Default) { withTimeout(5_000) { while (!check()) kotlinx.coroutines.delay(10) } }

    private fun songsNamed(n: Int) = List(n) { Song("s$it", "Title $it", "Artist", 200, null) }

    @Test fun onlyThreeDownloadAtOnce() = runBlocking<Unit> {
        val list = songsNamed(5)
        repeat(5) { server.enqueue(slowBody()) }
        val saves = list.map { s -> launch(Dispatchers.Default) { repo.save(s) } }
        // saves 4 and 5 may not have reached the line yet when the third request lands
        until { server.requestCount >= 3 && list.count { repo.state(it.id).value == DownloadState.Waiting } == 2 }
        assertEquals(3, server.requestCount)
        assertEquals(2, list.count { repo.state(it.id).value == DownloadState.Waiting })
        withTimeout(10_000) { saves.forEach { it.join() } }
        assertEquals(5, server.requestCount)
        list.forEach { assertEquals(DownloadState.Saved, repo.state(it.id).value) }
    }

    @Test fun cancelWhileWaitingNeverDownloads() = runBlocking<Unit> {
        val list = songsNamed(4)
        repeat(4) { server.enqueue(slowBody()) }
        val saves = list.map { s -> launch(Dispatchers.Default) { repo.save(s) } }
        // the four start in any order, so cancel whichever one is left in line
        until { server.requestCount >= 3 && list.any { repo.state(it.id).value == DownloadState.Waiting } }
        val last = list.first { repo.state(it.id).value == DownloadState.Waiting }
        repo.cancel(last.id)
        withTimeout(10_000) { saves.forEach { it.join() } }
        assertEquals(3, server.requestCount)
        assertEquals(DownloadState.Idle, repo.state(last.id).value)
        assertFalse(repo.pending.value.any { it.id == last.id })
        assertFalse(repo.failed.value.any { it.id == last.id })
    }

    @Test fun cancelMidDownloadStopsAndLeavesNothing() = runBlocking<Unit> {
        server.enqueue(slowBody())
        val a = launch(Dispatchers.Default) { repo.save(testSong) }
        until { (repo.state(testSong.id).value as? DownloadState.Downloading)?.let { it.progress > 0f } == true }
        repo.cancel(testSong.id)
        withContext(Dispatchers.Default) { withTimeout(1_000) { repo.state(testSong.id).first { it == DownloadState.Idle } } }
        withTimeout(1_000) { a.join() }
        assertEquals(emptyList<String>(), File(dir, "songs").listFiles().orEmpty().map { it.name })
        assertNull(db.songs().get(testSong.id)?.filePath)
        assertFalse(repo.failed.value.any { it.id == testSong.id })
    }

    @Test fun doneCountsTheBatchAndResetsWhenTheLineEmpties() = runBlocking<Unit> {
        val (a, b) = songsNamed(2)
        server.enqueue(slowBody())
        server.enqueue(body())
        val first = launch(Dispatchers.Default) { repo.save(a) }
        until { server.requestCount >= 1 }
        repo.save(b)
        assertEquals(1, repo.doneSinceIdle.value)
        withTimeout(10_000) { first.join() }
        assertEquals(0, repo.doneSinceIdle.value)
    }

    @Test fun doneSurvivesAFailureUntilItIsDismissed() = runBlocking<Unit> {
        val (a, b) = songsNamed(2)
        server.enqueue(slowBody())
        repeat(4) { server.enqueue(MockResponse().setResponseCode(500)) } // b: the first try and three retries
        val first = launch(Dispatchers.Default) { repo.save(a) }
        until { server.requestCount >= 1 }
        repo.save(b)
        withTimeout(10_000) { first.join() }
        assertEquals(listOf(b.id), repo.failed.value.map { it.id })
        assertEquals(1, repo.doneSinceIdle.value) // nothing saving, but a failure is left: the batch still counts
        repo.dismissFailed(b.id)
        assertEquals(0, repo.doneSinceIdle.value)
    }

    @Test fun failedSaveGoesToFailedListAndRetryClearsIt() = runBlocking<Unit> {
        repeat(4) { server.enqueue(MockResponse().setResponseCode(500)) } // the first try and three retries
        repo.save(testSong)
        assertEquals(listOf(testSong.id), repo.failed.value.map { it.id })
        server.enqueue(body())
        repo.retry(testSong)
        assertFalse(repo.failed.value.any { it.id == testSong.id })
        withContext(Dispatchers.Default) { withTimeout(5_000) { repo.state(testSong.id).first { it == DownloadState.Saved } } }
        assertEquals(emptyList<String>(), repo.failed.value.map { it.id })
    }

    /** A repository whose normal source is "saavn", noting the [prefers] each lookup asks for. */
    private fun recordingRepo(prefers: MutableList<String?>): DownloadRepository {
        val recording = object : MusicSource {
            override suspend fun search(query: String): List<Song> = emptyList()
            override suspend fun resolve(song: Song, low: Boolean) = ResolvedStream(server.url("/a").toString(), "audio/mp4", 128, 10_000_000L)
            override suspend fun resolve(song: Song, low: Boolean, patient: Boolean, prefer: String?): ResolvedStream { prefers += prefer; return resolve(song, low) }
            override suspend fun related(song: Song): List<Song> = emptyList()
        }
        return DownloadRepository(dir, OkHttpClient(), StreamResolver(recording) { 1_000L }, db.songs(), retryPauseMs = 0, normalOrigin = { "saavn" })
    }

    @Test fun normalQualityAsksForTheNormalSource() = runBlocking<Unit> {
        val prefers = mutableListOf<String?>()
        val normal = recordingRepo(prefers)
        repeat(2) { server.enqueue(body()) }
        normal.save(testSong, normalQuality = true)
        normal.save(Song("other", "Other", "Artist", 200, null)) // another song, so the first one's kept link is not reused
        assertEquals(listOf<String?>("saavn", null), prefers)
    }

    @Test fun retryKeepsTheNormalQuality() = runBlocking<Unit> {
        val prefers = mutableListOf<String?>()
        val normal = recordingRepo(prefers)
        repeat(4) { server.enqueue(MockResponse().setResponseCode(500)) } // the first try and three retries
        normal.save(testSong, normalQuality = true)
        assertEquals(listOf(testSong.id), normal.failed.value.map { it.id })
        server.enqueue(body())
        normal.retry(testSong)
        withContext(Dispatchers.Default) { withTimeout(5_000) { normal.state(testSong.id).first { it == DownloadState.Saved } } }
        assertEquals(listOf<String?>("saavn", "saavn"), prefers)
    }

    @Test fun orphansAreOnlyUnkeptSaveFilesInTheSongsFolder() {
        val songs = File(dir, "elsewhere").apply { mkdirs() } // not the repository's folder: its start-up cleanup must not race this
        val kept = File(songs, "keep.m4a").apply { writeText("x") }
        val cover = File(songs, "keep.jpg").apply { writeText("x") }
        val orphan = File(songs, "gone.flac").apply { writeText("x") }
        val part = File(songs, "half.part").apply { writeText("x") }
        val other = File(songs, "notes.txt").apply { writeText("x") }
        val sub = File(songs, "sub").apply { mkdirs() }
        File(sub, "nested.m4a").writeText("x")
        val found = orphanSongFiles(songs, setOf(kept.name, cover.name))
        assertEquals(setOf(orphan.name, part.name), found.map { it.name }.toSet())
        assertTrue(other.exists()) // not a shape a save writes: left alone
    }

    @Test fun aFullPhoneIsToldApartFromADroppedConnection() {
        assertTrue(isNoSpace(java.io.IOException("No space left on device")))
        assertTrue(isNoSpace(java.io.IOException("Not enough space on this phone")))
        assertFalse(isNoSpace(java.io.IOException("Connection reset")))
        assertFalse(enoughSpace(1_000, 2_000))
        assertTrue(enoughSpace(2_000, 2_000))
        assertTrue(enoughSpace(0, 2_000)) // unknown usable space never blocks a save
    }
}
