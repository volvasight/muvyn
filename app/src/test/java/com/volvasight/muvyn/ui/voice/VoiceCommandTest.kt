package com.volvasight.muvyn.ui.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Every spoken command a driver might say, in Indonesian and English. */
class VoiceCommandTest {
    @Test fun playQueryKeepsTheSpeakersWords() {
        assertEquals(VoiceCommand.PlayQuery("Payung Teduh"), parseVoiceCommand("Putar Payung Teduh"))
        assertEquals(VoiceCommand.PlayQuery("Mari Bercerita"), parseVoiceCommand("play Mari Bercerita"))
        assertEquals(VoiceCommand.PlayQuery("Hati-Hati di Jalan"), parseVoiceCommand("mainkan Hati-Hati di Jalan"))
        assertEquals(VoiceCommand.PlayQuery("Tulus"), parseVoiceCommand("setel Tulus."))
    }

    @Test fun titleContainingCommandWordsStillSearches() {
        // the leading verb wins: the rest is a title, even when it names a control
        assertEquals(VoiceCommand.PlayQuery("Berhenti di Sini"), parseVoiceCommand("putar Berhenti di Sini"))
        assertEquals(VoiceCommand.PlayQuery("Next to You"), parseVoiceCommand("play Next to You"))
        assertEquals(VoiceCommand.PlayQuery("Volume"), parseVoiceCommand("putar Volume"))
        assertEquals(VoiceCommand.PlayQuery("Pause"), parseVoiceCommand("play Pause"))
    }

    @Test fun plainWordsSearch() {
        assertEquals(VoiceCommand.SearchQuery("Voice of Baceprot"), parseVoiceCommand("Voice of Baceprot"))
        assertEquals(VoiceCommand.SearchQuery("KALA", explicit = true), parseVoiceCommand("cari KALA"))
        assertEquals(VoiceCommand.SearchQuery("Billie Eilish", explicit = true), parseVoiceCommand("search Billie Eilish"))
    }

    @Test fun pauseAndResume() {
        for (said in listOf("jeda", "pause", "stop", "berhenti", "tolong jeda dulu", "pause please", "hentikan lagu ini"))
            assertEquals(said, VoiceCommand.Pause, parseVoiceCommand(said))
        for (said in listOf("lanjut", "resume", "lanjutkan", "teruskan", "play", "putar"))
            assertEquals(said, VoiceCommand.Resume, parseVoiceCommand(said))
    }

    @Test fun nextAndPrevious() {
        for (said in listOf("berikutnya", "next", "skip", "lagu berikutnya", "next song", "selanjutnya", "lewati"))
            assertEquals(said, VoiceCommand.Next, parseVoiceCommand(said))
        for (said in listOf("sebelumnya", "previous", "back", "lagu sebelumnya", "kembali"))
            assertEquals(said, VoiceCommand.Previous, parseVoiceCommand(said))
    }

    @Test fun volumeStepsAndPercent() {
        assertEquals(VoiceCommand.VolumeSteps(1), parseVoiceCommand("volume naik"))
        assertEquals(VoiceCommand.VolumeSteps(-1), parseVoiceCommand("volume turun"))
        assertEquals(VoiceCommand.VolumeSteps(1), parseVoiceCommand("naikkan volume"))
        assertEquals(VoiceCommand.VolumeSteps(-1), parseVoiceCommand("volume down"))
        assertEquals(VoiceCommand.VolumeSteps(3), parseVoiceCommand("volume naik 3"))
        assertEquals(VoiceCommand.VolumeSteps(-2), parseVoiceCommand("turunkan volume 2"))
        assertEquals(VoiceCommand.VolumeSteps(1), parseVoiceCommand("keraskan"))
        assertEquals(VoiceCommand.VolumeSteps(-1), parseVoiceCommand("pelankan"))
        assertEquals(VoiceCommand.VolumePercent(50), parseVoiceCommand("volume 50"))
        assertEquals(VoiceCommand.VolumePercent(80), parseVoiceCommand("volume 80 persen"))
        assertEquals(VoiceCommand.VolumePercent(100), parseVoiceCommand("volume 150 persen"))
        assertEquals(VoiceCommand.VolumePercent(0), parseVoiceCommand("volume 0%"))
    }

