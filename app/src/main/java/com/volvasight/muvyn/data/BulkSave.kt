package com.volvasight.muvyn.data

import android.content.Context
import com.volvasight.muvyn.data.db.SongDao
import com.volvasight.muvyn.data.source.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Copies a saved song to the Music folder. Returns what to tell the listener ("Already in your Music folder" or
 * "Copied to <folder>"), or null when it could not be copied. A song already there is not copied twice.
 */
suspend fun exportSong(context: Context, songs: SongDao, song: Song): String? = withContext(Dispatchers.IO) {
    songs.get(song.id)?.filePath?.let {
        if (isExported(context, it, song.title, song.artist)) "Already in your Music folder"
        else exportToMusic(context, it, song.title, song.artist)?.let { f -> "Copied to $f" }
    }
}
