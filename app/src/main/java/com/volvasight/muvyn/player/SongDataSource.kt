package com.volvasight.muvyn.player

import android.net.Uri
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.ResolvingDataSource
import com.volvasight.muvyn.data.StreamResolver
import com.volvasight.muvyn.data.db.SongDao
import com.volvasight.muvyn.data.db.toEntity
import com.volvasight.muvyn.data.source.Song
import com.volvasight.muvyn.data.source.isRadioId
import kotlinx.coroutines.runBlocking
import java.io.File
import java.io.IOException

/**
 * A saved song becomes its file, a song from the phone its content:// file (both skip the song cache);
 * any other song goes to the song cache under a key for the quality being loaded ([cacheKeyFor]), so a
 * data-saver copy and a full-quality copy of one song never share cache bytes. A saved file that is gone
 * (deleted outside the app) stops counting as saved and the song streams instead of failing every play.
 */
@UnstableApi
class SavedFileResolver(
    private val songs: SongDao,
    /** Asked at each load, like [SongDataSourceResolver]'s: data saver on mobile data loads the low copy. */
    private val lowQuality: () -> Boolean = { false },
) : ResolvingDataSource.Resolver {
    override fun resolveDataSpec(dataSpec: DataSpec): DataSpec {
        // a live station has no end, so there is nothing to keep: the cache is told to skip anything of unknown length
        if (isRadioId(dataSpec.key)) return dataSpec.buildUpon().setFlags(dataSpec.flags or DataSpec.FLAG_DONT_CACHE_IF_LENGTH_UNKNOWN).build()
        val key = dataSpec.key ?: return dataSpec
        com.volvasight.muvyn.data.LocalMusic.uriOf(songIdOfCacheKey(key))?.let { return dataSpec.withUri(it) }
        val id = songIdOfCacheKey(key)
        val path = runBlocking { songs.get(id)?.filePath }
        if (path != null) {
            if (File(path).isFile) return dataSpec.withUri(Uri.fromFile(File(path)))
            runBlocking { songs.clearSaved(id) } // the file is gone: not saved any more, stream it below
        }
        return dataSpec.buildUpon().setKey(cacheKeyFor(key, lowQuality())).build()
    }
}

/**
 * Turns a song id (the DataSpec key) into something playable at load time:
 * the saved file if there is one, otherwise a fresh stream URL.
 */
@UnstableApi
class SongDataSourceResolver(
    private val resolver: StreamResolver,
    private val songs: SongDao,
    /** Asked at each load, so turning on data saver or leaving Wi-Fi applies from the next song. */
    private val lowQuality: () -> Boolean = { false },
    /** The song cache in front of this; null when there is none. */
    private val cache: androidx.media3.datasource.cache.Cache? = null,
    /** A song with no bytes kept that is known to have a better copy: the source to ask first. */
    private val knownBetter: (String) -> String? = { null },
    private val forgetBetter: (String) -> Unit = {},
) : ResolvingDataSource.Resolver {
    override fun resolveDataSpec(dataSpec: DataSpec): DataSpec {
        // a radio stream already is a real address (songs carry a music:// placeholder). Only the app's own radio
        // items carry one: an http(s) address under any other key came from outside the app, and playing it would
        // let another app point the phone at arbitrary addresses, the home network included.
        if (dataSpec.uri.scheme == "http" || dataSpec.uri.scheme == "https") {
            if (isRadioId(dataSpec.key)) return dataSpec
            throw IOException("a stream link from outside the app is refused")
        }
        if (dataSpec.uri.scheme != "music") throw IOException("a ${dataSpec.uri.scheme} link from outside the app is refused")
        val key = dataSpec.key ?: throw IOException("missing song id")
        // a song that fell back from a slow lossless copy: YouTube's bytes under their own key;
        // a data-saver load likewise carries its own key (see cacheKeyFor)
        val opus = OPUS_SUFFIX in key
        val id = songIdOfCacheKey(key)
        // the eleven-character rule for other apps' items is enforced where they enter (see externalSongId); here
        // the app's own ids (songs, local files) pass, and only a shape that is no id at all is refused
        if (id.isBlank() || '/' in id || isRadioId(id)) throw IOException("not a song id: $id")
        // runs on ExoPlayer's loading thread, so blocking here is fine
        return runBlocking {
            val saved = songs.get(id)
            val path = saved?.filePath?.takeIf { File(it).isFile }
            if (saved?.filePath != null && path == null) songs.clearSaved(id) // gone from disk: stream it, don't fail on it
            if (path != null) {
                dataSpec.withUri(Uri.fromFile(File(path)))
            } else {
                try {
                    val s = saved?.toSong() ?: songFromUri(id, dataSpec.uri)
                    val low = lowQuality()
                    val kept = keptOrigin(key)
                    // on data saver the low YouTube copy is what was asked for: it says nothing about the better copy
                    val hoped = if (kept == null && !opus && !low) knownBetter(id) else null
                    val stream = resolver.get(s, low, prefer = if (opus) "youtube" else kept ?: hoped)
                    // the exact video's channel, learned for free from resolving: keep it on the song
                    // (only filling a blank, never replacing a channel the song already carried)
                    if (s.artistUrl.isNullOrBlank() && !stream.artistUrl.isNullOrBlank()) {
                        runCatching { songs.upsert(s.copy(artistUrl = stream.artistUrl, artist = stream.artistName ?: s.artist).toEntity()) }
                    }
                    if (hoped != null && stream.origin != hoped) forgetBetter(id)
                    keepCacheToOneSource(key, stream.origin)
                    if (stream.isDash) throw DashCopyException(id, stream.url)
                    dataSpec.withUri(Uri.parse(if (stream.origin == "youtube" && dataSpec.position == 0L) openRange(stream.url) else stream.url))
                } catch (e: java.io.FileNotFoundException) {
                    throw e // not worth retrying as it is: NoAudioException skips to the next song, SourceChanged starts over
                } catch (e: Exception) {
                    throw IOException("could not resolve $id", e)
                }
            }
        }
    }

    /**
     * The cache joins what it has of a song to the rest from the link, so both must be the same file. A song half
     * played from one source and now coming from the other (the switch, or a slow lookup) starts over from the new one.
     * Nothing recorded means YouTube: that's all the cache held before there was a choice.
     */
    /** The source of the bytes the cache already holds for the song, so the lookup carries on from the same one. */
    private fun keptOrigin(id: String): String? {
        val c = cache ?: return null
        if (c.getCachedSpans(id).isEmpty()) return null
        return c.getContentMetadata(id).get(SOURCE_KEY, null as String?) ?: "youtube"
    }

    private fun keepCacheToOneSource(id: String, from: String) {
        val c = cache ?: return
        val had = c.getContentMetadata(id).get(SOURCE_KEY, null as String?)
        if ((had ?: "youtube") != from && c.getCachedSpans(id).isNotEmpty()) {
            c.removeResource(id)
            c.applyContentMetadataMutations(id, androidx.media3.datasource.cache.ContentMetadataMutations().set(SOURCE_KEY, from))
            throw SourceChangedException(id)
        }
        if (had != from) c.applyContentMetadataMutations(id, androidx.media3.datasource.cache.ContentMetadataMutations().set(SOURCE_KEY, from))
    }

    private companion object { const val SOURCE_KEY = SONG_SOURCE_KEY }
}

