package com.volvasight.muvyn.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class BackupZipLimitsTest {
    @Test fun theBudgetCountsEntriesAndBytes() {
        val budget = ZipBudget(maxEntries = 2, maxBytes = 10)
        assertTrue(budget.entry())
        assertTrue(budget.add(10))
        assertFalse(budget.over)
        assertFalse(budget.add(1))
        assertTrue(budget.over)
        val entries = ZipBudget(maxEntries = 1, maxBytes = 10)
        assertTrue(entries.entry())
        assertFalse(entries.entry())
        assertTrue(entries.over)
    }

    private fun zipOf(entries: List<Pair<String, ByteArray>>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            for ((name, bytes) in entries) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    private val json = """{"format":1,"appVersion":"0.1.12","createdAt":1}""".toByteArray()

    @Test fun aPlainBackupStillReads() {
        val backup = readBackup(ByteArrayInputStream(zipOf(listOf("backup.json" to json))))
        assertEquals("0.1.12", backup.appVersion)
    }

    @Test fun tooManyEntriesAreRefused() {
        val entries = listOf("backup.json" to json) + (1..MAX_ZIP_ENTRIES).map { "junk/$it" to ByteArray(0) }
        try {
            readBackup(ByteArrayInputStream(zipOf(entries)))
            fail("over the entry cap should throw")
        } catch (e: BackupError) {
            assertTrue(e.message!!.contains("bigger"))
        }
    }

    @Test fun anOversizedCoverIsSkippedNotFatal() {
        val big = ByteArray(MAX_COVER_BYTES + 1) { 0xFF.toByte() }
        val withCover = """{"format":1,"playlists":[{"name":"p","cover":"covers/0.jpg","songs":[]}]}""".toByteArray()
        val backup = readBackup(ByteArrayInputStream(zipOf(listOf("backup.json" to withCover, "covers/0.jpg" to big))))
        assertEquals(1, backup.playlists.size)
        assertEquals(null, backup.playlists[0].cover)
    }
}
