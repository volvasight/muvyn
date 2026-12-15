package com.volvasight.muvyn.player

import android.content.Context
import android.net.Uri
import androidx.media3.datasource.DataSpec
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.volvasight.muvyn.data.FakeMusicSource
import com.volvasight.muvyn.data.StreamResolver
import com.volvasight.muvyn.data.db.AppDatabase
import com.volvasight.muvyn.data.db.toEntity
import com.volvasight.muvyn.data.testSong
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SongDataSourceTest {
    private lateinit var db: AppDatabase
    private val source = FakeMusicSource()
    private lateinit var resolver: SongDataSourceResolver

    @Before fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), AppDatabase::class.java)
            .allowMainThreadQueries().build()
        resolver = SongDataSourceResolver(StreamResolver(source) { 1_000L }, db.songs())
    }
    @After fun tearDown() = db.close()

    private fun spec(key: String = testSong.id) = DataSpec.Builder().setUri(Uri.parse("music://song")).setKey(key).build()

    @Test fun savedSongPlaysFromFileWithoutNetwork() = runBlocking {
        val file = java.io.File.createTempFile("saved", ".m4a").apply { writeText("x") }
        db.songs().upsert(testSong.toEntity())
        db.songs().markSaved(testSong.id, file.absolutePath, null, 5)
        source.failResolve = true
        val out = resolver.resolveDataSpec(spec())
        assertEquals("file", out.uri.scheme)
        assertEquals(file.absolutePath, out.uri.path)
        assertEquals(0, source.resolveCalls)
        file.delete()
        Unit
    }

    @Test fun unsavedSongUsesResolvedStreamUrl() = runBlocking {
        db.songs().upsert(testSong.toEntity())
        assertEquals("https://x/1?range=0-", resolver.resolveDataSpec(spec()).uri.toString())
    }

    @Test fun savedFileResolverSendsOnlySavedSongsToTheirFile() = runBlocking {
        val file = java.io.File.createTempFile("saved", ".m4a").apply { writeText("x") }
        db.songs().upsert(testSong.toEntity())
        val saved = SavedFileResolver(db.songs())
        assertEquals("music", saved.resolveDataSpec(spec()).uri.scheme)
        db.songs().markSaved(testSong.id, file.absolutePath, null, 5)
        assertEquals(file.absolutePath, saved.resolveDataSpec(spec()).uri.path)
        file.delete()
        Unit
    }

    @Test fun dataSaverLoadsUnderItsOwnCacheKey() {
        var low = false
        val saved = SavedFileResolver(db.songs()) { low }
        assertEquals(testSong.id, saved.resolveDataSpec(spec()).key)
        low = true
        // the low copy's bytes must never join the full-quality copy's under one key
        assertEquals(testSong.id + LOW_SUFFIX, saved.resolveDataSpec(spec()).key)
        assertEquals(testSong.id + OPUS_SUFFIX + LOW_SUFFIX, saved.resolveDataSpec(spec(testSong.id + OPUS_SUFFIX)).key)
        assertEquals(testSong.id, songIdOfCacheKey(testSong.id + OPUS_SUFFIX + LOW_SUFFIX))
        assertEquals(testSong.id, songIdOfCacheKey(testSong.id + LOW_SUFFIX + OPUS_SUFFIX))
    }

    @Test fun aSavedFileThatIsGoneStreamsInstead() = runBlocking {
        db.songs().upsert(testSong.toEntity())
        db.songs().markSaved(testSong.id, "/data/songs/gone.m4a", null, 5)
        // not a failure every play: the song streams, and stops counting as saved
        assertEquals("https://x/1?range=0-", resolver.resolveDataSpec(spec()).uri.toString())
        assertEquals(null, db.songs().get(testSong.id)?.filePath)
    }

    /** Same chain as PlaybackService: the second play of a song comes from the cache, under its id. */
    @Test fun secondPlayComesFromTheSongCache() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val dir = java.io.File(ctx.cacheDir, "song-cache-test").apply { deleteRecursively() }
        val cache = androidx.media3.datasource.cache.SimpleCache(dir, androidx.media3.datasource.cache.NoOpCacheEvictor(), androidx.media3.database.StandaloneDatabaseProvider(ctx))
        val audio = ByteArray(10_000) { it.toByte() }
        val keys = mutableListOf<String?>()
        val upstream = androidx.media3.datasource.ResolvingDataSource.Factory(
            { androidx.media3.datasource.ByteArrayDataSource(audio) },
            { s -> keys += s.key; s }, // runs only when the song is fetched, not when it comes from the cache
        )
        val cached = androidx.media3.datasource.cache.CacheDataSource.Factory().setCache(cache).setUpstreamDataSourceFactory(upstream)
        repeat(2) {
            val ds = cached.createDataSource()
            ds.open(spec())
            val out = androidx.media3.datasource.DataSourceUtil.readToEnd(ds)
            ds.close()
            assertEquals(audio.toList(), out.toList())
        }
        assertEquals(listOf<String?>(testSong.id), keys)
        cache.release()
    }

    @Test fun failedResolveBecomesIOException() {
        source.failResolve = true
        assertThrows(IOException::class.java) { resolver.resolveDataSpec(spec()) }
    }

    @Test fun anAddressFromOutsideTheAppIsRefused() {
        // only the app's own radio items carry a real address; anything else is another app pointing the phone
        val http = DataSpec.Builder().setUri(Uri.parse("http://192.168.1.1/admin")).setKey(testSong.id).build()
        assertThrows(IOException::class.java) { resolver.resolveDataSpec(http) }
        val file = DataSpec.Builder().setUri(Uri.parse("file:///etc/passwd")).setKey(testSong.id).build()
        assertThrows(IOException::class.java) { resolver.resolveDataSpec(file) }
        val radio = DataSpec.Builder().setUri(Uri.parse("https://example.com/stream")).setKey("radio:abc").build()
        assertEquals("https://example.com/stream", resolver.resolveDataSpec(radio).uri.toString())
    }

    @Test fun aSongWithNoAudioIsNotRetried() {
        source.noAudio = true
        // FileNotFoundException is what the player treats as final: it skips instead of retrying
        assertThrows(java.io.FileNotFoundException::class.java) { resolver.resolveDataSpec(spec()) }
    }
}
