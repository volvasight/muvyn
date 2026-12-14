package com.volvasight.muvyn.desktop

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import com.volvasight.muvyn.data.source.MusicSource
import com.volvasight.muvyn.data.source.ResolvedStream
import com.volvasight.muvyn.data.source.Song
import com.volvasight.muvyn.player.MusicPlayer
import com.volvasight.muvyn.player.PlayerUiState
import com.volvasight.muvyn.player.RepeatMode
import com.volvasight.muvyn.player.Trim
import com.volvasight.muvyn.data.db.toEntity
import com.volvasight.muvyn.desktop.bot.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import org.jetbrains.skia.EncodedImageFormat
import org.junit.Test
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import java.io.File
import androidx.compose.ui.test.*
import androidx.compose.ui.graphics.toAwtImage

/** Draws the window to a picture without a screen: PNGs land in build/snapshots for a look. */
class SnapshotTest {
    private val songs = listOf(
        Song("a", "Atap Rumah", "Rumah Timur", 190, null), Song("b", "Lampu Kota", "Nara Senja", 197, null), Song("c", "Paper Boats", "The Paper Kites Club", 204, null),
        Song("d", "Jalan Pulang", "Kala Biru", 211, null), Song("e", "Sore Ini", "Dewi Lintang", 218, null), Song("f", "Halte Terakhir", "Rumah Timur", 225, null),
    )
    private val fakeSource = object : MusicSource {
        override suspend fun search(query: String) = songs
        override suspend fun resolve(song: Song, low: Boolean) = ResolvedStream("", "", 0, 0)
        override suspend fun related(song: Song) = emptyList<Song>()
        override suspend fun searchPages(query: String, type: com.volvasight.muvyn.data.source.SearchType) = listOf("Lagu Rindu", "Senja di Kota", "Hujan Bulan Juni", "Pulang", "Rumah Kaca").mapIndexed { i, n ->
            com.volvasight.muvyn.data.source.PageLink(type, "https://example.org/$i", n, if (type == com.volvasight.muvyn.data.source.SearchType.ARTISTS) "" else "Kala Biru", null)
        }
        override suspend fun page(link: com.volvasight.muvyn.data.source.PageLink) = com.volvasight.muvyn.data.source.PageContent(link.name, "Kala Biru", "Album", null, songs)
        override suspend fun playableSongs(link: com.volvasight.muvyn.data.source.PageLink) = 6
    }
    private val fakePlayer = object : MusicPlayer {
        override val state = MutableStateFlow(PlayerUiState(current = songs[3], isPlaying = true, wantsPlay = true, durationMs = 211_000, queue = songs, currentIndex = 3, repeatMode = RepeatMode.ALL))
        override val position = MutableStateFlow(84_000L)
        override fun playList(songs: List<Song>, startIndex: Int, from: String?) = Unit
        override fun toggle() = Unit; override fun pause() = Unit; override fun next() = Unit; override fun previous() = Unit
        override fun seekTo(ms: Long) = Unit; override fun cycleShuffle() = Unit; override fun remove(index: Int, id: String) = Unit
        override fun insert(index: Int, song: Song, upcoming: List<Int>?) = Unit; override fun move(from: Int, to: Int) = Unit
        override fun cycleRepeat() = Unit; override fun skipTo(index: Int) = Unit
        override fun setTrim(id: String, trim: Trim?, skip: Boolean) = Unit; override fun listen(atMs: Long, forMs: Long?) = Unit
    }

    private var githubDown = false
    private val RELEASES_JSON = """[
        {"tag_name":"desktop-v0.8.0","published_at":"2026-11-14T09:12:00Z","body":"## What's new\n- **Update** installs the new version inside the app\n- Copy to Music folder follows the folder chosen in Settings"},
        {"tag_name":"v0.16.1","published_at":"2026-11-13T09:12:00Z","body":"phone only"},
        {"tag_name":"desktop-v0.7.0","published_at":"2026-11-11T09:12:00Z","body":"- Desktop and phone share one code base\n- New headline on the website"},
        {"tag_name":"desktop-v0.6.0","published_at":"2026-11-03T09:12:00Z","body":"Fixes for lyrics that ran out of step"}]"""

