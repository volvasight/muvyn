package com.volvasight.muvyn.data

import com.volvasight.muvyn.data.source.Song
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaylistFileImportTest {

    // ---- M3U ----

    @Test fun m3uReadsExtinfAndLocalPath() {
        val file = PlaylistFileImport.parse(
            "lagu_favorit.m3u",
            """
            #EXTM3U
            #EXTINF:213,Dewa 19 - Kangen
            /storage/emulated/0/Music/Kangen.mp3
            #EXTINF:-1,Sheila On 7 - Dan
            Music/Dan.flac
            """.trimIndent(),
        )
        assertEquals("lagu favorit", file.name)
        assertEquals(0, file.skipped)
        assertEquals(
            listOf(SpotifyTrack("Kangen", "Dewa 19", 213), SpotifyTrack("Dan", "Sheila On 7", 0)),
            file.entries.map { it.track },
        )
        assertEquals("/storage/emulated/0/Music/Kangen.mp3", file.entries[0].localPath)
        assertNull(file.entries[0].youtubeId)
    }

    @Test fun m3uWithoutExtinfTakesTheFileName() {
        val file = PlaylistFileImport.parse("x.m3u8", "Music/Hindia - Evaluasi.mp3\nMusic\\Lomba_Sihir_-_Selamanya.mp3\n")
        assertEquals(
            listOf(SpotifyTrack("Evaluasi", "Hindia", 0), SpotifyTrack("Selamanya", "Lomba Sihir", 0)),
            file.entries.map { it.track },
        )
    }

    @Test fun m3uRecognisesYouTubeAddresses() {
        val file = PlaylistFileImport.parse(
            "yt.m3u",
            """
            #EXTM3U
            #EXTINF:200,Artist - Song
            https://www.youtube.com/watch?v=dQw4w9WgXcQ&list=PLx
            https://youtu.be/abcDEF123_-
            https://music.youtube.com/watch?list=PLx&v=ZZZZZZZZZZ1
            https://www.youtube.com/shorts/1234567890a
            """.trimIndent(),
        )
        assertEquals(
            listOf("dQw4w9WgXcQ", "abcDEF123_-", "ZZZZZZZZZZ1", "1234567890a"),
            file.entries.map { it.youtubeId },
        )
        assertEquals("Song", file.entries[0].track.title)
        assertEquals("", file.entries[1].track.title) // no #EXTINF: the name is read from YouTube later
    }

    @Test fun m3uSkipsBrokenRowsAndKeepsGoing() {
        val file = PlaylistFileImport.parse(
            "rusak.m3u",
            """
            #EXTM3U
            #EXTINF tanpa koma sama sekali
            #EXTINF:abc,
            https://example.com/stream.mp3
            #EXTINF:100,Bagus - Lagu
            /music/bagus.mp3
            #EXTINF:120,Yatim - Tanpa Path
            """.trimIndent(),
        )
        // the stream with no title and the comma-less #EXTINF are skipped; the orphan title is still looked up
        assertEquals(2, file.skipped)
        assertEquals(listOf("Lagu", "Tanpa Path"), file.entries.map { it.track.title })
    }

    @Test fun m3uPlaylistNameAndExtinfAttributes() {
        val file = PlaylistFileImport.parse(
            "x.m3u",
            "#EXTM3U\n#PLAYLIST:Road Trip\n#EXTINF:180 tvg-logo=\"a,b.png\",A - B\n/music/b.mp3\n",
        )
        assertEquals("Road Trip", file.name)
        assertEquals(SpotifyTrack("B", "A", 180), file.entries.single().track)
    }

    @Test fun localPathMatchesSongFileOnThePhone() {
        val local = listOf(
            Song("local:1", "Kangen", "Dewa 19", 213, null),
            Song("local:2", "Dan", "Sheila On 7", 200, null),
            Song("local:3", "Evaluasi", "Hindia", 190, null),
        )
        val byTitle = PlaylistFileEntry(SpotifyTrack("Kangen", "Dewa 19", 213), localPath = "/x/whatever.mp3")
        val byFileName = PlaylistFileEntry(SpotifyTrack("Dan", "", 0), localPath = "Music/Sheila On 7 - Dan.mp3")
        val byStemOnly = PlaylistFileEntry(SpotifyTrack("Lain", "Orang", 0), localPath = "Music/Evaluasi.mp3")
        val absent = PlaylistFileEntry(SpotifyTrack("Tidak Ada", "Siapa", 0), localPath = "Music/Tidak Ada.mp3")
        assertEquals("local:1", PlaylistFileImport.localMatch(byTitle, local)?.id)
        assertEquals("local:2", PlaylistFileImport.localMatch(byFileName, local)?.id)
        assertEquals("local:3", PlaylistFileImport.localMatch(byStemOnly, local)?.id)
        assertNull(PlaylistFileImport.localMatch(absent, local))
        assertNull(PlaylistFileImport.localMatch(byTitle, emptyList()))
    }

    // ---- CSV ----

    @Test fun csvWithHeader() {
        val file = PlaylistFileImport.parse(
            "export.csv",
            "title,artist,duration\nKangen,Dewa 19,3:33\nDan,Sheila On 7,200\n",
        )
        assertEquals(
            listOf(SpotifyTrack("Kangen", "Dewa 19", 213), SpotifyTrack("Dan", "Sheila On 7", 200)),
            file.entries.map { it.track },
        )
    }

    @Test fun csvExportifyStyleHeader() {
        val file = PlaylistFileImport.parse(
            "spotify.csv",
            "Track URI,Track Name,Artist Name(s),Album Name,Duration (ms)\n" +
                "spotify:track:abc,Kangen,Dewa 19,Format Masa Depan,213000\n",
        )
        assertEquals(listOf(SpotifyTrack("Kangen", "Dewa 19", 213)), file.entries.map { it.track })
    }

    @Test fun csvWithoutHeaderSemicolonsAndTabs() {
        val semi = PlaylistFileImport.parse("a.csv", "Kangen;Dewa 19\nDan;Sheila On 7\n")
        assertEquals(listOf("Kangen", "Dan"), semi.entries.map { it.track.title })
        assertEquals("Dewa 19", semi.entries[0].track.artist)
        val tab = PlaylistFileImport.parse("a.csv", "Judul\tArtis\nKangen\tDewa 19\n")
        assertEquals(listOf(SpotifyTrack("Kangen", "Dewa 19", 0)), tab.entries.map { it.track })
        val plain = PlaylistFileImport.parse("a.csv", "Kangen,Dewa 19\n")
        assertEquals(listOf(SpotifyTrack("Kangen", "Dewa 19", 0)), plain.entries.map { it.track })
    }

    @Test fun csvQuotesAndBlankRows() {
        val file = PlaylistFileImport.parse(
            "a.csv",
            "title,artist\n\"Lagu, Dengan Koma\",\"Artis \"\"Hebat\"\"\"\n\n, Tanpa Judul\n\"Multi\nBaris\",Artis\n",
        )
        assertEquals(1, file.skipped)
        assertEquals("Lagu, Dengan Koma", file.entries[0].track.title)
        assertEquals("Artis \"Hebat\"", file.entries[0].track.artist)
        assertEquals("MultiBaris", file.entries[1].track.title.replace(" ", ""))
    }

    @Test fun csvYouTubeColumnAndBareList() {
        val file = PlaylistFileImport.parse(
            "a.csv",
            "title,artist,url\n,,https://youtu.be/dQw4w9WgXcQ\nKangen,Dewa 19,\n",
        )
        assertEquals("dQw4w9WgXcQ", file.entries[0].youtubeId)
        assertEquals("", file.entries[0].track.title)
        assertNull(file.entries[1].youtubeId)
        val bare = PlaylistFileImport.parse("daftar.csv", "Dewa 19 - Kangen\nSheila On 7 - Dan\n")
        assertEquals(
            listOf(SpotifyTrack("Kangen", "Dewa 19", 0), SpotifyTrack("Dan", "Sheila On 7", 0)),
            bare.entries.map { it.track },
        )
    }

    // ---- limits ----

    @Test fun hostileFileIsCappedNotCrashing() {
        val longField = "x".repeat(100_000)
        val csv = PlaylistFileImport.parse("jahat.csv", "title,artist\n$longField,$longField\n\"tidak pernah ditutup")
        assertTrue(csv.entries.all { it.track.title.length <= 300 && it.track.artist.length <= 300 })
        val many = PlaylistFileImport.parse("banyak.m3u", (1..5_000).joinToString("\n") { "/music/lagu$it.mp3" })
        assertEquals(PlaylistFileImport.MAX_ENTRIES, many.entries.size)
        assertTrue(many.capped)
        val junk = PlaylistFileImport.parse("sampah.csv", "\u0000\u0001\u0002,,,;;;\n\"\"\"\n")
        assertTrue(junk.entries.isEmpty())
        assertTrue(PlaylistFileImport.parse("kosong.m3u", "").entries.isEmpty())
        assertTrue(PlaylistFileImport.parse("kosong.csv", "  \n\n").entries.isEmpty())
    }

    @Test fun formatSniffedFromContentsWhenNameSaysNothing() {
        val file = PlaylistFileImport.parse("playlist.txt", "#EXTM3U\n#EXTINF:10,A - B\n/music/b.mp3\n")
        assertEquals(listOf("B"), file.entries.map { it.track.title })
    }
}
