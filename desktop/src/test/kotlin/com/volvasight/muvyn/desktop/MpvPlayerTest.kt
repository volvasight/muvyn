package com.volvasight.muvyn.desktop

import com.volvasight.muvyn.data.StreamResolver
import com.volvasight.muvyn.data.source.MusicSource
import com.volvasight.muvyn.data.source.ResolvedStream
import com.volvasight.muvyn.data.source.Song
import com.volvasight.muvyn.player.RepeatMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Plays real (silent, 1 second) wav files through a real mpv with its sound output turned off. Skipped when mpv isn't installed. */
class MpvPlayerTest {
    private val dir = java.nio.file.Files.createTempDirectory("muvyn-test").toFile()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var player: MpvPlayer? = null

    private val songs = (0..2).map { Song("t$it", "T$it", "A$it", 1, null) }

    private val source = object : MusicSource {
        override suspend fun search(query: String) = emptyList<Song>()
        override suspend fun related(song: Song) = emptyList<Song>()
        override suspend fun resolve(song: Song, low: Boolean): ResolvedStream {
            if (song.id.startsWith("radio:")) throw AssertionError("a station is never looked up")
            if (song.id.startsWith("bad")) throw java.io.FileNotFoundException("no audio")
            if (song.id == "slow") kotlinx.coroutines.delay(1_500) // a link that takes a while, like YouTube's
            slowServer?.let { if (song.id == "late") return ResolvedStream("http://127.0.0.1:${it.address.port}/late.wav", "audio/wav", 0, Long.MAX_VALUE) }
            return ResolvedStream(File(dir, "${song.id}.wav").path, "audio/wav", 0, Long.MAX_VALUE)
        }
    }

    @Before fun setUp() {
        assumeTrue("mpv not installed", runCatching { ProcessBuilder("mpv", "--version").start().waitFor() == 0 }.getOrDefault(false))
        (songs + Song("bad", "Bad", "A", 1, null)).forEach { File(dir, "${it.id}.wav").writeBytes(silence(seconds = 1)) }
        player = MpvPlayer(StreamResolver(source, scope), scope, File(dir, "last.json"), listOf("--ao=null"))
    }

    /** Answers 1.5 s late, like the app's local copy of a song still coming in: mpv has the link but hasn't started. */
    private var slowServer: com.sun.net.httpserver.HttpServer? = null

    @After fun tearDown() { player?.close(); slowServer?.stop(0); dir.deleteRecursively() }