    private fun library(seed: Boolean = true): Library {
        val db = androidx.room.Room.inMemoryDatabaseBuilder<com.volvasight.muvyn.data.db.AppDatabase>(factory = { com.volvasight.muvyn.data.db.AppDatabase_Impl() })
            .setDriver(androidx.sqlite.driver.bundled.BundledSQLiteDriver()).setQueryCoroutineContext(kotlinx.coroutines.Dispatchers.IO).build()
        val client = okhttp3.OkHttpClient.Builder().addInterceptor { chain ->
            if (githubDown) throw java.io.IOException("offline")
            okhttp3.Response.Builder().request(chain.request()).protocol(okhttp3.Protocol.HTTP_1_1).code(200).message("OK").body(RELEASES_JSON.toResponseBody("application/json".toMediaType())).build()
        }.build()
        val dir = java.nio.file.Files.createTempDirectory("muvyn-snap").toFile()
        if (githubDown) dir.resolve("change_log.json").writeText("""[{"v":"0.7.0","d":"2026-11-11T09:12:00Z","n":"• Desktop and phone share one code base"},{"v":"0.6.0","d":"2026-11-03T09:12:00Z","n":"Fixes for lyrics that ran out of step"}]""")
        listOf("songs/a.m4a" to 1_700_000, "songs/c.m4a" to 900_000, "songs/a.jpg" to 120_000, "replay/x.m4a" to 650_000, "music.db" to 90_000).forEach { (n, b) ->
            dir.resolve(n).also { it.parentFile.mkdirs() }.writeBytes(ByteArray(b))
        }
        val lib = Library(db, com.volvasight.muvyn.data.MemoryPrefs(), com.volvasight.muvyn.data.MemoryPrefs(), com.volvasight.muvyn.data.MemoryPrefs(), dir, client,
            com.volvasight.muvyn.data.StreamResolver(fakeSource))
        if (seed) kotlinx.coroutines.runBlocking {
            songs.forEach { db.songs().upsert(it.toEntity()) }
            db.songs().markSaved("a", "/x/a", null, 1); db.songs().markSaved("c", "/x/c", null, 2); db.songs().markSaved("e", "/x/e", null, 3)
            songs.forEachIndexed { i, s -> db.history().record(s.id, 100L + i) }
            val road = db.playlists().create("Road trip 2019"); songs.forEach { db.playlists().addSong(road, it.id) }
            val rain = db.playlists().create("Hujan"); songs.take(3).forEach { db.playlists().addSong(rain, it.id) }
            db.playlists().create("Fokus").also { songs.takeLast(2).forEach { s -> db.playlists().addSong(it, s.id) } }
            // three weeks of evenings and a few mornings, so Your rotation has something to draw
            val now = System.currentTimeMillis(); val day = 86_400_000L
            for (d in 0 until 21) for (k in 0 until (d * 7 % 5)) {
                val at = now - d * day - (k * 37 % 11) * 3_600_000L
                db.listens().insert(com.volvasight.muvyn.data.db.ListenEntity(at, songs[(d + k) % songs.size].id, 120 + (d * 13 + k * 29) % 180))
            }
        }
        return lib
    }

