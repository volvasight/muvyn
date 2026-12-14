@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.volvasight.muvyn.desktop

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import com.volvasight.muvyn.desktop.bot.*
import com.volvasight.muvyn.data.source.MusicSource
import com.volvasight.muvyn.data.source.ResolvedStream
import com.volvasight.muvyn.data.source.Song
import com.volvasight.muvyn.player.MusicPlayer
import com.volvasight.muvyn.player.PlayerUiState
import com.volvasight.muvyn.player.Trim
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Clicking through pages: what changes on screen when you click. */
class PageClicksTest {
    private val source = object : MusicSource {
        override suspend fun search(query: String) = emptyList<Song>()
        override suspend fun resolve(song: Song, low: Boolean) = ResolvedStream("", "", 0, 0)
        override suspend fun related(song: Song) = emptyList<Song>()
    }
    private val player = object : MusicPlayer {
        override val state = MutableStateFlow(PlayerUiState())
        override val position = MutableStateFlow(0L)
        override fun playList(songs: List<Song>, startIndex: Int, from: String?) = Unit
        override fun toggle() = Unit; override fun pause() = Unit; override fun next() = Unit; override fun previous() = Unit
        override fun seekTo(ms: Long) = Unit; override fun cycleShuffle() = Unit; override fun remove(index: Int, id: String) = Unit
        override fun insert(index: Int, song: Song, upcoming: List<Int>?) = Unit; override fun move(from: Int, to: Int) = Unit
        override fun cycleRepeat() = Unit; override fun skipTo(index: Int) = Unit
        override fun setTrim(id: String, trim: Trim?, skip: Boolean) = Unit; override fun listen(atMs: Long, forMs: Long?) = Unit
    }
    private val kitchen = BotServer("srv", "MUVYN Kitchen", listOf(Named("music", "music")), listOf(Named("jam", "Ali's Channel")), listOf(Named("crew", "Kitchen Crew")))