    @Test fun shuffleOnOffAndFlip() {
        assertEquals(VoiceCommand.Shuffle(null), parseVoiceCommand("acak"))
        assertEquals(VoiceCommand.Shuffle(null), parseVoiceCommand("shuffle"))
        assertEquals(VoiceCommand.Shuffle(true), parseVoiceCommand("acak nyala"))
        assertEquals(VoiceCommand.Shuffle(true), parseVoiceCommand("nyalakan acak"))
        assertEquals(VoiceCommand.Shuffle(false), parseVoiceCommand("acak mati"))
        assertEquals(VoiceCommand.Shuffle(false), parseVoiceCommand("matikan acak"))
        assertEquals(VoiceCommand.Shuffle(true), parseVoiceCommand("shuffle on"))
        assertEquals(VoiceCommand.Shuffle(false), parseVoiceCommand("shuffle off"))
    }

    @Test fun repeatModes() {
        assertEquals(VoiceCommand.Repeat(null), parseVoiceCommand("ulangi"))
        assertEquals(VoiceCommand.Repeat(null), parseVoiceCommand("repeat"))
        assertEquals(VoiceCommand.Repeat(VoiceCommand.Repeat.Mode.ALL), parseVoiceCommand("ulangi nyala"))
        assertEquals(VoiceCommand.Repeat(VoiceCommand.Repeat.Mode.ALL), parseVoiceCommand("repeat all"))
        assertEquals(VoiceCommand.Repeat(VoiceCommand.Repeat.Mode.ONE), parseVoiceCommand("ulangi satu"))
        assertEquals(VoiceCommand.Repeat(VoiceCommand.Repeat.Mode.ONE), parseVoiceCommand("repeat one"))
        assertEquals(VoiceCommand.Repeat(VoiceCommand.Repeat.Mode.OFF), parseVoiceCommand("matikan ulangi"))
        assertEquals(VoiceCommand.Repeat(VoiceCommand.Repeat.Mode.OFF), parseVoiceCommand("repeat off"))
    }

    @Test fun unknownIsNotGuessed() {
        assertEquals(VoiceCommand.Unknown(""), parseVoiceCommand(""))
        assertEquals(VoiceCommand.Unknown("volume"), parseVoiceCommand("volume"))
        assertEquals(VoiceCommand.Unknown("putar lagu"), parseVoiceCommand("putar lagu"))
        assertEquals(VoiceCommand.Unknown("cari"), parseVoiceCommand("cari"))
    }

    @Test fun fullVoiceOnlyRunsPlainCommands() {
        // controls and explicit putar/cari run; plain words (sung lyrics, chat) never do
        assertTrue(fullVoiceRuns(parseVoiceCommand("berikutnya")))
        assertTrue(fullVoiceRuns(parseVoiceCommand("jeda")))
        assertTrue(fullVoiceRuns(parseVoiceCommand("putar Payung Teduh")))
        assertTrue(fullVoiceRuns(parseVoiceCommand("cari Payung Teduh")))
        assertTrue(fullVoiceRuns(parseVoiceCommand("volume naik")))
        assertFalse(fullVoiceRuns(parseVoiceCommand("Payung Teduh")))
        assertFalse(fullVoiceRuns(parseVoiceCommand("ku ingin berdua denganmu")))
        assertFalse(fullVoiceRuns(parseVoiceCommand("")))
        assertFalse(fullVoiceRuns(parseVoiceCommand("volume")))
    }

