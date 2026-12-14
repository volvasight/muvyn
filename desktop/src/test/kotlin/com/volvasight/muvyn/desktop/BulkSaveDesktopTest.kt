package com.volvasight.muvyn.desktop

import com.volvasight.muvyn.data.StreamResolver
import com.volvasight.muvyn.data.db.SongEntity
import com.volvasight.muvyn.data.source.MusicSource
import com.volvasight.muvyn.data.source.ResolvedStream
import com.volvasight.muvyn.data.source.Song
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File

class BulkSaveDesktopTest {
    private val source = object : MusicSource {
        override suspend fun search(query: String) = emptyList<Song>()
        override suspend fun resolve(song: Song, low: Boolean) = ResolvedStream("", "", 0, 0)
        override suspend fun related(song: Song) = emptyList<Song>()
    }

    @Test fun aSavedSongIsCopiedIntoTheMusicFolderAndAnUnsavedOneIsNot() = runBlocking {
        val dir = java.nio.file.Files.createTempDirectory("muvyn-bulk").toFile()
        val lib = Library.open(dir, OkHttpClient(), StreamResolver(source))
        val music = File(dir, "Music")
        lib.musicFolder.folder.value = music
        val file = File(dir, "a.flac").apply { writeBytes(ByteArray(100) { it.toByte() }) }
        lib.db.songs().upsert(SongEntity("a", "Atap Rumah", "Rumah Timur", 190, null, 5L, file.path, null))
        lib.db.songs().upsert(SongEntity("b", "Lampu Kota", "Nara Senja", 197, null, null, null, null))
        val a = Song("a", "Atap Rumah", "Rumah Timur", 190, null)
        val out = lib.exportSaved(a)
        assertEquals(File(music, "MUVYN/Rumah Timur - Atap Rumah.flac").path, out)
        assertNotNull(copiedFile(music, file, "Atap Rumah", "Rumah Timur"))
        assertNull(lib.exportSaved(Song("b", "Lampu Kota", "Nara Senja", 197, null)))
        lib.db.close()
        dir.deleteRecursively()
        Unit
    }

    private fun song(id: String) = Song(id, "T$id", "A", 100, null)

    @Test fun withCopyEverySongIsExportedIncludingOneSavedBefore() = runBlocking {
        val saved = java.util.concurrent.CopyOnWriteArrayList<String>()
        val exported = java.util.concurrent.CopyOnWriteArrayList<String>()
        val bulk = bulkSaveOf(this, { s, _ -> saved += s.id }, { kotlinx.coroutines.flow.flowOf(com.volvasight.muvyn.data.DownloadState.Saved) }, { exported += it.id; "x" })
        val done = async { bulk.batchDone.first() }
        kotlinx.coroutines.yield()
        val text = bulk.start(listOf(song("a"), song("b"), song("c")), setOf("a"), export = true, normalQuality = false)
        assertEquals("Saving 2 songs. 1 was already saved.", text)
        assertEquals("3 songs copied to your Music folder", done.await().text)
        assertEquals(listOf("b", "c"), saved.sorted())
        assertEquals(listOf("a", "b", "c"), exported.sorted())
    }

    @Test fun toCopyHoldsTheBatchWhileItRunsAndIsEmptyAfter() = runBlocking {
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        val bulk = bulkSaveOf(this, { _, _ -> gate.await() }, { kotlinx.coroutines.flow.flowOf(com.volvasight.muvyn.data.DownloadState.Saved) }, { "x" })
        val done = async { bulk.batchDone.first() }
        kotlinx.coroutines.yield()
        bulk.start(listOf(song("a"), song("b")), setOf("a"), export = true, normalQuality = false)
        assertEquals(setOf("a", "b"), bulk.toCopy.value)
        gate.complete(Unit); done.await()
        assertEquals(emptySet<String>(), bulk.toCopy.value)
        bulk.start(listOf(song("c")), emptySet(), export = false, normalQuality = false)
        assertEquals(emptySet<String>(), bulk.toCopy.value)
    }
}
