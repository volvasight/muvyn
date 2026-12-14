package com.volvasight.muvyn.desktop.bot

import com.volvasight.muvyn.desktop.Library
import com.volvasight.muvyn.data.StreamResolver
import com.volvasight.muvyn.data.source.MusicSource
import com.volvasight.muvyn.data.source.ResolvedStream
import com.volvasight.muvyn.data.source.Song
import com.volvasight.muvyn.data.writeBackup
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import java.util.zip.ZipInputStream

class BotTokenTest {
    private val token = "MTU3NjI3NzIzNjk3MTk5OTM0Mw.test.not-a-real-token"
    private val dir = Files.createTempDirectory("muvyn-bot").toFile()

    @Test fun cleansPastedToken() {
        assertEquals("MTU3.Gz.Qc", cleanToken("  Bot MTU3.Gz.Qc \n"))
        assertEquals("MTU3.Gz.Qc", cleanToken("bot MTU3.Gz\n.Qc"))
    }

    @Test fun botIdFromToken() {
        assertEquals("1576277236971999343", botIdOf("MTU3NjI3NzIzNjk3MTk5OTM0Mw.x.y"))
        assertNull(botIdOf("garbage"))
        assertNull(botIdOf(""))
    }

    @Test fun inviteLinkHasConnectAndSpeak() {
        val link = inviteLink(token)!!
        assertTrue(link, link.startsWith("https://discord.com/oauth2/authorize?"))
        assertTrue(link, "client_id=1576277236971999343" in link)
        assertTrue(link, "permissions=3145728" in link)
        assertTrue(link, "scope=bot+applications.commands" in link)
    }

    @Test fun storeKeepsTheCleanTokenAndForgetsIt() {
        val store = BotTokenStore(File(dir, "discord-bot.token"))
        assertNull(store.read())
        store.write(" Bot $token\n")
        assertEquals(token, store.read())
        store.clear()
        assertNull(store.read())
        assertFalse(File(dir, "discord-bot.token").exists())
    }

    @Test fun tokenFileIsPrivate() {
        assumeTrue("POSIX only", java.nio.file.FileSystems.getDefault().supportedFileAttributeViews().contains("posix"))
        val f = File(dir, "discord-bot.token")
        BotTokenStore(f).write(token)
        assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(f.toPath())))
    }

    @Test fun tokenNeverInPrefsOrBackup() = runBlocking {
        val source = object : MusicSource {
            override suspend fun search(query: String) = emptyList<Song>()
            override suspend fun resolve(song: Song, low: Boolean) = ResolvedStream("", "", 0, 0)
            override suspend fun related(song: Song) = emptyList<Song>()
        }
        val lib = Library.open(dir, OkHttpClient(), StreamResolver(source))
        BotTokenStore(File(dir, "discord-bot.token")).write(token)
        lib.setDiscordBot(true)
        val zip = ByteArrayOutputStream().also { writeBackup(lib.backups.build(), it) }.toByteArray()
        val inside = ByteArrayOutputStream()
        ZipInputStream(zip.inputStream()).use { z -> while (z.nextEntry != null) z.copyTo(inside) }
        assertFalse("token in the backup", token in inside.toString(Charsets.UTF_8))
        dir.walk().filter { it.isFile && it.name != "discord-bot.token" }.forEach { f ->
            assertFalse("token in ${f.name}", token in String(f.readBytes(), Charsets.ISO_8859_1))
        }
        lib.db.close()
    }
}
