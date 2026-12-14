package com.volvasight.muvyn.desktop

import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.volvasight.muvyn.data.Backups
import com.volvasight.muvyn.data.DownloadRepository
import com.volvasight.muvyn.data.HistoryRecorder
import com.volvasight.muvyn.data.ListenLog
import com.volvasight.muvyn.data.PlaylistOrders
import com.volvasight.muvyn.data.Prefs
import com.volvasight.muvyn.data.RestoreQueue
import com.volvasight.muvyn.data.Settings
import com.volvasight.muvyn.data.StreamResolver
import com.volvasight.muvyn.data.db.AppDatabase
import com.volvasight.muvyn.data.db.AppDatabase_Impl
import com.volvasight.muvyn.data.source.isLocal
import com.volvasight.muvyn.player.Trims
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.io.File

const val HOME_PICTURE_KEY = "desktop_home_picture"
const val KEEP_IN_TRAY_KEY = "desktop_keep_in_tray"
const val DISCORD_KEY = "desktop_discord_presence"
const val DISCORD_BOT_KEY = "desktop_discord_bot"
const val APP_VERSION = "desktop-1.8.0"
/** The same version as gradle/libs.versions.toml, for the About line. */
const val NEWPIPE_VERSION = "v0.26.5"

/** A [com.volvasight.muvyn.data.BulkSave] that waits for a song's save to end through [stateOf]. */
fun bulkSaveOf(
    scope: kotlinx.coroutines.CoroutineScope, save: suspend (com.volvasight.muvyn.data.source.Song, Boolean) -> Unit,
    stateOf: (String) -> kotlinx.coroutines.flow.Flow<com.volvasight.muvyn.data.DownloadState>, exporter: suspend (com.volvasight.muvyn.data.source.Song) -> String?,
) = com.volvasight.muvyn.data.BulkSave(scope, save, { id -> stateOf(id).first { it !is com.volvasight.muvyn.data.DownloadState.Waiting && it !is com.volvasight.muvyn.data.DownloadState.Downloading } }, exporter)

