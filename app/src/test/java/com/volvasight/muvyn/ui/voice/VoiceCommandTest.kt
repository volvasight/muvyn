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

    @Test fun fullVoiceRetryWaitsGrowAndPermissionStops() {
        // SpeechRecognizer codes: 7 no-match, 6 speech-timeout, 9 insufficient permissions, 2 network
        assertEquals(600L, fullVoiceRetryMs(7, 0))
        assertEquals(600L, fullVoiceRetryMs(6, 5))
        assertNull(fullVoiceRetryMs(9, 0))
        assertEquals(1_000L, fullVoiceRetryMs(2, 0))
        assertEquals(2_000L, fullVoiceRetryMs(2, 1))
        assertEquals(8_000L, fullVoiceRetryMs(2, 3))
        assertEquals(8_000L, fullVoiceRetryMs(2, 20))
    }
}