    private fun services(intent: Boolean = true): Services {
        val dir = java.nio.file.Files.createTempDirectory("muvyn-clicks").toFile()
        val db = androidx.room.Room.inMemoryDatabaseBuilder<com.volvasight.muvyn.data.db.AppDatabase>(factory = { com.volvasight.muvyn.data.db.AppDatabase_Impl() })
            .setDriver(androidx.sqlite.driver.bundled.BundledSQLiteDriver()).setQueryCoroutineContext(kotlinx.coroutines.Dispatchers.IO).build()
        val lib = Library(db, com.volvasight.muvyn.data.MemoryPrefs(), com.volvasight.muvyn.data.MemoryPrefs(), com.volvasight.muvyn.data.MemoryPrefs(), dir,
            okhttp3.OkHttpClient(), com.volvasight.muvyn.data.StreamResolver(source)).also { it.setDiscordBot(true) }
        val s = Services(kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO), source, lib, player, setVolume = {})
        val tokens = BotTokenStore(File(dir, "discord-bot.token")).also { it.write("MTU3NjI3NzIzNjk3MTk5OTM0Mw.Gx.y") }
        val bot = DiscordBot(tokens, BotCommands(player, { emptyList() }, { emptyList() }, { null }), {}, s.scope, BotRulesStore(File(dir, "discord-bot-rules.json")), connect = { _, _ ->
            object : BotConnection {
                override val name = "MUVYN Test"
                override val owners = setOf("me")
                override val membersIntent = intent
                override fun servers() = listOf(kitchen)
                override fun close() {}
            }
        })
        bot.start()
        kotlinx.coroutines.runBlocking { kotlinx.coroutines.withTimeout(5_000) { bot.status.first { it is BotStatus.Online }; bot.servers.first { it.isNotEmpty() } } }
        s.discordBot = bot
        return s
    }

    private fun page(s: Services, width: Int = 1100, test: ComposeUiTest.() -> Unit) = runDesktopComposeUiTest(width, 2400) {
        setContent { MuvynTheme { MusicBotPage(s) } }
        test()
    }

    @Test fun onlyTheseShowsTheChannelList() = page(services()) {
        onNodeWithText("Only these").performClick()
        waitForIdle()
        onNodeWithText("Add a channel").assertExists()
    }

    @Test fun pickedRoleShowsAsDj() = page(services()) {
        onNodeWithText("Add a role or person").performClick()
        waitForIdle()
        onNodeWithText("@Kitchen Crew").performClick()
        waitForIdle()
        onNodeWithText("@Kitchen Crew").assertExists()
        onNodeWithText("Search roles and people").assertDoesNotExist()
    }

    /** The channel line says what check() does: elsewhere a private reply to whoever typed, the owner answered anywhere. */
    @Test fun whereItAnswersSaysPrivateReply() = page(services()) {
        onNodeWithText("The bot answers commands only in these channels. In any other channel it replies privately to the person who typed, saying where it answers. You're answered in every channel.").assertExists()
        onNodeWithText("it stays quiet", substring = true).assertDoesNotExist()
    }

    /** No token yet: three numbered steps, the first lit; pasting lights the second. */
    @Test fun noTokenShowsNumberedSteps() = page(services().also { it.discordBot!!.tokens.clear() }) {
        listOf("Create the bot", "Paste the token", "Invite it").forEach { onNodeWithText(it).assertExists() }
        onNodeWithTag("step-now").assert(hasAnyDescendant(hasText("Create the bot")))
        onNode(hasSetTextAction()).performTextInput("abc"); waitForIdle()
        onNodeWithTag("step-now").assert(hasAnyDescendant(hasText("Paste the token")))
    }

    @Test fun noIntentSaysWhyNobodyShows() = page(services(intent = false)) {
        onNodeWithText("Add a role or person").performClick()
        mainClock.advanceTimeBy(500); waitForIdle()
        onNodeWithText("Without Server Members Intent, only people in a voice channel right now show up here.").assertExists()
    }

    /** One column at every width, as wide as the window gives it. */
    @Test fun wideWindowIsOneWideColumn() = page(services(), width = 1920) {
        val who = onNodeWithText("Who can do what", ignoreCase = true).fetchSemanticsNode().positionInRoot
        val setup = onNodeWithText("Setup", ignoreCase = true).fetchSemanticsNode().positionInRoot
        assertTrue(who.x == setup.x && who.y < setup.y)
        val play = onNodeWithText("/play").fetchSemanticsNode().positionInRoot
        assertTrue("the rights block fills the width: /play at $play", play.x > 800)
    }

    @Test fun narrowWindowStaysOneColumn() = page(services(), width = 1100) {
        val who = onNodeWithText("Who can do what", ignoreCase = true).fetchSemanticsNode().positionInRoot
        val setup = onNodeWithText("Setup", ignoreCase = true).fetchSemanticsNode().positionInRoot
        assertTrue(who.x == setup.x && who.y < setup.y)
    }

    /** A row you can click shows it: a tint under the mouse, and an arrow saying where it goes. */
    @Test fun clickableRowShowsHover() = runDesktopComposeUiTest(600, 200) {
        setContent { MuvynTheme { androidx.compose.foundation.layout.Column(androidx.compose.ui.Modifier.testTag("row")) { Item("Discord server", "Ask, share, say hi.", external = true, onClick = {}) } } }
        val before = onNodeWithTag("row").captureToImage().toPixelMap()[300, 10]
        onNodeWithTag("row").performMouseInput { moveTo(Offset(300f, 10f)) }
        waitForIdle()
        val after = onNodeWithTag("row").captureToImage().toPixelMap()[300, 10]
        assertNotEquals(before, after)
    }

    @Test fun clickableRowsSayWhereTheyGo() = runDesktopComposeUiTest(600, 300) {
        setContent { MuvynTheme { androidx.compose.foundation.layout.Column {
            Item("Discord server", external = true, onClick = {})
            Item("Equalizer", onClick = {})
            Item("Version", "1.4.1")
        } } }
        onNodeWithText("↗").assertExists()
        onNodeWithText("›").assertExists()
        onAllNodesWithText("›").assertCountEquals(1)
    }
}