/** Everything the desktop app keeps: the database, the settings, the saved songs and the backup tools. */
class Library(
    val db: AppDatabase, val prefs: Prefs, trimPrefs: Prefs, restorePrefs: Prefs, val dir: File, val client: OkHttpClient, resolver: StreamResolver,
) {
    val settings = Settings(prefs)
    /** Reduce motion, from Settings, Look. */
    val reduceMotion = kotlinx.coroutines.flow.MutableStateFlow(prefs.getBoolean(REDUCE_MOTION_KEY, false))
    fun setReduceMotion(on: Boolean) { reduceMotion.value = on; prefs.edit().putBoolean(REDUCE_MOTION_KEY, on).apply() }
    /** Where saved songs are kept: a folder named songs inside the app's data folder. */
    val saveFolder = File(dir, "songs")
    val orders = PlaylistOrders(prefs)
    /** Live radio: the open station list, and the stations starred (kept in the settings, so a backup carries them). */
    val radio = com.volvasight.muvyn.data.source.RadioBrowser(client)
    val radioFavourites = com.volvasight.muvyn.data.RadioFavourites(prefs)
    val trims = Trims(trimPrefs)
    val smartTrims = com.volvasight.muvyn.player.SmartTrims(FilePrefs(File(dir, "smart_trims.json")), client)
    val downloads = DownloadRepository(dir, client, resolver, db.songs(), lowQuality = { settings.saveLow.value })
    /** Copies a saved song into the Music folder; the copy's path, or null when it couldn't. */
    suspend fun exportSaved(song: com.volvasight.muvyn.data.source.Song): String? = withContext(Dispatchers.IO) {
        val row = db.songs().get(song.id)
        val file = row?.filePath?.let { File(it) } ?: return@withContext null
        exportToMusic(musicFolder.folder.value, file, song.title, song.artist, row.thumbPath?.let { File(it) })?.path
            // On this computer is read at start and when Saved opens: read it again now so the copy shows without leaving the page
            ?.also { musicFolder.refresh() }
    }
    /** Saves (and copies) many songs at once; see [com.volvasight.muvyn.desktop.saveMany]. */
    val bulkSave = bulkSaveOf(
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.IO),
        { s, normal -> downloads.save(s, normal, quiet = true) }, // the batch sends one message for all its failures
        downloads::state, ::exportSaved,
    )
    val lyrics = com.volvasight.muvyn.data.LyricsSource(client, findSongs = { com.volvasight.muvyn.data.source.NewPipeSource().search(it) }) { settings.lyricsOff.value }
    val history = HistoryRecorder(db.history(), db.songs())
    val listenLog = ListenLog(db.listens())
    val restoreQueue = RestoreQueue(restorePrefs, db.songs(), downloads::save, metered = { false })
    val updates = Updates(client, prefs)
    val changeLog = ChangeLog(client, File(dir, "change_log.json"))
    /** The last ten searches, kept under the phone's key so a backup carries them both ways. */
    val recentSearches = com.volvasight.muvyn.data.RecentSearches(prefs.getString("recent_searches", "").orEmpty().split('\n').filter { it.isNotEmpty() }) {
        prefs.edit().putString("recent_searches", it.joinToString("\n")).apply()
    }
    /** The pictures chosen as playlist covers; a backup carries them. */
    val playlistCovers = PlaylistCovers(File(dir, "playlist_covers"))
    val backups = Backups(db.backup(), prefs, trimPrefs, restoreQueue, APP_VERSION, covers = playlistCovers.dir)

    /** The music folder's songs, shown under Saved, On this computer. */
    val musicFolder = MusicFolder(File(dir, "music_folder.json"), prefs, settings.hideNonMusic)

    /** A picture of your own for Home's banner, instead of the one for the time of day; a desktop-only setting. */
    val homePicture = kotlinx.coroutines.flow.MutableStateFlow(prefs.getString(HOME_PICTURE_KEY, null)?.takeIf { File(it).isFile })
    fun setHomePicture(path: String?) {
        prefs.edit().apply { if (path == null) remove(HOME_PICTURE_KEY) else putString(HOME_PICTURE_KEY, path) }.apply()
        homePicture.value = path
    }

    /** Closing the window hides it and the music goes on, with an icon in the tray. Off by default; a desktop-only setting. */
    val keepInTray = kotlinx.coroutines.flow.MutableStateFlow(prefs.getBoolean(KEEP_IN_TRAY_KEY, false))
    fun setKeepInTray(on: Boolean) { prefs.edit().putBoolean(KEEP_IN_TRAY_KEY, on).apply(); keepInTray.value = on }

    /** The playing song shows on your Discord profile. Off by default: others see it. */
    val discord = kotlinx.coroutines.flow.MutableStateFlow(prefs.getBoolean(DISCORD_KEY, false))
    fun setDiscord(on: Boolean) { prefs.edit().putBoolean(DISCORD_KEY, on).apply(); discord.value = on }

    /** Your own Discord bot is on: it starts with the app. Its token is kept apart, in [com.volvasight.muvyn.desktop.bot.BotTokenStore]. */
    val discordBot = kotlinx.coroutines.flow.MutableStateFlow(prefs.getBoolean(DISCORD_BOT_KEY, false))
    fun setDiscordBot(on: Boolean) { prefs.edit().putBoolean(DISCORD_BOT_KEY, on).apply(); discordBot.value = on }

    val recorder = PlayRecorder(history, listenLog) { id -> db.plays().count(id, System.currentTimeMillis()) }

    /** Songs marked "Not this song": Smart shuffle never suggests them again. The phone's key, so a backup carries it. */
    fun notSuggested(): Set<String> = prefs.getStringSet("not_suggested", null).orEmpty()
    fun setNotSuggested(id: String, no: Boolean) {
        prefs.edit().putStringSet("not_suggested", if (no) notSuggested() + id else notSuggested() - id).apply()
        if (no) forYou?.dontSuggest(id)
    }
    /** The For you row on Home; set at start, once the music source exists. Null in tests. */
    var forYou: com.volvasight.muvyn.data.ForYouShelf? = null

    /** The file of a song saved on this computer, if it is still there. */
    suspend fun localFile(song: com.volvasight.muvyn.data.source.Song): String? =
        if (song.isLocal) song.id.removePrefix(com.volvasight.muvyn.data.LOCAL_PREFIX).takeIf { File(it).isFile }
        else db.songs().get(song.id)?.filePath?.takeIf { File(it).isFile }

    companion object {
        /** The real library in [dir]: a database file and a few settings files. */
        fun open(dir: File, client: OkHttpClient, resolver: StreamResolver): Library {
            val db = Room.databaseBuilder<AppDatabase>(File(dir, "music.db").path, factory = { AppDatabase_Impl() })
                .setDriver(BundledSQLiteDriver()).addMigrations(*AppDatabase.driverMigrations()).setQueryCoroutineContext(Dispatchers.IO).build()
            return Library(db, FilePrefs(File(dir, "settings.json")), FilePrefs(File(dir, "trims.json")), FilePrefs(File(dir, "restore_pending.json")), dir, client, resolver)
        }
    }
}
