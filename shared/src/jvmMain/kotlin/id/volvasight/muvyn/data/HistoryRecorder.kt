package id.volvasight.muvyn.data

import id.volvasight.muvyn.data.db.HistoryDao
import id.volvasight.muvyn.data.db.SongDao
import id.volvasight.muvyn.data.db.toEntity
import id.volvasight.muvyn.data.source.Song

/** Records every song that starts playing, wherever it was started from or reached. */
class HistoryRecorder(
    private val history: HistoryDao,
    private val songs: SongDao,
    private val now: () -> Long = System::currentTimeMillis,
) {
    suspend fun onPlayed(song: Song) {
        songs.upsert(song.toEntity())
        history.record(song.id, now())
    }
}
