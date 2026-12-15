package com.volvasight.muvyn.player

import android.net.Uri
import android.os.Bundle
import androidx.core.net.toUri
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import com.volvasight.muvyn.data.source.Song
import com.volvasight.muvyn.data.source.isRadio

private const val KEY_DURATION = "durationSec"
private const val KEY_REMOTE_ART = "remoteArt"
private const val KEY_LOCAL_ART = "localArt"
private const val KEY_SUGGESTED = "suggested"
private const val KEY_STREAM = "streamUrl"
private const val KEY_ARTIST_URL = "artistUrl"

/** Each song's own start and end, looked up by id; the app points this at its [Trims] when it starts. */
var trimOf: (String) -> Trim? = { null }

/**
 * The URI is a placeholder: SongDataSourceResolver swaps it for a file or stream URL at load time. With a [trim] the
 * player only sees the part in between, so the bar, the fade and the move to the next song all follow it.
 */
fun Song.toMediaItem(trim: Trim? = trimOf(id), opus: Boolean = false): MediaItem = if (isRadio && streamUrl != null) radioItem(streamUrl!!) else songItem(trim, opus)

/** A live station plays from its own address, with no cut, no length and nothing to look up. */
private fun Song.radioItem(url: String): MediaItem = MediaItem.Builder()
    .setMediaId(id).setUri(url).setCustomCacheKey(id)
    .setMediaMetadata(
        MediaMetadata.Builder().setTitle(title).setArtist(artist).setArtworkUri(thumbnailUrl?.toUri())
            .setExtras(Bundle().apply { putString(KEY_REMOTE_ART, thumbnailUrl); putString(KEY_STREAM, url) }).build(),
    )
    .build()

private fun Song.songItem(trim: Trim?, opus: Boolean): MediaItem = MediaItem.Builder()
    .setMediaId(id)
    .apply {
        if (trim != null && !trim.isWhole) setClippingConfiguration(
            MediaItem.ClippingConfiguration.Builder().setStartPositionMs(trim.startMs).apply { trim.endMs?.let(::setEndPositionMs) }.build(),
        )
    }
    .setUri(Uri.Builder().scheme("music").authority("song").appendPath(id).appendQueryParameter("t", title).appendQueryParameter("a", artist).appendQueryParameter("d", durationSec.toString()).apply { artistUrl?.let { appendQueryParameter("au", it) } }
        // the cut is part of the address: Media3 swaps a loaded item in place when only the cut differs, and then the cut never applies
        .apply { if (trim != null && !trim.isWhole) appendQueryParameter("c", "${trim.startMs}-${trim.endMs ?: ""}") }.apply { if (opus) appendQueryParameter("o", "1") }.build())
    .setCustomCacheKey(if (opus) id + OPUS_SUFFIX else id)
    .setMediaMetadata(
        MediaMetadata.Builder()
            .setTitle(title)
            .setArtist(artist)
            .setArtworkUri(localThumbPath?.takeIf { java.io.File(it).exists() }?.let { java.io.File(it).toUri() } ?: thumbnailUrl?.toUri())
            .setExtras(Bundle().apply { putLong(KEY_DURATION, durationSec); putString(KEY_REMOTE_ART, thumbnailUrl); putString(KEY_LOCAL_ART, localThumbPath); putBoolean(KEY_SUGGESTED, suggested); putString(KEY_ARTIST_URL, artistUrl) })
            .build()
    )
    .build()

/** The song named in the [toMediaItem] URI, for a first play: its row in the songs table is written about the same time as the load starts. */
fun songFromUri(id: String, uri: Uri) = Song(id, uri.getQueryParameter("t").orEmpty(), uri.getQueryParameter("a").orEmpty(), uri.getQueryParameter("d")?.toLongOrNull() ?: 0, null, artistUrl = uri.getQueryParameter("au"))

fun MediaItem.toSong(): Song = Song(
    id = mediaId,
    title = mediaMetadata.title?.toString().orEmpty(),
    artist = mediaMetadata.artist?.toString().orEmpty(),
    durationSec = mediaMetadata.extras?.getLong(KEY_DURATION) ?: 0L,
    thumbnailUrl = mediaMetadata.extras?.getString(KEY_REMOTE_ART) ?: mediaMetadata.artworkUri?.takeIf { it.scheme != "file" }?.toString(),
    localThumbPath = mediaMetadata.extras?.getString(KEY_LOCAL_ART),
    suggested = isSuggested,
    streamUrl = mediaMetadata.extras?.getString(KEY_STREAM),
    artistUrl = mediaMetadata.extras?.getString(KEY_ARTIST_URL),
)

/** The item plays a DASH playlist (see DashCopyException), not a song id. */
val MediaItem.isDash get() = localConfiguration?.mimeType == androidx.media3.common.MimeTypes.APPLICATION_MPD

val MediaItem.isSuggested get() = mediaMetadata.extras?.getBoolean(KEY_SUGGESTED) == true

/** The trim this item was built with, or null when it plays the whole song. */
val MediaItem.trim: Trim?
    get() = Trim(clippingConfiguration.startPositionMs, clippingConfiguration.endPositionMs.takeIf { it != C.TIME_END_OF_SOURCE }).takeUnless { it.isWhole }

/** The cache key of a song that fell back from a slow lossless copy to YouTube's: its bytes are kept apart from the lossless ones still arriving. */
const val OPUS_SUFFIX = "#opus"

/** The cache key of a song's data-saver copy: its smaller bytes are kept apart from the full-quality ones under the plain id. */
const val LOW_SUFFIX = "#low"

/**
 * The song cache key for [key] at the quality being loaded now. The item itself only knows the song (and the opus
 * fallback); whether this load is data-saver quality is known at load time, so the key is finished there, before
 * the cache is asked. Without this, low and high bytes of one song share a key and the cache joins two different
 * files at the same offsets.
 */
fun cacheKeyFor(key: String, low: Boolean): String = if (low && !key.endsWith(LOW_SUFFIX)) key + LOW_SUFFIX else key

/** The song id behind a cache key, with the opus and data-saver marks taken off, in either order. */
fun songIdOfCacheKey(key: String): String {
    var id = key
    while (true) {
        id = when {
            id.endsWith(OPUS_SUFFIX) -> id.removeSuffix(OPUS_SUFFIX)
            id.endsWith(LOW_SUFFIX) -> id.removeSuffix(LOW_SUFFIX)
            else -> return id
        }
    }
}