/** The cache's note on which source a song's bytes are from. */
const val SONG_SOURCE_KEY = "custom_source"

/** A FileNotFoundException, so the player doesn't retry it from the same position; PlaybackService starts the song's loading over. */
class SourceChangedException(val songId: String) : java.io.FileNotFoundException("$songId now comes from another source")

/**
 * The song's copy is a DASH playlist, which the song cache's file reader can't play: PlaybackService gives the song's
 * queue items the playlist's link, and [songSources] sends those to the DASH player.
 */
class DashCopyException(val songId: String, val url: String) : java.io.FileNotFoundException("$songId comes as a DASH playlist")

/** Song items go through [songs] (saved file, song cache, lookup); an item holding a DASH playlist goes to the DASH player, straight from [network]. */
@UnstableApi
fun songSources(songs: androidx.media3.datasource.DataSource.Factory, network: androidx.media3.datasource.DataSource.Factory): androidx.media3.exoplayer.source.MediaSource.Factory {
    val plain = androidx.media3.exoplayer.source.DefaultMediaSourceFactory(songs)
    // its own reader: the parts' links carry tokens that change, so keeping them in the song cache would only fill it
    val dash = androidx.media3.exoplayer.source.DefaultMediaSourceFactory(network)
    return object : androidx.media3.exoplayer.source.MediaSource.Factory by plain {
        override fun createMediaSource(mediaItem: androidx.media3.common.MediaItem) = (if (mediaItem.isDash) dash else plain).createMediaSource(mediaItem)
    }
}

/** The error is about another song than [currentId], the next one loading ahead: the current song did nothing wrong. */
fun sourceChangedOnOtherSong(error: Throwable, currentId: String): Boolean =
    generateSequence(error) { it.cause }.filterIsInstance<SourceChangedException>().any { it.songId != currentId }

/** The saved copy of the song is damaged (cut short or unreadable), so playing it again from the same bytes can't work. */
fun savedCopyBroken(error: Throwable): Boolean =
    generateSequence(error) { it.cause }.any { it is java.io.EOFException || it is androidx.media3.common.ParserException }

/**
 * The file behind the song is gone or no longer readable (a phone file deleted, its permission taken away):
 * retrying the same address can't work, so the queue moves on. The app's own restart signals
 * ([SourceChangedException], [DashCopyException]) are FileNotFoundExceptions too, but they are not this.
 */
fun missingFileError(error: Throwable): Boolean =
    generateSequence(error) { it.cause }.any {
        (it is java.io.FileNotFoundException && it !is SourceChangedException && it !is DashCopyException) || it is SecurityException
    }

/**
 * YouTube serves a plain request from the start at about 33 KB/s, barely faster than the song plays, so the sound
 * stutters; the same request with a range in the link comes at full speed. A request from the middle already carries
 * its own range.
 */
internal fun openRange(url: String): String =
    if (url.contains("range=")) url else url + (if (url.contains('?')) "&" else "?") + "range=0-"

/** A YouTube song id: eleven characters of its alphabet. */
internal fun isSongId(id: String): Boolean = id.length == 11 && id.all { it.isLetterOrDigit() || it == '-' || it == '_' }

/**
 * The song an item from another app may queue, or null. Only the app's own placeholder shape is taken —
 * `music://song/<id>` with the media id the same eleven characters — never an http(s), file or content address
 * of the other app's choosing. The caller rebuilds the item clean, so nothing else the other app attached
 * (artwork address, cache key, clipping) survives either.
 */
internal fun externalSongId(mediaId: String, uri: String?): String? {
    if (!isSongId(mediaId) || uri == null) return null
    val own = "music://song/$mediaId"
    return mediaId.takeIf { uri == own || uri.startsWith("$own?") || uri.startsWith("$own#") }
}