    private fun shoot(name: String, route: Route, library: Library = library(), height: Int = 800, width: Int = 1280,
        lyrics: com.volvasight.muvyn.data.Lyrics? = null, query: String? = null, scroll: Float = 0f, keys: List<java.awt.event.KeyEvent> = emptyList(), clicks: List<androidx.compose.ui.geometry.Offset> = emptyList(), setup: (Services) -> Unit = {}) {
        val services = Services(kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO), fakeSource, library, fakePlayer, setVolume = {}, lyrics = { lyrics })
        setup(services)
        val scene = ImageComposeScene(width, height, Density(1f)) { MuvynTheme { App(services, startOn = route, initialQuery = query ?: if (route == Route.Search) "kala biru" else "") } }
        var t = 0L
        repeat(40) { scene.render(t); t += 50_000_000; Thread.sleep(25) }
        // clicks, then keys, as a person would
        clicks.forEach { at ->
            scene.sendPointerEvent(androidx.compose.ui.input.pointer.PointerEventType.Press, at)
            scene.sendPointerEvent(androidx.compose.ui.input.pointer.PointerEventType.Release, at)
            repeat(6) { scene.render(t); t += 50_000_000; Thread.sleep(25) }
        }
        keys.forEach { scene.sendKeyEvent(androidx.compose.ui.input.key.KeyEvent(it)); repeat(4) { scene.render(t); t += 50_000_000; Thread.sleep(25) } }
        if (keys.isNotEmpty() || clicks.isNotEmpty()) repeat(20) { scene.render(t); t += 50_000_000; Thread.sleep(25) }
        // a mouse wheel turn over the page's middle, [scroll] notches down
        if (scroll != 0f) {
            scene.sendPointerEvent(androidx.compose.ui.input.pointer.PointerEventType.Scroll, androidx.compose.ui.geometry.Offset(width * .3f, height * .5f), scrollDelta = androidx.compose.ui.geometry.Offset(0f, scroll))
            repeat(20) { scene.render(t); t += 50_000_000; Thread.sleep(25) }
        }
        val png = scene.render(t).encodeToData(EncodedImageFormat.PNG)!!.bytes
        File("build/snapshots").apply { mkdirs() }.resolve("$name.png").writeBytes(png)
        scene.close()
    }

    /** The window driven by keys and clicks the way the tests drive it, then saved as [name]. */
    @OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
    private fun keyShot(name: String, route: Route, lib: Library = library(), act: androidx.compose.ui.test.ComposeUiTest.() -> Unit) = androidx.compose.ui.test.runDesktopComposeUiTest(1280, 800) {
        val services = Services(kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO), fakeSource, lib, fakePlayer, setVolume = {})
        setContent { MuvynTheme { App(services, startOn = route) } }
        mainClock.advanceTimeBy(2_000); waitForIdle()
        act()
        mainClock.advanceTimeBy(1_000); waitForIdle()
        val img = onAllNodes(isRoot()).onFirst().captureToImage().toAwtImage()
        File("build/snapshots").apply { mkdirs() }.resolve("$name.png").let { javax.imageio.ImageIO.write(img, "png", it) }
    }

    /** The shortcut list in both themes, focus rings after Tab, and the Space tip after a click on play. */
    @OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
    @Test fun keyboard() {
        val open: androidx.compose.ui.test.ComposeUiTest.() -> Unit = { onNodeWithTag("app").performKeyInput { withKeyDown(androidx.compose.ui.input.key.Key.ShiftLeft) { pressKey(androidx.compose.ui.input.key.Key.Slash) } } }
        keyShot("keys-list", Route.Home, act = open)
        try { keyShot("keys-list-light", Route.Home, library().also { it.settings.setTheme(com.volvasight.muvyn.data.ThemeMode.LIGHT) }, open) } finally { Palette.dark = true }
        fun tabs(n: Int): androidx.compose.ui.test.ComposeUiTest.() -> Unit = { repeat(n) { onNodeWithTag("app").performKeyInput { pressKey(androidx.compose.ui.input.key.Key.Tab) }; waitForIdle() } }
        keyShot("focus-ring-tab", Route.Home, act = tabs(1))
        keyShot("focus-ring-pills", Route.Home, act = tabs(9))
        keyShot("focus-ring-library", Route.Library(), act = tabs(12))
        keyShot("space-tip", Route.Home) { onNode(hasAnyAncestor(hasTestTag("player-bar")) and hasContentDescription("Pause"), useUnmergedTree = true).performClick() }
    }

    @Test fun homeAndRotation() {
        shoot("home", Route.Home)
        shoot("rotation", Route.Rotation)
    }

    /** The layout at the sizes the mockup was checked at: a wide screen, a narrow window, Library, and the side panel hidden. */
    @Test fun layout() {
        val lib = library()
        shoot("home-1920", Route.Home, lib, height = 1080, width = 1920)
        shoot("home-narrow", Route.Home, lib, height = 700, width = 850)
        shoot("library", Route.Library(), lib)
        shoot("search", Route.Search, lib, query = "")
        shoot("home-panel-hidden", Route.Home, lib) { it.library.prefs.edit().putBoolean(SIDE_PANEL_KEY, false).apply() }
        // the narrow Home scrolled until the rotation card's links sit just above the player bar
        shoot("home-narrow-scrolled", Route.Home, lib, height = 700, width = 850, scroll = 4f)
        shoot("panel-lyrics", Route.Home, library(), lyrics = com.volvasight.muvyn.data.Lyrics.Timed(listOf(
            com.volvasight.muvyn.data.LyricLine(0, "Lampu jalan mulai menyala"), com.volvasight.muvyn.data.LyricLine(60_000, "Kupegang tiket yang sama"),
            com.volvasight.muvyn.data.LyricLine(80_000, "Jalan pulang tak pernah jauh"), com.volvasight.muvyn.data.LyricLine(100_000, "Selama kau di ujungnya"))))
    }

    @Test fun artistsAndLyrics() {
        val lib = library()
        shoot("home-no-artists", Route.Home, lib, height = 1500)
        lib.settings.setArtists(listOf("Kala Biru", "Rumah Timur", "Nara Senja", "Dewi Lintang").map { com.volvasight.muvyn.data.PickedArtist(it, "https://example.org/$it", null) })
        shoot("home-artists", Route.Home, lib, height = 1500)
        shoot("artists-page", Route.Artists, lib, height = 1300)
        lib.settings.setLyricsSource(com.volvasight.muvyn.data.Lyrics.PORTATO, false)
        lib.recentSearches.add("kala biru")
        lib.prefs.edit().putString("desktop_settings_group", "Lyrics").apply()
        shoot("settings-lyrics", Route.Settings, lib, height = 2300)
    }

    @Test fun qualityLabel() {
        val before = fakePlayer.state.value
        for ((n, q) in listOf("hires" to "Hi-Res Lossless", "opus" to "Opus 160 kbps")) {
            fakePlayer.state.value = before.copy(quality = q)
            shoot("quality-$n", Route.Home, height = 800)
            val services = Services(kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO), fakeSource, library(), fakePlayer, setVolume = {})
            val scene = ImageComposeScene(1280, 800, Density(1f)) { MuvynTheme { App(services, startNowPlaying = true) } }
            var t = 0L
            repeat(40) { scene.render(t); t += 50_000_000; Thread.sleep(25) }
            File("build/snapshots").resolve("quality-np-$n.png").writeBytes(scene.render(t).encodeToData(EncodedImageFormat.PNG)!!.bytes)
            scene.close()
        }
        fakePlayer.state.value = before
    }

    @Test fun smallFour() {
        val lib = library()
        kotlinx.coroutines.runBlocking { songs.forEachIndexed { i, s -> repeat(6 - i) { lib.db.plays().count(s.id, 1000L + it) } } }
        lib.settings.setAccent("CUSTOM", 0xFF8A5CF5.toInt())
        val before = fakePlayer.state.value
        fakePlayer.state.value = before.copy(trim = com.volvasight.muvyn.player.Trim(10_000, 200_000))
        shoot("small-home", Route.Home, lib, height = 1900)
        shoot("small-settings", Route.Settings, lib, height = 2500)
        fakePlayer.state.value = before
    }

    @Test fun muvynwrapped() {
        val lib = library()
        shoot("rotation-tall", Route.Rotation, lib, height = 1300)
        shoot("muvynwrapped", Route.MuvynWrapped, lib)
        shoot("rotation-wide", Route.Rotation, lib, height = 1040, width = 1920)
        shoot("home-wide", Route.Home, lib, height = 1040, width = 1920)
        kotlinx.coroutines.runBlocking {
            val state = muvynWrappedState(lib.db.listens().observeAll().first(), emptyList(), null, "Ali")
            // every page the story shows, still, as Download saves it
            state.cards.forEach { id ->
                val png = storyPicture(state, id, emptyMap(), androidx.compose.ui.geometry.Size(1280f, 800f), Look(dark = true, black = false), 1f)
                File("build/snapshots").resolve("muvynwrapped-${id.name.lowercase()}.png").writeBytes(png)
            }
        }
    }

    @Test fun musicFolder() {
        val lib = library()
        val dir = MusicFolderTest.makeSongs()
        kotlinx.coroutines.runBlocking { lib.musicFolder.choose(dir); lib.musicFolder.refresh() }
        savedFilter = com.volvasight.muvyn.ui.saved.SavedFilter.Phone
        shoot("search-folder", Route.Search, lib)
        shoot("saved-folder", Route.Library(), lib)
        savedFilter = com.volvasight.muvyn.ui.saved.SavedFilter.All
        shoot("saved-all", Route.Library(), lib)
        kotlinx.coroutines.runBlocking { lib.musicFolder.choose(File(dir, "a very long folder name that goes on/and another one inside it/nothing")); lib.musicFolder.refresh() }
        savedFilter = com.volvasight.muvyn.ui.saved.SavedFilter.Phone
        shoot("saved-folder-empty", Route.Library(), lib)
        lib.prefs.edit().putString("desktop_settings_group", "Music").apply()
        shoot("settings-folder", Route.Settings, lib, height = 1400)
        savedFilter = com.volvasight.muvyn.ui.saved.SavedFilter.All
    }

    @Test fun share() {
        val lib = library()
        val song = ShareTarget.of(songs[3])
        val words = com.volvasight.muvyn.data.Lyrics.Plain(listOf("Hujan turun di atas atap", "Kita diam, tak ada yang bicara, hanya suara hujan di jendela", "Kopi dingin di meja depan"))
        shoot("share-dialog", Route.Home, lib) { it.sharing = song }
        shoot("share-picture", Route.Picture(song), lib, lyrics = words)
        val list = ShareTarget.of("Road trip 2019", songs)
        shoot("share-playlist", Route.Library(LibraryView.Playlists), lib) { it.sharing = list }
        val ink = cardInk(CardBackground.COVER, null, Palette.accentChoice.dark)
        kotlinx.coroutines.runBlocking {
            File("build/snapshots/share-story.png").writeBytes(picturePng(song, words.lines[1], true, ink))
            File("build/snapshots/share-square.png").writeBytes(picturePng(song, words.lines[0], false, cardInk(CardBackground.ACCENT, null, Palette.accentChoice.dark)))
            File("build/snapshots/share-list.png").writeBytes(picturePng(list, null, false, cardInk(CardBackground.BLACK, null, Palette.accentChoice.dark)))
        }
    }

    /** Every Settings group, then the narrow list, a group opened in a narrow window, the light theme, and the change log with GitHub unreachable. */
    @Test fun settingsGroups() {
        val lib = library()
        lib.settings.setSpatialOn(true); lib.settings.setSkipSilence(true)
        listOf("Sound", "Look", "Music", "Lyrics", "Storage", "History", "About", "Changes").forEach { g ->
            lib.prefs.edit().putString("desktop_settings_group", g).apply()
            shoot("settings-g-${g.lowercase()}", Route.Settings, lib, height = if (g == "Sound") 2000 else 900)
        }
        lib.prefs.edit().putString("desktop_settings_group", "Look").apply()
        shoot("settings-narrow", Route.Settings, lib, width = 640, height = 800)
        lib.prefs.edit().putString("desktop_settings_group", "Storage").apply()
        lib.settings.setTheme(com.volvasight.muvyn.data.ThemeMode.LIGHT)
        shoot("settings-g-storage-light", Route.Settings, lib, height = 1000)
        lib.settings.setTheme(com.volvasight.muvyn.data.ThemeMode.DARK)
        githubDown = true
        val offline = library()
        offline.prefs.edit().putString("desktop_settings_group", "Changes").apply()
        shoot("settings-g-changes-offline", Route.Settings, offline, height = 900)
        githubDown = false
    }

    @Test fun settingsLightAndDark() {
        val lib = library()
        shoot("settings", Route.Settings, lib)
        lib.settings.setTheme(com.volvasight.muvyn.data.ThemeMode.LIGHT); lib.settings.setAccent("BLUE", 0)
        shoot("settings-light", Route.Settings, lib)
        shoot("home-light", Route.Home, lib)
        Palette.dark = true; Palette.accentChoice = AccentChoice.EMBER
    }

    @Test fun nowPlaying() {
        val lines = listOf(
            com.volvasight.muvyn.data.LyricLine(0, "Hujan turun di atas atap"), com.volvasight.muvyn.data.LyricLine(20_000, "Kita diam, tak ada yang bicara"),
            com.volvasight.muvyn.data.LyricLine(40_000, "Kopi dingin di meja depan", listOf(
                com.volvasight.muvyn.data.LyricWord(40_000, 41_000, "Kopi "), com.volvasight.muvyn.data.LyricWord(41_000, 42_000, "dingin "),
                com.volvasight.muvyn.data.LyricWord(88_000, 89_000, "di "), com.volvasight.muvyn.data.LyricWord(89_000, 90_000, "meja "), com.volvasight.muvyn.data.LyricWord(90_000, 91_000, "depan"))),
            com.volvasight.muvyn.data.LyricLine(100_000, "Pagi ini terasa lain"), com.volvasight.muvyn.data.LyricLine(120_000, "Lampu jalan belum padam"),
        )
        val services = Services(kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO), fakeSource, library(), fakePlayer, setVolume = {}, lyrics = { com.volvasight.muvyn.data.Lyrics.Timed(lines) })
        // a cover from disk, so the record and the blurred picture behind show
        val before = fakePlayer.state.value
        val art = File("src/main/resources/banner/evening.jpg").absolutePath
        fakePlayer.state.value = before.copy(current = before.current!!.copy(thumbnailUrl = "file://$art"), from = "Road trip 2019")
        for ((name, w, h) in listOf(Triple("nowplaying", 1280, 800), Triple("nowplaying-wide", 1920, 1040), Triple("fulllyrics", 1280, 800))) {
            startFullLyrics = name == "fulllyrics"
            val scene = ImageComposeScene(w, h, Density(1f)) { MuvynTheme { App(services, startNowPlaying = true) } }
            var t = 0L
            repeat(60) { scene.render(t); t += 50_000_000; Thread.sleep(25) }
            File("build/snapshots").apply { mkdirs() }.resolve("$name.png").writeBytes(scene.render(t).encodeToData(EncodedImageFormat.PNG)!!.bytes)
            scene.close()
        }
        startFullLyrics = false
        fakePlayer.state.value = before
    }

    @Test fun firstLaunchAndImport() {
        val fresh = Services(kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO), fakeSource, library(seed = false), fakePlayer, setVolume = {})
        fun draw(name: String, services: Services, route: Route = Route.Home, before: () -> Unit = {}) {
            val scene = ImageComposeScene(1280, 800, Density(1f)) { MuvynTheme { App(services, startOn = route) } }
            before()
            var t = 0L
            repeat(40) { scene.render(t); t += 50_000_000; Thread.sleep(25) }
            File("build/snapshots").apply { mkdirs() }.resolve("$name.png").writeBytes(scene.render(t).encodeToData(EncodedImageFormat.PNG)!!.bytes)
            scene.close()
        }
        draw("firstlaunch", fresh)
        val full = Services(kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO), fakeSource, library(), fakePlayer, setVolume = {})
        draw("import", full, Route.Library(LibraryView.Playlists)) { full.importer.open() }
    }

    /** Draws the logo as a 512 pixel picture for the AppImage; it lands in packaging/ when this test runs. */
    @Test fun logoPicture() {
        val scene = ImageComposeScene(512, 512, Density(1f)) {
            androidx.compose.foundation.Image(androidx.compose.ui.graphics.vector.rememberVectorPainter(Logo.image), null, androidx.compose.ui.Modifier.fillMaxSize())
        }
        val png = scene.render(0).encodeToData(EncodedImageFormat.PNG)!!.bytes
        File("packaging").apply { mkdirs() }.resolve("muvyn.png").writeBytes(png)
        scene.close()
    }

    @Test fun pages() {
        val lib = library()
        kotlinx.coroutines.runBlocking {
            val evening = java.time.LocalDate.now().atTime(20, 0).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
            for (k in 0 until 10) {
                val s = Song("m$k", "Evening song $k", "Rumah Timur", 200, null)
                lib.db.songs().upsert(s.toEntity())
                repeat(2) { d -> lib.db.listens().insert(com.volvasight.muvyn.data.db.ListenEntity(evening - d * 86_400_000L - k * 60_000L, s.id, 150)) }
            }
        }
        shoot("search", Route.Search, lib)
        shoot("home", Route.Home, lib)
        shoot("saved", Route.Library(), lib)
        shoot("playlists", Route.Library(LibraryView.Playlists), lib)
        shoot("playlist", Route.Playlist(1), lib)
        // the header's More, open: Share, Mix up your order, Edit, Delete
        shoot("playlist-more", Route.Playlist(1), lib, clicks = listOf(androidx.compose.ui.geometry.Offset(724f, 305f)))
        // 0.4: what Search finds besides songs, the empty Search with recent searches and moods, a page, a mood
        lib.recentSearches.add("kala biru"); lib.recentSearches.add("hindia")
        shoot("search-empty", Route.Search, lib, query = "")
        searchType = com.volvasight.muvyn.data.source.SearchType.ALBUMS
        shoot("search-albums", Route.Search, lib)
        searchType = com.volvasight.muvyn.data.source.SearchType.SONGS
        val link = com.volvasight.muvyn.data.source.PageLink(com.volvasight.muvyn.data.source.SearchType.ALBUMS, "https://example.org/a", "Lagu Rindu", "Kala Biru", null)
        shoot("page-album", Route.Found(link), lib)
        shoot("mood", Route.MoodList(MOODS[0]), lib)
        shoot("home-tall", Route.Home, lib, height = 1500)
        shoot("playlist-order", Route.Playlist(1), lib)
        lib.updates.available.value = DesktopRelease("0.3.0", "https://example.org")
        lib.prefs.edit().putString("desktop_settings_group", "About").apply()
        shoot("update", Route.Settings, lib, height = 1400)
    }

    /** With MUVYN_BACKUP set: restores a real backup and draws the pages with it, covers included. Pictures stay in build/. */
    @Test fun pagesWithARealBackup() {
        val path = System.getenv("MUVYN_BACKUP") ?: return
        Covers.client = okhttp3.OkHttpClient()
        val db = androidx.room.Room.inMemoryDatabaseBuilder<com.volvasight.muvyn.data.db.AppDatabase>(factory = { com.volvasight.muvyn.data.db.AppDatabase_Impl() })
            .setDriver(androidx.sqlite.driver.bundled.BundledSQLiteDriver()).setQueryCoroutineContext(kotlinx.coroutines.Dispatchers.IO).build()
        val dir = java.nio.file.Files.createTempDirectory("muvyn-real").toFile()
        val lib = Library(db, com.volvasight.muvyn.data.MemoryPrefs(), com.volvasight.muvyn.data.MemoryPrefs(), com.volvasight.muvyn.data.MemoryPrefs(), dir, okhttp3.OkHttpClient(), com.volvasight.muvyn.data.StreamResolver(fakeSource))
        kotlinx.coroutines.runBlocking { lib.backups.restore(com.volvasight.muvyn.data.readBackup(File(path).inputStream())) }
        for ((name, route) in listOf("real-home" to Route.Home, "real-playlists" to Route.Library(LibraryView.Playlists), "real-playlist" to Route.Playlist(1), "real-saved" to Route.Library())) {
            val services = Services(kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO), fakeSource, lib, fakePlayer, setVolume = {})
            val scene = ImageComposeScene(1280, 800, Density(1f)) { MuvynTheme { App(services, startOn = route) } }
            var t = 0L
            repeat(120) { scene.render(t); t += 50_000_000; Thread.sleep(40) }
            File("build/snapshots").apply { mkdirs() }.resolve("$name.png").writeBytes(scene.render(t).encodeToData(EncodedImageFormat.PNG)!!.bytes)
            scene.close()
        }
    }

    /** Settings, Discord: the bot with the bot in a voice channel, and the same with no token yet. */
    @Test fun discordBot() {
        val lib = library()
        lib.prefs.edit().putString("desktop_settings_group", "Discord").apply()
        lib.setDiscordBot(true)
        val tokens = com.volvasight.muvyn.desktop.bot.BotTokenStore(File.createTempFile("bot", ".token").also { it.delete() })
        fun bot(s: Services) = com.volvasight.muvyn.desktop.bot.DiscordBot(tokens, com.volvasight.muvyn.desktop.bot.BotCommands(fakePlayer, { emptyList() }, { emptyList() }, { null }), {}, s.scope,
            com.volvasight.muvyn.desktop.bot.BotRulesStore(File.createTempFile("rules", ".json").also { it.delete() }),
            connect = { _, _ -> object : com.volvasight.muvyn.desktop.bot.BotConnection { override val name = "MUVYN Test"; override fun close() {} } })
        shoot("settings-discord-empty", Route.Settings, lib, height = 1000) { it.discordBot = bot(it) }
        tokens.write("MTU3NjI3NzIzNjk3MTk5OTM0Mw.Gx.y")
        shoot("settings-discord", Route.Settings, lib, height = 1000) { s ->
            val b = bot(s)
            b.start()
            kotlinx.coroutines.runBlocking { kotlinx.coroutines.withTimeout(5_000) { b.status.first { it is com.volvasight.muvyn.desktop.bot.BotStatus.Online } } }
            b.joined(com.volvasight.muvyn.desktop.bot.BotPlace("srv", "MUVYN Kitchen", "jam", "Jamming"), com.volvasight.muvyn.desktop.bot.PcmMixer(), 3)
            s.discordBot = b
        }
        // Now playing: where the sound goes, and the volume handed to Discord
        val services = Services(kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO), fakeSource, lib, fakePlayer, setVolume = {})
        services.discordBot = bot(services).also { b ->
            b.start(); kotlinx.coroutines.runBlocking { kotlinx.coroutines.withTimeout(5_000) { b.status.first { it is com.volvasight.muvyn.desktop.bot.BotStatus.Online } } }
            b.joined(com.volvasight.muvyn.desktop.bot.BotPlace("srv", "MUVYN Kitchen", "jam", "Jamming"), com.volvasight.muvyn.desktop.bot.PcmMixer(), 3)
        }
        val scene = ImageComposeScene(1280, 800, Density(1f)) { MuvynTheme { App(services, startNowPlaying = true) } }
        var t = 0L
        repeat(60) { scene.render(t); t += 50_000_000; Thread.sleep(25) }
        File("build/snapshots").apply { mkdirs() }.resolve("nowplaying-discord.png").writeBytes(scene.render(t).encodeToData(EncodedImageFormat.PNG)!!.bytes)
        scene.close()
    }

    /** The Music bot page: off, one server, in voice, two servers, without the members intent, and with no token. */
    @Test fun musicBotPage() {
        val kitchen = BotServer("srv", "MUVYN Kitchen", listOf(Named("music", "music"), Named("general", "general")),
            listOf(Named("jam", "Ali's Channel"), Named("lobby", "Lobby")), listOf(Named("dj", "DJ"), Named("mods", "Mods")))
        val kos = BotServer("two", "Kos Bareng", listOf(Named("chat", "chat")), listOf(Named("ruang", "Ruang Musik")), listOf(Named("tamu", "Tamu")))
        fun bot(s: Services, servers: List<BotServer>, intent: Boolean = true, token: Boolean = true): DiscordBot {
            val dir = java.nio.file.Files.createTempDirectory("muvyn-bot").toFile()
            val tokens = BotTokenStore(File(dir, "discord-bot.token")).also { if (token) it.write("MTU3NjI3NzIzNjk3MTk5OTM0Mw.Gx.y") }
            val rules = BotRulesStore(File(dir, "discord-bot-rules.json"))
            // a role deleted on the server stays listed, greyed
            rules.set("srv", ServerRules(listOf(Named("dj", "DJ"), Named("old", "Old DJs")), listOf(Named("u-rina", "Rina")), listOf(Named("jam", "Ali's Channel"), Named("lobby", "Lobby"), Named("music", "music"))))
            return DiscordBot(tokens, BotCommands(fakePlayer, { emptyList() }, { emptyList() }, { null }), {}, s.scope, rules, connect = { _, _ ->
                object : BotConnection {
                    override val name = "MUVYN Test"
                    override val owners = setOf("me")
                    override val membersIntent = intent
                    override fun servers() = servers
                    override fun listeners() = listOf(BotMember("me", "Ali", null), BotMember("u-rina", "Rina", null), BotMember("u-dimas", "Dimas", null))
                    override fun join(serverId: String, channelId: String) = BotPlace(serverId, "MUVYN Kitchen", channelId, "Ali's Channel")
                    override fun close() {}
                }
            })
        }
        fun DiscordBot.online() = also { b ->
            b.start()
            kotlinx.coroutines.runBlocking { kotlinx.coroutines.withTimeout(5_000) { b.status.first { it is BotStatus.Online }; b.servers.first { it.isNotEmpty() } } }
        }
        val on = library().also { it.setDiscordBot(true) }
        shoot("music-bot-off", Route.MusicBot, library(), height = 1300) { it.discordBot = bot(it, listOf(kitchen)) }
        shoot("music-bot", Route.MusicBot, on, height = 1500) { it.discordBot = bot(it, listOf(kitchen)).online() }
        shoot("music-bot-in-voice", Route.MusicBot, on, height = 1700) { it.discordBot = bot(it, listOf(kitchen)).online().also { b -> b.joinQuietly("srv", "jam") } }
        shoot("music-bot-wide", Route.MusicBot, on, height = 1080, width = 1920) { it.discordBot = bot(it, listOf(kitchen)).online().also { b -> b.joinQuietly("srv", "jam") } }
        shoot("music-bot-two-servers", Route.MusicBot, on, height = 1700) { it.discordBot = bot(it, listOf(kitchen, kos)).online().also { b -> b.joinQuietly("srv", "jam") } }
        shoot("music-bot-no-intent", Route.MusicBot, on, height = 1500) { it.discordBot = bot(it, listOf(kitchen), intent = false).online() }
        shoot("music-bot-no-token", Route.MusicBot, library(), height = 1000) { it.discordBot = bot(it, listOf(kitchen), token = false) }
    }
}