    @Test fun fullVoiceNeedsTheWakeCall() {
        // the song itself, lyrics and chat are ignored without the call, command words included
        assertEquals(FullVoiceResult.Ignored, parseFullVoice("berikutnya"))
        assertEquals(FullVoiceResult.Ignored, parseFullVoice("jeda dulu sayang"))
        assertEquals(FullVoiceResult.Ignored, parseFullVoice("putar Payung Teduh"))
        assertEquals(FullVoiceResult.Ignored, parseFullVoice("dia bilang hey muvyn berikutnya"))
        // call + command in one sentence runs at once, in every natural variant of the call
        for (call in listOf("hey muvyn", "hai muvyn", "hei muvin", "halo muvyn", "Hey MUVYN,"))
            assertEquals(call, FullVoiceResult.Run(VoiceCommand.Next), parseFullVoice("$call berikutnya"))
        assertEquals(FullVoiceResult.Run(VoiceCommand.PlayQuery("Payung Teduh")), parseFullVoice("hey muvyn putar Payung Teduh"))
        assertEquals(FullVoiceResult.Run(VoiceCommand.VolumeSteps(1)), parseFullVoice("halo muvin, volume naik"))
        // plain words after the call are the song they want
        assertEquals(FullVoiceResult.Run(VoiceCommand.PlayQuery("Payung Teduh")), parseFullVoice("hey muvyn Payung Teduh"))
    }

    @Test fun wakeAloneOpensTheWindowForTheNextSentence() {
        assertEquals(FullVoiceResult.WakeOnly, parseFullVoice("hey muvyn"))
        assertEquals(FullVoiceResult.WakeOnly, parseFullVoice("Halo Muvin."))
        // inside the window the next sentence needs no call
        assertEquals(FullVoiceResult.Run(VoiceCommand.Next), parseFullVoice("berikutnya", awaiting = true))
        assertEquals(FullVoiceResult.Run(VoiceCommand.Pause), parseFullVoice("jeda", awaiting = true))
        // outside it, the same sentence is ignored again
        assertEquals(FullVoiceResult.Ignored, parseFullVoice("berikutnya", awaiting = false))
    }

    @Test fun customPhrasesInAnyLanguage() {
        val jawa = mapOf("next" to "sabanjure, gas", "pause" to "mandheg", "play" to "setelno", "volume_up" to "banterno")
        assertEquals(VoiceCommand.Next, parseVoiceCommand("sabanjure", jawa))
        assertEquals(VoiceCommand.Next, parseVoiceCommand("gas", jawa))
        assertEquals(VoiceCommand.Pause, parseVoiceCommand("mandheg", jawa))
        assertEquals(VoiceCommand.PlayQuery("Payung Teduh"), parseVoiceCommand("setelno Payung Teduh", jawa))
        assertEquals(VoiceCommand.VolumeSteps(2), parseVoiceCommand("banterno 2", jawa))
        // built-ins keep working beside the custom phrases
        assertEquals(VoiceCommand.Next, parseVoiceCommand("berikutnya", jawa))
        assertEquals(VoiceCommand.Pause, parseVoiceCommand("jeda", jawa))
        // and custom phrases work after the wake call too
        assertEquals(FullVoiceResult.Run(VoiceCommand.Next), parseFullVoice("hey muvyn sabanjure", jawa))
    }

    @Test fun customPhraseBeatsTheBuiltIn() {
        val swapped = mapOf("next" to "jeda")
        assertEquals(VoiceCommand.Next, parseVoiceCommand("jeda", swapped))
        // a longer custom phrase is not shadowed by a shorter one
        val longer = mapOf("pause" to "gas", "next" to "gas terus")
        assertEquals(VoiceCommand.Next, parseVoiceCommand("gas terus", longer))
        assertEquals(VoiceCommand.Pause, parseVoiceCommand("gas", longer))
    }

    @Test fun customWakeCallReplacesTheDefault() {
        val own = mapOf("wake" to "hei bro")
        assertEquals(FullVoiceResult.Run(VoiceCommand.Next), parseFullVoice("hei bro berikutnya", own))
        assertEquals(FullVoiceResult.WakeOnly, parseFullVoice("hei bro", own))
        assertEquals(FullVoiceResult.Ignored, parseFullVoice("hey muvyn berikutnya", own))
    }

    @Test fun tapModeNeedsNoWakeCallAndTitlesStayTitles() {
        // the tap is the call: a title containing the wake words is still just a title
        assertEquals(VoiceCommand.PlayQuery("Hey Muvyn"), parseVoiceCommand("putar Hey Muvyn"))
        assertEquals(VoiceCommand.SearchQuery("hey muvyn"), parseVoiceCommand("hey muvyn"))
        assertEquals(VoiceCommand.Next, parseVoiceCommand("berikutnya"))
    }