    private fun silence(seconds: Int): ByteArray {
        val rate = 8000; val data = ByteArray(rate * seconds * 2)
        return ByteBuffer.allocate(44 + data.size).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray()); putInt(36 + data.size); put("WAVEfmt ".toByteArray()); putInt(16); putShort(1); putShort(1)
            putInt(rate); putInt(rate * 2); putShort(2); putShort(16); put("data".toByteArray()); putInt(data.size); put(data)
        }.array()
    }

    private fun <T> wait(what: String, ms: Long = 15_000, block: suspend () -> T): T = runBlocking {
        try { withTimeout(ms) { block() } } catch (e: kotlinx.coroutines.TimeoutCancellationException) { throw AssertionError("timed out waiting for $what: ${player!!.state.value}") }
    }

    @Test fun playsTheWholeQueueAndEnds() {
        val p = player!!
        val seen = mutableListOf<Int>()
        val watcher = scope.let { kotlinx.coroutines.GlobalScope }.let { _ -> Thread { runBlocking { p.state.collect { if (seen.lastOrNull() != it.currentIndex) seen += it.currentIndex } } }.apply { isDaemon = true; start() } }
        p.playList(songs, 0, "Test")
        wait("the queue to end") { p.state.first { it.ended } }
        assertEquals(listOf(0, 1, 2), seen)
        assertFalse(p.state.value.isPlaying)
        assertEquals("Test", p.state.value.from)
        watcher.interrupt()
    }

    @Test fun aStationPlaysFromItsOwnStreamWithNoLength() {
        val p = player!!
        File(dir, "live.wav").writeBytes(silence(seconds = 5))
        p.playList(listOf(Song("radio:abc", "Some FM", "Indonesia · pop", 0, null, streamUrl = File(dir, "live.wav").path)), 0, "Radio")
        wait("the station to play") { p.state.first { it.isPlaying } }
        p.seekTo(3_000)
        assertEquals(0L, p.state.value.durationMs)
        assertTrue(p.state.value.current!!.id == "radio:abc")
    }

    @Test fun stationInitialsAreTheFirstLettersOfTwoWords() {
        assertEquals("RP", stationInitials("Radio Prambors FM"))
        assertEquals("1", stationInitials("1"))
        assertEquals("", stationInitials("..."))
    }

    @Test fun pauseHoldsThePlaceAndPlayGoesOn() {
        val p = player!!
        p.playList(songs, 0)
        wait("sound to start") { p.state.first { it.isPlaying } }
        p.pause()
        assertFalse(p.state.value.wantsPlay)
        p.toggle()
        assertTrue(p.state.value.wantsPlay)
        wait("playing again") { p.state.first { it.isPlaying } }
    }

    @Test fun nextAndPreviousMoveThroughTheList() {
        val p = player!!
        p.playList(songs, 0)
        wait("the first song") { p.state.first { it.isPlaying } }
        p.next()
        wait("the second song") { p.state.first { it.currentIndex == 1 && it.isPlaying } }
        p.next()
        wait("the third song") { p.state.first { it.currentIndex == 2 && it.isPlaying } }
        p.next() // at the end with repeat off: stays
        assertEquals(2, p.state.value.currentIndex)
        Thread.sleep(500) // position under 3 s: previous goes to the earlier song
        p.previous()
        wait("back to the second song") { p.state.first { it.currentIndex == 1 } }
    }

    @Test fun repeatAllStartsOverAndRepeatOneStays() {
        val p = player!!
        p.cycleRepeat(); assertEquals(RepeatMode.ALL, p.state.value.repeatMode)
        p.playList(songs.take(2), 1)
        wait("wrap around to the first song") { p.state.first { it.currentIndex == 0 } }
        p.cycleRepeat(); assertEquals(RepeatMode.ONE, p.state.value.repeatMode)
        Thread.sleep(2500)
        assertEquals(0, p.state.value.currentIndex)
        assertTrue(p.state.value.wantsPlay)
    }

    @Test fun shuffleKeepsThePlayingSongFirstAndPlaysEveryOne() {
        val p = player!!
        p.playList(songs, 1)
        p.cycleShuffle()
        val order = p.state.value.order!!
        assertEquals(1, order.first()); assertEquals(setOf(0, 1, 2), order.toSet())
        p.cycleShuffle(); assertTrue(p.state.value.smart) // the second press: Smart shuffle
        p.cycleShuffle(); assertEquals(null, p.state.value.order)
    }

    @Test fun aNewListWithShuffleOnGetsItsOwnOrder() {
        val p = player!!
        p.playList(songs, 2)
        p.cycleShuffle()
        // one song picked from the search box while a longer list plays shuffled: the old order pointed past its end
        p.playList(songs.take(1), 0)
        assertEquals(listOf(0), p.state.value.order)
        assertEquals(1, p.state.value.queue.size)
    }

    @Test fun aSongWithNoAudioIsSkipped() {
        val p = player!!
        val list = listOf(songs[0], Song("bad", "Bad", "A", 1, null), songs[2])
        p.playList(list.take(1) + list.drop(1), 1)
        wait("to move past the broken song") { p.state.first { it.currentIndex == 2 } }
    }

    @Test fun aTrimPlaysOnlyItsPartAndCanChangeWhilePlaying() {
        File(dir, "long.wav").writeBytes(silence(seconds = 4))
        val trims = com.volvasight.muvyn.player.Trims(FilePrefs(File(dir, "trims.json")))
        trims["long"] = com.volvasight.muvyn.player.Trim(1_000, 2_500) // as a phone backup brings it
        player!!.close()
        val p = MpvPlayer(StreamResolver(source, scope), scope, null, listOf("--ao=null"), trims = trims).also { player = it }
        val long = Song("long", "Long", "A", 4, null)
        p.playList(listOf(long, songs[0]), 0)
        wait("the trimmed song to play") { p.state.first { it.isPlaying && it.wholeMs > 3_500 } }
        assertEquals(1_500L, p.state.value.durationMs)
        assertTrue(p.position.value in 0..1_500)
        val started = System.currentTimeMillis()
        wait("the next song") { p.state.first { it.currentIndex == 1 } }
        assertTrue("ended at its trim, not at 4 s", System.currentTimeMillis() - started < 2_500)

        // the menu's "Start this song here" keeps the song going; "End this song here" moves on
        trims["long"] = null
        p.playList(listOf(long, songs[0]), 0)
        wait("the whole song") { p.state.first { it.isPlaying && it.durationMs > 3_500 } }
        p.setTrim("long", com.volvasight.muvyn.player.Trim(500))
        assertEquals(500L, p.state.value.trim?.startMs)
        assertEquals(p.state.value.wholeMs - 500, p.state.value.durationMs)
        assertEquals(0, p.state.value.currentIndex)
        p.setTrim("long", com.volvasight.muvyn.player.Trim(500, 1_000), skip = true)
        wait("the next song after End here") { p.state.first { it.currentIndex == 1 } }
        assertEquals(com.volvasight.muvyn.player.Trim(500, 1_000), trims["long"])
    }

    @Test fun aSmartTrimPlaysWhileOnAndPlayTheWholeSongKeepsItAway() {
        File(dir, "long.wav").writeBytes(silence(seconds = 4))
        val prefs = FilePrefs(File(dir, "smart.json"))
        com.volvasight.muvyn.player.Trims(prefs)["long"] = com.volvasight.muvyn.player.Trim(1_000) // as if SponsorBlock had answered
        val smart = com.volvasight.muvyn.player.SmartTrims(prefs, okhttp3.OkHttpClient())
        var on = false
        player!!.close()
        val p = MpvPlayer(StreamResolver(source, scope), scope, null, listOf("--ao=null"), smartTrims = smart, smartTrimOn = { on }).also { player = it }
        val long = Song("long", "Long", "A", 4, null)
        p.playList(listOf(long), 0)
        wait("the whole song with smart trim off") { p.state.first { it.isPlaying && it.wholeMs > 3_500 } }
        assertEquals(null, p.state.value.trim)
        on = true
        p.playList(listOf(long), 0)
        wait("the smart trim") { p.state.first { it.isPlaying && it.trim != null } }
        assertEquals(1_000L, p.state.value.trim!!.startMs)
        p.setTrim("long", null)
        assertEquals(null, p.state.value.trim)
        assertEquals(null, smart["long"])
    }

    @Test fun soundFiltersGoOnAndOffWhilePlaying() {
        val p = player!!
        p.playList(songs, 0)
        wait("sound to start") { p.state.first { it.isPlaying } }
        p.setFilter("loud", Sound.LOUDNESS); p.setFilter("quiet", Sound.skipQuiet()); p.setFilter("mono", Sound.MONO); p.setFilter("space", Sound.spatial(com.volvasight.muvyn.player.SpatialSetting.STRONG))
        p.setFilter("loud", null)
        wait("the queue to end with filters on") { p.state.first { it.ended } }
    }

    @Test fun aSongThatCantLoadSaysSoAndTheNextOnePlays() {
        val p = player!!
        p.playList(listOf(Song("bad", "Bad", "A", 1, null), songs[0]), 0)
        wait("the next song") { p.state.first { it.currentIndex == 1 && it.isPlaying } }
        assertEquals(null, p.notice.value) // playing again clears the line
    }

    @Test fun whenEverySongFailsItStopsAndSaysSo() {
        val p = player!!
        p.playList((1..3).map { Song("bad$it", "Bad$it", "A", 1, null) }, 0)
        wait("the stop") { p.notice.first { it?.startsWith("Nothing will play") == true } }
        assertFalse(p.state.value.wantsPlay)
        assertEquals("Nothing will play. Check your connection.", p.notice.value)
    }

    @Test fun aJumpWhileTheSongIsStillStartingIsKept() {
        File(dir, "slow.wav").writeBytes(silence(seconds = 6))
        val p = player!!
        p.playList(listOf(Song("slow", "Slow", "A", 6, null)), 0)
        Thread.sleep(300) // still asking for the link
        p.seekTo(4_000)
        wait("the song to play") { p.state.first { it.isPlaying } }
        Thread.sleep(500)
        assertTrue("plays from the jump, not from the start: ${p.position.value}", p.position.value >= 3_900)
    }

    @Test fun smartShuffleAddsOneSuggestionAfterEveryThreeAndShuffleOffTakesThemOut() {
        val mine = (0 until 9).map { Song("m$it", "M$it", "Artist $it", 60, null) }
        val similar = (0 until 10).map { Song("s$it", "S$it", "Other", 60, null) }
        mine.forEach { File(dir, "${it.id}.wav").writeBytes(silence(seconds = 1)) }
        player!!.close()
        val p = MpvPlayer(StreamResolver(source, scope), scope, null, listOf("--ao=null"), related = { similar }, notSuggested = { setOf("s0") }).also { player = it }
        p.playList(mine, 0); p.pause()
        p.cycleShuffle(); assertTrue(p.state.value.shuffle); assertFalse(p.state.value.smart)
        p.cycleShuffle(); assertTrue(p.state.value.smart)
        wait("the suggestions") { p.state.first { s -> s.queue.any { it.suggested } } }
        val s = p.state.value
        val next = s.order!!.drop(1).map { s.queue[it] }
        // every fourth song is a suggestion: three of yours, then one
        next.forEachIndexed { i, song -> assertEquals("place $i", i % 4 == 3, song.suggested) }
        assertFalse("never a song marked Not this song", s.queue.any { it.id == "s0" })
        p.cycleShuffle()
        assertFalse(p.state.value.shuffle)
        assertEquals(mine, p.state.value.queue)
    }

    @Test fun theQueueGrowsWithSimilarSongsNearItsEndButNotOnRepeatOne() {
        val similar = (0 until 25).map { Song("s$it", "S$it", "Other", 60, null) } + songs[0]
        var asked = 0
        player!!.close()
        val p = MpvPlayer(StreamResolver(source, scope), scope, null, listOf("--ao=null"), related = { asked++; similar }).also { player = it }
        p.cycleRepeat(); p.cycleRepeat(); assertEquals(RepeatMode.ONE, p.state.value.repeatMode)
        p.playList(songs.take(2), 0); p.pause()
        Thread.sleep(300)
        assertEquals(0, asked)
        p.cycleRepeat() // off: the last songs are playing, so similar ones come now
        wait("similar songs") { p.state.first { it.queue.size > 2 } }
        val q = p.state.value.queue
        assertEquals(22, q.size)
        assertEquals(q.size, q.distinctBy { it.id }.size)
        p.skipTo(1); Thread.sleep(300)
        assertEquals("asked once for the same end of the queue", 1, asked)
    }

    @Test fun crossfadeBringsTheNextSongInUnderTheEndOfThisOne() {
        val two = (0..1).map { Song("j$it", "J$it", "A", 8, null) }
        two.forEach { File(dir, "${it.id}.wav").writeBytes(silence(seconds = 8)) }
        player!!.close()
        val p = MpvPlayer(StreamResolver(source, scope), scope, null, listOf("--ao=null"), fadeSeconds = { 2 }, beatsAllowed = { false }).also { player = it }
        p.playList(two, 0)
        wait("sound to start") { p.state.first { it.isPlaying } }
        val began = System.currentTimeMillis()
        wait("the next song") { p.state.first { it.currentIndex == 1 } }
        val at = System.currentTimeMillis() - began
        assertTrue("the next song came in at $at ms, under the last 2 s of 8", at in 5_000..7_300)
        assertTrue(p.state.value.isPlaying)
        wait("the end") { p.state.first { it.ended } }
    }

    /** Bass swap, Filter sweep and Auto run the same join as Silk blend, with their filter moving on both songs, and leave the new song's chain clean. */
    @Test fun everyTransitionStyleJoinsAndEnds() {
        for (style in 1..3) {
            val two = (0..1).map { Song("s$style$it", "S$it", "A", 8, null) }
            two.forEach { File(dir, "${it.id}.wav").writeBytes(silence(seconds = 8)) }
            player!!.close()
            val p = MpvPlayer(StreamResolver(source, scope), scope, null, listOf("--ao=null"), fadeSeconds = { 2 }, beatsAllowed = { false }, transition = { style }).also { player = it }
            p.playList(two, 0)
            wait("sound to start") { p.state.first { it.isPlaying } }
            val began = System.currentTimeMillis()
            wait("the next song, style $style") { p.state.first { it.currentIndex == 1 } }
            assertTrue("style $style came in at ${System.currentTimeMillis() - began} ms", System.currentTimeMillis() - began in 5_000..7_300)
            wait("the end, style $style") { p.state.first { it.ended } }
        }
    }

    @Test fun twoSongsWithTheSameBeatJoinOverWholeBars() {
        val two = (0..1).map { Song("b$it", "B$it", "A", 20, null) }
        two.forEachIndexed { i, s -> File(dir, "${s.id}.wav").writeBytes(clicks(seconds = 20, bpm = 120, offsetMs = 130 * i)) }
        player!!.close()
        val p = MpvPlayer(StreamResolver(source, scope), scope, null, listOf("--ao=null"), fadeSeconds = { 2 }).also { player = it }
        p.playList(two, 0)
        wait("sound to start") { p.state.first { it.isPlaying } }
        val began = System.currentTimeMillis()
        wait("the next song", ms = 30_000) { p.state.first { it.currentIndex == 1 } }
        val at = System.currentTimeMillis() - began
        // three bars at 120 BPM: 6 s of overlap, not the 2 s of a plain one
        assertTrue("the overlap began at $at ms", at in 12_500..14_600)
        assertTrue(p.state.value.isPlaying)
    }

    /** A click every beat, the first [offsetMs] in, at full level over silence. */
    private fun clicks(seconds: Int, bpm: Int, offsetMs: Int): ByteArray {
        val rate = 8000; val n = rate * seconds
        val pcm = ShortArray(n)
        var at = offsetMs * rate / 1000
        val r = java.util.Random(1)
        while (at < n) { for (i in 0 until 160) if (at + i < n) pcm[at + i] = ((r.nextGaussian() * 9000) * Math.exp(-i / 30.0)).toInt().toShort(); at += rate * 60 / bpm }
        return ByteBuffer.allocate(44 + n * 2).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray()); putInt(36 + n * 2); put("WAVEfmt ".toByteArray()); putInt(16); putShort(1); putShort(1)
            putInt(rate); putInt(rate * 2); putShort(2); putShort(16); put("data".toByteArray()); putInt(n * 2); pcm.forEach { putShort(it) }
        }.array()
    }

    @Test fun theBeatReaderFindsTheTempoAndTheClicks() {
        val f = File(dir, "clicks.wav").apply { writeBytes(clicks(seconds = 20, bpm = 120, offsetMs = 130)) }
        val g = readBeats(f.path, 2_000, 18_000)!!
        assertEquals(120.0, g.bpm, 1.0)
        assertTrue("sure: ${g.confidence}", g.isSure && g.whole)
        val miss = ((g.firstBeatMs - 130) % 500 + 500) % 500
        assertTrue("beats on the clicks, off by $miss ms", miss < 30 || miss > 470)
    }

    @Test fun theQueueComesBackAfterARestart() {
        val p = player!!
        p.playList(songs, 1, "Saved")
        wait("sound to start") { p.state.first { it.isPlaying } }
        p.close()
        val again = MpvPlayer(StreamResolver(source, scope), scope, File(dir, "last.json"), listOf("--ao=null"))
        try {
            val s = again.state.value
            assertEquals(1, s.currentIndex); assertEquals(3, s.queue.size); assertEquals("Saved", s.from)
            assertFalse(s.wantsPlay) // comes back paused
        } finally { again.close() }
    }

    @Test fun thePlayRecordsHistoryAndTheListen() {
        val db = androidx.room.Room.inMemoryDatabaseBuilder<com.volvasight.muvyn.data.db.AppDatabase>(factory = { com.volvasight.muvyn.data.db.AppDatabase_Impl() })
            .setDriver(androidx.sqlite.driver.bundled.BundledSQLiteDriver()).setQueryCoroutineContext(Dispatchers.IO).build()
        val recorder = PlayRecorder(com.volvasight.muvyn.data.HistoryRecorder(db.history(), db.songs()), com.volvasight.muvyn.data.ListenLog(db.listens(), scope)) { db.plays().count(it, 1L) }
        player?.close()
        val p = MpvPlayer(StreamResolver(source, scope), scope, null, listOf("--ao=null"), recorder = recorder)
        try {
            File(dir, "long.wav").writeBytes(silence(seconds = 4))
            p.playList(listOf(Song("long", "Long", "A", 4, null)), 0)
            wait("the song to end") { p.state.first { it.ended } }
            wait("the song in history") { db.history().observeRecent().first { list -> list.isNotEmpty() } }
            assertEquals("long", runBlocking { db.history().observeRecent().first().first().id })
            // the listen is written once sound has run for a second, and updated as it goes
            wait("a listen with seconds heard") { db.listens().observeAll().first { rows -> rows.isNotEmpty() } }
        } finally { p.close(); db.close() }
    }

    // ---- Discord: the player's sound goes to the bot instead of the speakers ----

    /** [seconds] of a 440 Hz tone at 48 kHz stereo, loud enough to measure (peak 8000). */
    /** A 440 Hz tone, silent from [loudFor] seconds on. */
    private fun tone(seconds: Int, loudFor: Int = seconds): ByteArray {
        val n = 48_000 * seconds
        val b = ByteBuffer.allocate(44 + n * 4).order(ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()).putInt(36 + n * 4).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(2)
            .putInt(48_000).putInt(48_000 * 4).putShort(4).putShort(16).put("data".toByteArray()).putInt(n * 4)
        repeat(n) { val v = if (it >= loudFor * 48_000) 0 else (Math.sin(2 * Math.PI * 440 * it / 48_000) * 8000).toInt().toShort(); b.putShort(v).putShort(v) }
        return b.array()
    }

    private val toneSongs = listOf(Song("tone", "Tone", "A", 8, null), Song("tone2", "Tone 2", "A", 8, null))

    private fun startTone(): MpvPlayer {
        toneSongs.forEach { File(dir, "${it.id}.wav").writeBytes(tone(8)) }
        val p = player!!
        p.playList(toneSongs, 0)
        wait("the tone to play") { p.state.first { it.isPlaying } }
        return p
    }

    /** Takes frames the way Discord does, one every 20 ms, for [ms]; the loudest sample heard. */
    private fun pull(mixer: com.volvasight.muvyn.desktop.bot.PcmMixer, ms: Long): Int {
        var peak = 0
        val start = System.nanoTime(); var due = start
        while (System.nanoTime() - start < ms * 1_000_000) {
            due += 20_000_000; Thread.sleep(((due - System.nanoTime()) / 1_000_000).coerceAtLeast(0))
            mixer.next()?.let { f -> val bb = ByteBuffer.wrap(f); while (bb.hasRemaining()) peak = maxOf(peak, kotlin.math.abs(bb.getShort().toInt())) }
        }
        return peak
    }

    @Test fun intoDiscordKeepsSongAndPosition() {
        val p = startTone()
        Thread.sleep(600)
        val before = p.position.value
        val mixer = com.volvasight.muvyn.desktop.bot.PcmMixer()
        p.playInto(mixer)
        assertTrue(p.inDiscord.value)
        assertEquals(0, p.state.value.currentIndex)
        assertTrue(p.state.value.wantsPlay)
        // the song goes on from the same moment, not from the start
        pull(mixer, 300)
        assertTrue("restarted at ${p.position.value} after $before", p.position.value >= before - 150)
        // at first mpv runs ahead until the small buffers between it and Discord are full; then it keeps Discord's pace
        pull(mixer, 1200)
        val p1 = p.position.value
        val peak = pull(mixer, 1000)
        val moved = p.position.value - p1
        assertTrue("moved $moved ms in 1 s", moved in 600..1400)
        assertTrue("silent: $peak", peak > 4000)
        assertEquals(0, p.state.value.currentIndex)
    }

    @Test fun noPullNoProgress() {
        val p = startTone()
        val mixer = com.volvasight.muvyn.desktop.bot.PcmMixer()
        p.playInto(mixer)
        pull(mixer, 300)
        Thread.sleep(1500) // nobody takes the sound: mpv fills the small buffers and waits
        val p0 = p.position.value
        Thread.sleep(1500)
        assertTrue("moved ${p.position.value - p0} ms with nobody listening", p.position.value - p0 < 200)
    }

    @Test fun backFromDiscordIsPaused() {
        val p = startTone()
        val mixer = com.volvasight.muvyn.desktop.bot.PcmMixer()
        p.playInto(mixer)
        pull(mixer, 800)
        val at = p.position.value
        p.playInto(null)
        assertFalse(p.inDiscord.value)
        assertFalse(p.state.value.wantsPlay)
        assertEquals(0, p.state.value.currentIndex)
        Thread.sleep(500)
        assertTrue("jumped from $at to ${p.position.value}", kotlin.math.abs(p.position.value - at) < 700)
    }

    @Test fun volumeSliderIgnoredInDiscord() {
        val p = startTone()
        p.setVolume(20)
        val mixer = com.volvasight.muvyn.desktop.bot.PcmMixer()
        p.playInto(mixer)
        pull(mixer, 300)
        assertTrue("the slider's 20% reached Discord", pull(mixer, 500) > 4000)
    }

    @Test fun switchingToDiscordIsNoNewPlay() {
        val p = startTone()
        val seen = mutableListOf<Int>()
        val mixer = com.volvasight.muvyn.desktop.bot.PcmMixer()
        p.playInto(mixer)
        pull(mixer, 500)
        assertEquals(1, mixer.size) // the old mpv's stream is gone, only the new one sends sound
        assertEquals("tone", p.state.value.current?.id)
        seen += p.state.value.currentIndex
        assertEquals(listOf(0), seen)
    }

    @Test fun positionInDiscordFollowsWhatWasSent() {
        val p = startTone()
        val mixer = com.volvasight.muvyn.desktop.bot.PcmMixer()
        p.playInto(mixer)
        pull(mixer, 1500)
        // every 200 ms of sound sent, the position moves about 200 ms: no 1.4 s jumps from mpv's raw output. A slow machine
        // (CI's Mac) moves it in uneven steps, 0 then 300, so each step is only held under a jump and the sum near what was sent
        val steps = (1..8).map { val a = p.position.value; pull(mixer, 200); p.position.value - a }
        assertTrue("steps $steps", steps.all { it in 0..400 } && steps.sum() in 1000..2200)
    }

    /** A skip in Discord starts the next song's time at 0:00, not where the last one was. */
    @Test fun skipInDiscordStartsAtZero() {
        val p = startTone()
        val mixer = com.volvasight.muvyn.desktop.bot.PcmMixer()
        p.playInto(mixer)
        pull(mixer, 3000)
        assertTrue("first song moved: ${p.position.value}", p.position.value > 2000)
        p.next()
        val seen = mutableListOf<Long>()
        repeat(10) { pull(mixer, 200); seen += p.position.value }
        assertTrue("after the skip $seen", seen.all { it < 2500 })
    }

    /** A jump in the app is heard in Discord within moments: the bot doesn't play on from where it was. */
    @Test fun seekInDiscordIsHeard() {
        toneSongs.forEach { File(dir, "${it.id}.wav").writeBytes(tone(30, loudFor = 15)) }
        val p = player!!
        p.playList(toneSongs, 0)
        wait("the tone to play") { p.state.first { it.isPlaying } }
        val mixer = com.volvasight.muvyn.desktop.bot.PcmMixer()
        p.playInto(mixer)
        assertTrue("loud before the jump", pull(mixer, 1500) > 1000)
        p.seekTo(20_000)
        pull(mixer, 400)
        assertEquals("silent part heard after the jump", 0, pull(mixer, 600))
        assertTrue("time follows the jump: ${p.position.value}", p.position.value in 19_500..22_500)
    }

    /** /play brings the bot in while the song is still being looked up: once it's found, Discord hears it. */
    @Test fun joinWhileStillLookingUpIsHeard() {
        File(dir, "slow.wav").writeBytes(tone(8))
        val p = player!!
        p.playList(listOf(Song("slow", "Slow", "A", 8, null)), 0)
        val mixer = com.volvasight.muvyn.desktop.bot.PcmMixer()
        p.playInto(mixer)
        assertTrue("heard in Discord", pull(mixer, 4000) > 1000)
    }

    /** /play brings the bot in just after the song started on the speakers: Discord hears it from there. */
    @Test fun joinJustAfterStartIsHeard() {
        File(dir, "slow.wav").writeBytes(tone(8))
        val p = player!!
        p.playList(listOf(Song("slow", "Slow", "A", 8, null)), 0)
        wait("the song to play") { p.state.first { it.isPlaying } }
        val mixer = com.volvasight.muvyn.desktop.bot.PcmMixer()
        p.playInto(mixer)
        assertTrue("heard in Discord", pull(mixer, 3000) > 1000)
    }

    /** The bot comes in after mpv was handed the song but before it started: Discord still gets the song. */
    @Test fun joinWhileMpvStartsIsHeard() {
        val wav = tone(8)
        slowServer = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 4).apply {
            createContext("/") { ex -> Thread.sleep(1_500); ex.sendResponseHeaders(200, wav.size.toLong()); ex.responseBody.use { it.write(wav) } }
            start()
        }
        val p = player!!
        p.playList(listOf(Song("late", "Late", "A", 8, null)), 0)
        Thread.sleep(400)
        val mixer = com.volvasight.muvyn.desktop.bot.PcmMixer()
        p.playInto(mixer)
        assertTrue("heard in Discord", pull(mixer, 5000) > 1000)
    }
}
