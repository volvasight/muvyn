package com.volvasight.muvyn.desktop.bot

import com.volvasight.muvyn.data.source.Song
import com.volvasight.muvyn.player.MusicPlayer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import net.dv8tion.jda.api.exceptions.InvalidTokenException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class DiscordBotTest {
    private val dir = Files.createTempDirectory("muvyn-bot").toFile()
    private val tokens = BotTokenStore(File(dir, "discord-bot.token"))
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val commands = BotCommands(unused(), { emptyList<Song>() }, { emptyList() }, { null })
    private val outputs = mutableListOf<PcmMixer?>()

    private var connects = 0
    private var closes = 0
    private var fail: Throwable? = null

    private var pauses = 0
    private val joins = mutableListOf<String>()
    private val kitchen = BotServer("srv", "MUVYN Kitchen", listOf(Named("music", "music")), listOf(Named("jam", "Jamming"), Named("lobby", "Lobby")), listOf(Named("dj", "DJ")))

    private fun bot() = DiscordBot(tokens, commands, playInto = { outputs += it }, scope = scope, rules = BotRulesStore(File(dir, "discord-bot-rules.json")), pause = { pauses++ }, connect = { _, _ ->
        connects++
        fail?.let { throw it }
        object : BotConnection {
            override val name = "MUVYN Test"
            override val owners = setOf("me")
            override fun close() { closes++ }
            override fun servers() = listOf(kitchen)
            override fun join(serverId: String, channelId: String): BotPlace {
                joins += channelId
                return BotPlace(serverId, "MUVYN Kitchen", channelId, kitchen.voice.first { it.id == channelId }.name)
            }
        }
    })

    private fun online(): DiscordBot {
        tokens.write("MTU3NjI3NzIzNjk3MTk5OTM0Mw.x.y")
        return bot().also { it.start(); waitFor(it) { s -> s is BotStatus.Online } }
    }

    @Test fun joinFromAppIsQuiet() {
        val b = online()
        b.joinQuietly("srv", "jam")
        assertEquals(listOf("jam"), joins)
        assertTrue(outputs.single() != null)
        assertEquals(1, pauses)
        assertEquals("jam", b.place?.channelId)
        assertEquals(BotStatus.InVoice("MUVYN Test", "Jamming", 0), b.status.value)
    }

    @Test fun moveToIsQuiet() {
        val b = online()
        b.joinQuietly("srv", "jam")
        b.moveTo("lobby")
        assertEquals(listOf("jam", "lobby"), joins)
        assertEquals(1, outputs.size)
        assertEquals(2, pauses)
        assertEquals("Lobby", b.place?.channelName)
    }

    @Test fun dragIsAQuietMove() {
        val b = online()
        b.joined(BotPlace("srv", "MUVYN Kitchen", "jam", "Jamming"), PcmMixer(), 2)
        b.moved(BotPlace("srv", "MUVYN Kitchen", "lobby", "Lobby"))
        assertTrue(outputs.none { it == null })
        assertEquals(1, pauses)
        assertEquals("lobby", b.place?.channelId)
        assertEquals(BotStatus.InVoice("MUVYN Test", "Lobby", 2), b.status.value)
    }

    @Test fun kickStillLeaves() {
        val b = online()
        b.joined(BotPlace("srv", "MUVYN Kitchen", "jam", "Jamming"), PcmMixer(), 2)
        b.left()
        assertEquals(null, outputs.last())
        assertEquals(null, b.place)
        assertEquals(BotStatus.Online("MUVYN Test"), b.status.value)
    }

    @Test fun leaveVoiceFromApp() {
        val b = online()
        b.joinQuietly("srv", "jam")
        b.leaveVoice()
        assertEquals(null, outputs.last()); assertEquals(null, b.place)
    }

    @Test fun ownersFromConnection() {
        val b = bot()
        assertEquals(emptySet<String>(), b.owners)
        tokens.write("MTU3NjI3NzIzNjk3MTk5OTM0Mw.x.y")
        b.start(); waitFor(b) { it is BotStatus.Online }
        assertEquals(setOf("me"), b.owners)
        assertEquals(listOf(kitchen), b.servers.value)
        b.stop()
        assertEquals(emptyList<BotServer>(), b.servers.value)
    }

    @Test fun intentRefusalSeen() {
        assertTrue(refusedIntent(IllegalStateException("Was shutdown trying to await status.\nReason: You tried turning on an intent you aren't allowed to use. For more information check https://jda.wiki/using-jda/troubleshooting/#im-getting-closecode4014-disallowed-intents")))
        assertTrue(!refusedIntent(IllegalStateException("Was shutdown trying to await status.\nReason: User requested shutdown")))
        assertTrue(!refusedIntent(InvalidTokenException()))
    }

    private fun waitFor(b: DiscordBot, what: (BotStatus) -> Boolean) = runBlocking { withTimeout(5_000) { b.status.first(what) } }

    @Test fun noTokenNoStart() {
        val b = bot()
        b.start()
        assertEquals(BotStatus.Failed("Paste your bot's token first."), waitFor(b) { it is BotStatus.Failed })
        assertEquals(0, connects)
    }

    @Test fun wrongTokenFailsAndLeavesNothing() {
        tokens.write("MTU3NjI3NzIzNjk3MTk5OTM0Mw.x.y")
        fail = InvalidTokenException()
        val b = bot()
        b.start()
        assertEquals(BotStatus.Failed("The token is wrong, paste it again."), waitFor(b) { it is BotStatus.Failed })
        fail = null
        b.start()
        assertEquals(BotStatus.Online("MUVYN Test"), waitFor(b) { it is BotStatus.Online })
        assertEquals(2, connects)
        assertEquals(0, closes) // the failed start left nothing that needed closing
    }

    @Test fun startTwiceMakesOneBot() {
        tokens.write("MTU3NjI3NzIzNjk3MTk5OTM0Mw.x.y")
        val b = bot()
        b.start(); b.start()
        waitFor(b) { it is BotStatus.Online }
        Thread.sleep(200)
        assertEquals(1, connects)
    }

    @Test fun stopClosesTheBot() {
        tokens.write("MTU3NjI3NzIzNjk3MTk5OTM0Mw.x.y")
        val b = bot()
        b.start()
        waitFor(b) { it is BotStatus.Online }
        b.stop()
        assertEquals(BotStatus.Off, b.status.value)
        assertEquals(1, closes)
        b.stop()
        assertEquals(1, closes)
    }

    @Test fun failureTexts() {
        assertEquals("The token is wrong, paste it again.", failureText(InvalidTokenException()))
        assertEquals("No internet.", failureText(java.net.UnknownHostException("discord.com")))
        assertEquals("No internet.", failureText(RuntimeException(java.net.ConnectException("refused"))))
        assertEquals("Discord refused the voice connection.", failureText(VoiceFailed("handshake")))
        assertEquals("The bot couldn't start: boom", failureText(IllegalStateException("boom")))
    }

    @Test fun statusTexts() {
        assertEquals("Off", BotStatus.Off.text)
        assertEquals("Starting…", BotStatus.Starting.text)
        assertEquals("Online as MUVYN Test", BotStatus.Online("MUVYN Test").text)
        assertEquals("Online as MUVYN Test · in Jamming · 3 listening", BotStatus.InVoice("MUVYN Test", "Jamming", 3).text)
        assertEquals("Reconnecting…", BotStatus.Reconnecting.text)
        assertTrue(BotStatus.Failed("No internet.").text == "No internet.")
    }

    @Suppress("UNCHECKED_CAST")
    private fun unused(): MusicPlayer = java.lang.reflect.Proxy.newProxyInstance(javaClass.classLoader, arrayOf(MusicPlayer::class.java)) { _, _, _ -> throw AssertionError("not used") } as MusicPlayer

    /** The switch going off after a failed start (the app does that) keeps the reason on screen. */
    @Test fun failureStaysWhenSwitchedOff() {
        val b = bot()
        b.start()
        waitFor(b) { it is BotStatus.Failed }
        b.stop()
        assertEquals(BotStatus.Failed("Paste your bot's token first."), b.status.value)
    }

    /** A failed owner lookup is tried again later, not kept as "nobody": the owner can't be locked out. */
    @Test fun ownerLookupRetries() {
        var clock = 0L
        var calls = 0
        var up = false
        val owners = FoundOnce(every = 30_000, now = { clock }) { calls++; if (up) setOf("me") else throw java.io.IOException("offline") }
        assertEquals(null, owners.get())
        up = true
        clock = 10_000; assertEquals(null, owners.get()); assertEquals(1, calls) // not again so soon
        clock = 31_000; assertEquals(setOf("me"), owners.get())
        clock = 99_000; assertEquals(setOf("me"), owners.get()); assertEquals(2, calls) // found: kept
    }

    // ---- the player card

    private val chat = object : ChatOut {
        val posts = java.util.Collections.synchronizedList(mutableListOf<Pair<String, Card>>())
        val edits = java.util.Collections.synchronizedList(mutableListOf<Card>())
        override fun post(channelId: String, card: Card): String { posts += channelId to card; return "m${posts.size}" }
        override fun edit(channelId: String, messageId: String, card: Card): Boolean { edits += card; return true }
    }
    private val playing = kotlinx.coroutines.flow.MutableStateFlow(com.volvasight.muvyn.player.PlayerUiState())
    @Suppress("UNCHECKED_CAST")
    private val player = java.lang.reflect.Proxy.newProxyInstance(javaClass.classLoader, arrayOf(MusicPlayer::class.java)) { _, m, _ ->
        when (m.name) { "getState" -> playing; "getPosition" -> kotlinx.coroutines.flow.MutableStateFlow(0L); else -> Unit }
    } as MusicPlayer

    private fun cardBot(): DiscordBot {
        tokens.write("MTU3NjI3NzIzNjk3MTk5OTM0Mw.x.y")
        return DiscordBot(tokens, commands, playInto = { outputs += it }, scope = scope, rules = BotRulesStore(File(dir, "r.json")), player = player, connect = { _, _ ->
            object : BotConnection {
                override val name = "MUVYN Test"
                override val chat = this@DiscordBotTest.chat
                override fun join(serverId: String, channelId: String) = BotPlace(serverId, "MUVYN Kitchen", channelId, "Jamming")
                override fun close() {}
            }
        }).also { it.start(); waitFor(it) { s -> s is BotStatus.Online } }
    }

    private fun eventually(what: () -> Boolean) {
        val end = System.currentTimeMillis() + 3_000
        while (!what()) { check(System.currentTimeMillis() < end) { "timed out" }; Thread.sleep(10) }
    }

    private val song = Song("s1", "Hujan Pagi", "Kala Biru", 211, null)
    private fun play() { playing.value = com.volvasight.muvyn.player.PlayerUiState(current = song, queue = listOf(song), isPlaying = true, wantsPlay = true) }

    @Test fun musicStartingInVoicePostsCardWhereTheCommandWas() {
        val b = cardBot()
        b.commandIn("music")
        b.joined(BotPlace("srv", "MUVYN Kitchen", "jam", "Jamming"), PcmMixer(), 2)
        play()
        eventually { chat.posts.size == 1 }
        assertEquals("music", chat.posts[0].first)
        assertTrue(chat.posts[0].second.lines.contains("in Jamming · 2 listening"))
        Thread.sleep(150)
        assertEquals(1, chat.posts.size)
    }

    @Test fun startedFromTheAppPostsInTheVoiceChat() {
        val b = cardBot()
        b.commandIn("music") // an earlier command doesn't count: the music starts from the app
        b.joinQuietly("srv", "jam")
        play()
        eventually { chat.posts.size == 1 }
        assertEquals("jam", chat.posts[0].first)
    }

    @Test fun noCardOutsideVoice() {
        cardBot()
        play()
        Thread.sleep(200)
        assertEquals(0, chat.posts.size)
    }

    @Test fun leavingStopsTheCard() {
        val b = cardBot()
        b.joined(BotPlace("srv", "MUVYN Kitchen", "jam", "Jamming"), PcmMixer(), 2)
        play()
        eventually { chat.posts.size == 1 }
        b.left()
        eventually { chat.edits.lastOrNull() == stoppedCard("Hujan Pagi") }
        assertTrue(!b.cardIsLive("m1"))
    }

    @Test fun showPlayerPostsANewOne() {
        val b = cardBot()
        b.joined(BotPlace("srv", "MUVYN Kitchen", "jam", "Jamming"), PcmMixer(), 2)
        play()
        eventually { chat.posts.size == 1 }
        b.showPlayer("general")
        assertEquals(listOf("jam", "general"), chat.posts.map { it.first })
        assertTrue(b.cardIsLive("m2")); assertTrue(!b.cardIsLive("m1"))
    }

    /** A card someone deleted comes back once, not twice. */
    @Test fun deletedCardIsRepostedOnce() {
        val gone = mutableSetOf<String>()
        val posts = java.util.Collections.synchronizedList(mutableListOf<String>())
        val out = object : ChatOut {
            override fun post(channelId: String, card: Card): String { posts += channelId; return "m${posts.size}" }
            override fun edit(channelId: String, messageId: String, card: Card) = messageId !in gone
        }
        tokens.write("MTU3NjI3NzIzNjk3MTk5OTM0Mw.x.y")
        val b = DiscordBot(tokens, commands, playInto = { outputs += it }, scope = scope, rules = BotRulesStore(File(dir, "r.json")), player = player, connect = { _, _ ->
            object : BotConnection { override val name = "MUVYN Test"; override val chat = out; override fun close() {} }
        }).also { it.start(); waitFor(it) { s -> s is BotStatus.Online } }
        b.joined(BotPlace("srv", "MUVYN Kitchen", "jam", "Jamming"), PcmMixer(), 2)
        play()
        eventually { posts.size == 1 }
        gone += "m1"
        repeat(3) { i ->
            playing.value = playing.value.copy(current = Song("n$i", "Next $i", "Artist", 200, null), queue = listOf(Song("n$i", "Next $i", "Artist", 200, null)))
            Thread.sleep(150)
        }
        eventually { posts.size >= 2 }
        Thread.sleep(300)
        assertEquals(2, posts.size)
    }

    @Test fun cardsNeverPing() {
        noPings()
        assertTrue(net.dv8tion.jda.api.utils.messages.MessageCreateData.fromContent("@everyone").allowedMentions.isEmpty())
    }
}
