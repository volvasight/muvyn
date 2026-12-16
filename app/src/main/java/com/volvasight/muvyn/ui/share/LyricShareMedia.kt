package com.volvasight.muvyn.ui.share

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Puts a finished lyric picture/video in the phone's gallery — Pictures/MUVYN for pictures, Movies/MUVYN for
 * videos — and hands it to Android's share list. Android 10+ needs no permission through MediaStore; older
 * phones get the app's own external folder, indexed for the gallery by the media scanner.
 * Returns the uri to share, or null when the gallery copy couldn't be made (the cache file still shares).
 */
suspend fun saveLyricShareToGallery(context: Context, file: File, video: Boolean): Uri? = withContext(Dispatchers.IO) {
    runCatching {
        if (Build.VERSION.SDK_INT >= 29) {
            val collection = if (video) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            val folder = if (video) Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_PICTURES
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, file.name)
                put(MediaStore.MediaColumns.MIME_TYPE, if (video) "video/mp4" else "image/png")
                put(MediaStore.MediaColumns.RELATIVE_PATH, "$folder/MUVYN")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = context.contentResolver.insert(collection, values) ?: error("Couldn't save to the gallery")
            try {
                context.contentResolver.openOutputStream(uri)?.use { out -> file.inputStream().use { it.copyTo(out) } }
                    ?: error("Couldn't save to the gallery")
                context.contentResolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            } catch (e: Exception) {
                context.contentResolver.delete(uri, null, null)
                throw e
            }
            uri
        } else {
            val folder = if (video) Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_PICTURES
            val dir = File(context.getExternalFilesDir(folder), "MUVYN").apply { mkdirs() }
            val copy = File(dir, file.name)
            file.copyTo(copy, overwrite = true)
            MediaScannerConnection.scanFile(context, arrayOf(copy.absolutePath), arrayOf(if (video) "video/mp4" else "image/png"), null)
            FileProvider.getUriForFile(context, "${context.packageName}.updates", copy)
        }
    }.getOrNull()
}

/** The uri a cache file is shared by when there is no gallery copy. */
fun lyricShareFileUri(context: Context, file: File): Uri =
    FileProvider.getUriForFile(context, "${context.packageName}.updates", file)

/** Hands [uri] to Android's share list as a picture or a video. */
fun shareLyricFile(context: Context, uri: Uri, video: Boolean) {
    val send = Intent(Intent.ACTION_SEND)
        .setType(if (video) "video/mp4" else "image/png")
        .putExtra(Intent.EXTRA_STREAM, uri)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    context.startActivity(Intent.createChooser(send, null))
}