    @Test fun fullVoiceRetryWaitsGrowAndPermissionStops() {
        // SpeechRecognizer codes: 7 no-match, 6 speech-timeout, 9 insufficient permissions, 2 network
        // quiet retries stay short enough that a call spoken into the restart
        // gap is not answered seconds late; the focus shield, not this wait,
        // is what stops restarts pausing the music
        assertEquals(900L, fullVoiceRetryMs(7, 0))
        assertEquals(900L, fullVoiceRetryMs(6, 5))
        assertNull(fullVoiceRetryMs(9, 0))
        assertEquals(1_000L, fullVoiceRetryMs(2, 0))
        assertEquals(2_000L, fullVoiceRetryMs(2, 1))
        assertEquals(8_000L, fullVoiceRetryMs(2, 3))
        assertEquals(8_000L, fullVoiceRetryMs(2, 20))
    }

    @Test fun fullVoiceShieldsMusicFromRecognizerFocus() {
        // while the session listens, the speech service's focus requests at every
        // recognizer restart must not pause or duck the song; outside it, focus
        // behaves as always so calls and other apps take over normally
        assertFalse(playerHandlesAudioFocus(fullVoiceListening = true))
        assertTrue(playerHandlesAudioFocus(fullVoiceListening = false))
    }

    @Test fun partialRunsExactControlsButNeverSongRequests() {
        // an exact control after the call may run from a settled partial, so a
        // long listening session never makes "next" wait for its silence timeout
        assertEquals(FullVoiceResult.Run(VoiceCommand.Next), fullVoicePartialAction("hey muvyn berikutnya"))
        assertEquals(FullVoiceResult.Run(VoiceCommand.Pause), fullVoicePartialAction("jeda", awaiting = true))
        assertEquals(FullVoiceResult.Run(VoiceCommand.VolumeSteps(1)), fullVoicePartialAction("halo muvin volume naik"))
        // the call alone opens the window early
        assertEquals(FullVoiceResult.WakeOnly, fullVoicePartialAction("hey muvyn"))
        // song requests wait for the final sentence: the query may still grow
        assertNull(fullVoicePartialAction("hey muvyn putar Payung"))
        assertNull(fullVoicePartialAction("hey muvyn Payung Teduh"))
        assertNull(fullVoicePartialAction("hey muvyn cari Payung"))
        // and without the call a partial is still just the song singing
        assertNull(fullVoicePartialAction("berikutnya"))
        assertNull(fullVoicePartialAction("jeda dulu sayang"))
    }

    @Test fun wakeGlowLightsOnTheFirstPartialWithTheCall() {
        // the marker must answer the moment a partial begins with the call,
        // before the sentence settles or ends (Kyra, v0.1.57: far too late)
        assertTrue(fullVoiceWakeHeard("hey muvyn"))
        assertTrue(fullVoiceWakeHeard("hey muvyn berikutnya"))
        assertTrue(fullVoiceWakeHeard("hai muvin putar Payung"))
        assertTrue(fullVoiceWakeHeard("halo muvyn"))
        // half a call is not a call yet, and the words mid-lyric light nothing
        assertFalse(fullVoiceWakeHeard("hey"))
        assertFalse(fullVoiceWakeHeard("dia bilang hey muvyn berikutnya"))
        assertFalse(fullVoiceWakeHeard("berikutnya"))
        assertFalse(fullVoiceWakeHeard(""))
        // a custom call replaces the default here too
        val own = mapOf("wake" to "hei bro")
        assertTrue(fullVoiceWakeHeard("hei bro next", own))
        assertFalse(fullVoiceWakeHeard("hey muvyn next", own))
    }

    @Test fun fullVoiceAnswersFastWithoutLosingTheShield() {
        // settle and silence hints are the fast values, not v0.1.57's slow ones
        assertEquals(250L, FULL_VOICE_PARTIAL_SETTLE_MS)
        assertTrue(FULL_VOICE_COMPLETE_SILENCE_MS < 4_000L)
        assertTrue(FULL_VOICE_POSSIBLY_COMPLETE_SILENCE_MS < 4_000L)
        // and the music shield is untouched by the speed-up
        assertFalse(playerHandlesAudioFocus(fullVoiceListening = true))
    }
}
