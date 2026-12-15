package com.volvasight.muvyn.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class QualityUpgraderTest {
    @Test fun `a song kept from YouTube is below Lossless and JioSaavn, a lossless one is below nothing`() {
        assertTrue(isBelow("youtube", 3))
        assertTrue(isBelow(null, 2)) // no note means YouTube
        assertTrue(isBelow("saavn", 3))
        assertFalse(isBelow("monochrome", 3))
        assertFalse(isBelow("youtube", 1)) // nothing better allowed, so nothing to forget
    }

    @Test fun `a download is whole only when it ends at the length it announced`() {
        val data = ByteArray(200_000) { it.toByte() }
        fun read(from: ByteArray, upTo: Int): (ByteArray) -> Int { var at = 0; return { b -> if (at >= upTo) -1 else minOf(b.size, upTo - at).also { System.arraycopy(from, at, b, 0, it); at += it } } }
        val f = java.io.File.createTempFile("copy", ".part")
        assertTrue(fetchWhole(data.size.toLong(), read(data, data.size), f) { true })
        assertTrue(java.util.Arrays.equals(data, f.readBytes()))
        assertFalse(fetchWhole(data.size.toLong(), read(data, 150_000), f) { true }) // cut short
        assertTrue(fetchWhole(-1, read(data, 1_000), f) { true }) // length not announced: what came is taken
        f.delete()
    }

    @Test fun `a better copy goes in whole, or not at all while the song's old copy is still being written`() {
        val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val dir = java.io.File(ctx.cacheDir, "upgrade-cache-test").apply { deleteRecursively() }
        val cache = androidx.media3.datasource.cache.SimpleCache(dir, androidx.media3.datasource.cache.NoOpCacheEvictor(), androidx.media3.database.StandaloneDatabaseProvider(ctx))
        val flac = java.io.File.createTempFile("better", ".flac").apply { writeBytes(ByteArray(50_000) { 7 }) }
        fun note(id: String) = cache.getContentMetadata(id).get(SONG_SOURCE_KEY, null as String?)

        assertTrue(putInCache(cache, "free", flac, "addon:serein"))
        assertTrue(cache.isCached("free", 0, flac.length()))
        assertEquals("addon:serein", note("free"))

        // the player came back to the song and is writing YouTube's bytes under its id
        val writing = cache.startReadWrite("busy", 0, androidx.media3.common.C.LENGTH_UNSET.toLong())!!
        cache.applyContentMetadataMutations("busy", androidx.media3.datasource.cache.ContentMetadataMutations().set(SONG_SOURCE_KEY, "youtube"))
        val yt = cache.startFile("busy", 0, 1_000).apply { writeBytes(ByteArray(1_000) { 1 }) }
        cache.commitFile(yt, 1_000)
        assertFalse(putInCache(cache, "busy", flac, "addon:serein"))
        assertEquals("youtube", note("busy")) // the bytes still arriving are YouTube's, and named so
        assertFalse(cache.isCached("busy", 0, flac.length()))
        cache.releaseHoleSpan(writing)
        cache.release(); flac.delete(); dir.deleteRecursively()
    }

    @Test fun `whole better copies outlive a restart, cut downloads and copies no better than the stored one go`() {
        val dir = kotlin.io.path.createTempDirectory("upgrades").toFile()
        fun put(f: java.io.File) = f.apply { writeText("x") }
        val lossless = put(betterFile(dir, "a/b.c", "monochrome")) // an id with a slash and a dot comes back whole
        val poorer = put(betterFile(dir, "a/b.c", "saavn")) // the same song's poorer copy
        val part = put(java.io.File(betterFile(dir, "cut", "monochrome").path + ".part"))
        val notBetter = put(betterFile(dir, "kept", "saavn"))
        val old = put(java.io.File(dir, "123.copy")) // named the old way
        val stored = mapOf("kept" to "saavn")
        val ready = waitingCopies(dir) { stored[it] }
        assertEquals(mapOf("a/b.c" to (lossless to "monochrome")), ready)
        assertTrue(lossless.exists())
        for (f in listOf(poorer, part, notBetter, old)) assertFalse(f.name, f.exists())
        dir.deleteRecursively()
    }

    @Test fun `a link near its end is resolved again, a refused one is not retried as-is`() {
        assertTrue(linkFresh(1_000_000, 0))
        assertFalse(linkFresh(1_000_000, 1_000_000 - 30_000))
        assertFalse(linkFresh(500, 1_000))
        assertTrue(linkExpiredCode(403))
        assertTrue(linkExpiredCode(410))
        assertFalse(linkExpiredCode(429))
        assertFalse(linkExpiredCode(500))
        assertTrue(dashLinkExpired(java.io.IOException("playlist: HTTP 403")))
        assertTrue(dashLinkExpired(java.io.IOException("part: HTTP 410")))
        assertFalse(dashLinkExpired(java.io.IOException("part: HTTP 500")))
        assertFalse(dashLinkExpired(java.io.IOException("the copy isn't FLAC")))
    }
}
