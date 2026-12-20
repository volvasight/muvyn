package com.volvasight.muvyn.data

import com.volvasight.muvyn.data.db.SongDao
import com.volvasight.muvyn.data.db.toEntity
import com.volvasight.muvyn.data.source.Song
import com.volvasight.muvyn.data.source.isLocal
import com.volvasight.muvyn.data.source.isPrivateOrLocalHost
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

sealed interface DownloadState {
    data object Idle : DownloadState
    /** In line behind other saves. */
    data object Waiting : DownloadState
    data class Downloading(val progress: Float) : DownloadState
    data object Saved : DownloadState
    data class Failed(val reason: String) : DownloadState
}

/** Saves songs as files on the phone. A song counts as saved only after the whole file is on disk. */
class DownloadRepository(
    filesDir: File,
    client: OkHttpClient,
    private val resolver: StreamResolver,
    private val songs: SongDao,
    private val now: () -> Long = System::currentTimeMillis,
    private val lowQuality: () -> Boolean = { false },
    /** How often a cut-off download picks up again before the save counts as failed, and the pause (times the try number) before each. */
    private val retries: Int = 3,
    private val retryPauseMs: Long = 1_500,
    /** The source of a normal-quality save: "saavn" when JioSaavn is on, else "youtube". */
    private val normalOrigin: () -> String = { "youtube" },
) {
    // a weak connection can go quiet for a while: wait longer than the default 10 s before giving up on one read
    private val client = client.newBuilder().readTimeout(30, java.util.concurrent.TimeUnit.SECONDS).build()
    private val songsDir = File(filesDir, "songs").apply { mkdirs() }
    private val states = ConcurrentHashMap<String, MutableStateFlow<DownloadState>>()
    private val jobs = ConcurrentHashMap<String, Job>()
    private val calls = ConcurrentHashMap<String, okhttp3.Call>()
    private val userCancelled = ConcurrentHashMap.newKeySet<String>()
    // songs last saved at normal quality, so Try again asks for the same quality
    private val normalIds = ConcurrentHashMap.newKeySet<String>()
    // saves whose failure is told by whoever started them (a bulk save), not by its own message
    private val quietIds = ConcurrentHashMap.newKeySet<String>()
    private val semaphore = Semaphore(MAX_PARALLEL)
    private val _pending = MutableStateFlow<List<Song>>(emptyList())
    private val _failed = MutableStateFlow<List<Song>>(emptyList())

    /** Songs whose save was just pressed and whose file is still on its way. The Saved list shows these at once. */
    val pending: StateFlow<List<Song>> = _pending

    /** A save that failed, so the screen can say so. */
    val failures = MutableSharedFlow<Song>(extraBufferCapacity = 4)

    /** Saves that failed (not the ones cancelled), until retried or dismissed. */
    val failed: StateFlow<List<Song>> = _failed

    private val _done = MutableStateFlow(0)
    /** Saves that ended saved since nothing was saving or failed: the "2 of 8 done" of the batch. */
    val doneSinceIdle: StateFlow<Int> = _done
    // downloads belong to the app, not to the screen that started them, so leaving a screen does not kill them
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    init {
        songsDir.listFiles { f -> f.extension == "part" }?.forEach { it.delete() }
        // whole files no saved row points at (a crash between the file landing and its row being marked, a
        // removal cut short) are orphans in the app's own songs folder: they go, in the background. If the
        // rows can't be read, nothing is deleted. Only files already there at start are candidates: a file
        // that lands later belongs to a save of this run, however long the background check takes to run.
        val atStart = songsDir.listFiles().orEmpty().toList()
        scope.launch {
            runCatching {
                val keep = songs.savedSongs().flatMap { listOfNotNull(it.filePath, it.thumbPath) }.map { File(it).name }.toSet()
                for (f in orphanSongFiles(atStart, keep)) {
                    // a save that started (or finished) meanwhile owns its files, whatever the list above said
                    val id = f.name.substringBeforeLast('.')
                    if (jobs.containsKey(id)) continue
                    val row = songs.get(id)
                    if (row != null && listOfNotNull(row.filePath, row.thumbPath).any { File(it).name == f.name }) continue
                    f.delete()
                }
            }
        }
    }

    fun state(songId: String): StateFlow<DownloadState> = flowFor(songId)
    private fun flowFor(id: String) = states.getOrPut(id) { MutableStateFlow(DownloadState.Idle) }

    /**
     * Returns when the save ends. [normalQuality]: from the normal source ([normalOrigin]) instead of the best one.
     * [quiet]: a failure is not sent to [failures].
     */
    suspend fun save(song: Song, normalQuality: Boolean = false, quiet: Boolean = false) {
        if (song.isLocal) return // already a file on the phone
        var started: Job? = null
        // already saving: a second tap must not start a second writer
        jobs.computeIfAbsent(song.id) {
            userCancelled.remove(song.id) // a cancel that came as the last save ended must not drop this one
            if (quiet) quietIds.add(song.id) else quietIds.remove(song.id)
            _failed.update { list -> list.filter { it.id != song.id } }
            if (normalQuality) normalIds.add(song.id) else normalIds.remove(song.id)
            // shown as saved right away; the file arrives in the background
            flowFor(song.id).value = DownloadState.Waiting
            _pending.update { it + song }
            scope.launch { download(song, if (normalQuality) normalOrigin() else null) }.also { started = it }
        }
        val job = started ?: return
        // on completion, not in the job's body: a job cancelled before it ran never runs its body
        job.invokeOnCompletion {
            jobs.remove(song.id, job)
            userCancelled.remove(song.id)
            dropPending(song.id)
            flowFor(song.id).update { if (it == DownloadState.Waiting) DownloadState.Idle else it }
        }
        job.join()
    }

    /** Stops a waiting or running save and drops what it fetched. A song already saved is left alone. */
    fun cancel(songId: String) {
        val job = jobs[songId] ?: return
        userCancelled.add(songId)
        job.cancel()
        calls[songId]?.cancel() // a read blocked on the network does not see the coroutine stop: close the connection under it
        dropPending(songId)
    }

    private fun dropPending(songId: String) {
        _pending.update { list -> list.filter { it.id != songId } }
        resetDoneIfIdle()
    }

    // the batch is over only when nothing saves and no failure is left: the next save starts a new count
    private fun resetDoneIfIdle() { if (_pending.value.isEmpty() && _failed.value.isEmpty()) _done.value = 0 }

    fun cancelAll() = pending.value.forEach { cancel(it.id) }

    fun retry(song: Song) {
        dismissFailed(song.id)
        scope.launch { save(song, song.id in normalIds) }
    }

    fun dismissFailed(songId: String) {
        _failed.update { list -> list.filter { it.id != songId } }
        resetDoneIfIdle()
    }

    private suspend fun download(song: Song, prefer: String?) {
        val flow = flowFor(song.id)
        val part = File(songsDir, "${song.id}.part")
        try { semaphore.withPermit {
            flow.value = DownloadState.Downloading(0f)
            songs.upsert(song.toEntity())
            var stream = resolver.get(song, lowQuality(), patient = true, prefer = prefer)
            var written = 0L
            var tries = 0
            // a DASH playlist's parts are joined into one FLAC file; each part is asked twice before the save fails
            if (stream.isDash) com.volvasight.muvyn.data.source.saveDash(client, stream.url, part) { flow.value = DownloadState.Downloading(it) }
            else while (true) {
                try {
                    var response = open(song.id, stream.url, written)
                    if (response.code == 403) { // link expired or refused: resolve a fresh one once
                        response.close()
                        resolver.invalidate(song.id)
                        stream = resolver.get(song, lowQuality(), patient = true, prefer = prefer)
                        // the fresh link can be another copy (other source, other size): start over, never glue it onto the old bytes
                        written = 0
                        response = open(song.id, stream.url, written)
                    }
                    response.use { r ->
                        if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
                        val body = r.body ?: throw IOException("empty response")
                        // 206 continues the part file; a plain 200 means the server ignored the range and sends it all again
                        val resumed = written > 0 && r.code == 206
                        if (!resumed) written = 0
                        val total = body.contentLength().let { if (it > 0 && resumed) written + it else it }
                        // a full phone fails cleanly here, with the reason, instead of halfway through the file
                        if (total > 0 && !enoughSpace(songsDir.usableSpace, total - written)) throw IOException("Not enough space on this phone")
                        body.byteStream().use { input ->
                            java.io.FileOutputStream(part, resumed).use { out ->
                                val buf = ByteArray(32 * 1024)
                                while (true) {
                                    currentCoroutineContext().ensureActive()
                                    val n = input.read(buf)
                                    if (n < 0) break
                                    out.write(buf, 0, n)
                                    written += n
                                    if (total > 0) flow.value = DownloadState.Downloading((written.toFloat() / total).coerceIn(0f, 1f))
                                }
                            }
                        }
                        // ponytail: a response with no Content-Length cannot be length-checked; YouTube audio always sends one
                        if (total > 0 && written != total) throw IOException("incomplete download")
                    }
                    break
                } catch (e: IOException) {
                    currentCoroutineContext().ensureActive() // a cancel closes the connection: that is not a drop to retry
                    if (isNoSpace(e)) throw e // a full phone stays full: retrying only writes the same failure again
                    // a dropped connection keeps what is already on disk and asks for the rest
                    if (++tries > retries) throw e
                    delay(retryPauseMs * tries)
                }
            }
            val final = File(songsDir, "${song.id}.${when { stream.mimeType.contains("webm") -> "webm"; stream.mimeType.contains("flac") || stream.isDash -> "flac"; else -> "m4a" }}")
            // the file is whole: finish without stopping halfway, so the row and the file never disagree
            withContext(NonCancellable) {
                if (!part.renameTo(final)) throw IOException("could not finish file")
                if (song.id in userCancelled) { // cancelled just as it finished
                    final.delete()
                    flow.value = DownloadState.Idle
                } else {
                    songs.markSaved(song.id, final.absolutePath, downloadThumbnail(song)?.absolutePath, now())
                    flow.value = DownloadState.Saved
                    _done.update { it + 1 }
                }
            }
        } } catch (e: CancellationException) {
            part.delete()
            if (flow.value != DownloadState.Saved) flow.value = if (song.id in userCancelled) DownloadState.Idle else DownloadState.Failed("cancelled")
            throw e
        } catch (e: Exception) {
            part.delete()
            flow.value = DownloadState.Failed(e.message ?: "download failed")
            _failed.update { list -> list.filter { it.id != song.id } + song }
            if (song.id !in quietIds) failures.tryEmit(song)
        } finally {
            calls.remove(song.id)
        }
    }

    private fun open(songId: String, url: String, from: Long): okhttp3.Response =
        client.newCall(Request.Builder().url(withRange(url, from)).apply { if (from > 0) header("Range", "bytes=$from-") }.build())
            .also { calls[songId] = it }.execute()

    suspend fun remove(songId: String) = withContext(Dispatchers.IO) {
        jobs[songId]?.let { cancel(songId); it.join() } // stopped first, so it cannot write the file back
        songs.get(songId)?.let { row ->
            row.filePath?.let { File(it).delete() }
            row.thumbPath?.let { File(it).delete() }
        }
        songs.clearSaved(songId)
        flowFor(songId).value = DownloadState.Idle
    }

    /**
     * YouTube serves a plain request at about 33 KB/s but a request with a range at full speed
     * (measured: 4 MB in 118 s versus 0.3 s). NewPipe does the same.
     */
    private fun withRange(url: String, from: Long = 0): String = when {
        from > 0 -> url.toHttpUrl().newBuilder().setQueryParameter("range", "$from-").build().toString() // YouTube wants it in the link, others in the header
        url.contains("range=") -> url
        else -> url + (if (url.contains('?')) "&" else "?") + "range=0-"
    }

    private fun downloadThumbnail(song: Song): File? {
        val url = song.thumbnailUrl ?: return null
        return (com.volvasight.muvyn.data.source.artCandidates(url, large = true) + url).distinct()
            .firstNotNullOfOrNull { fetchThumbnail(song, it) }
    }

    private fun fetchThumbnail(song: Song, url: String): File? = try {
        // the cover's address came with the song's listing: https, or plain http only on the home network
        val address = url.toHttpUrlOrNull()
        if (address == null || (address.scheme != "https" && !isPrivateOrLocalHost(address.host))) null
        else client.newCall(Request.Builder().url(address).build()).execute().use { r ->
            if (!r.isSuccessful) return null
            val bytes = r.body?.readCapped(HttpCaps.IMAGE_BYTES, "the cover") ?: return null
            // a maxres frame the video doesn't have is a 120x90 placeholder, not a cover: refuse
            // it so the next candidate is tried, instead of saving the placeholder as the cover
            val size = jpegSize(bytes)
            if (size != null && com.volvasight.muvyn.data.source.isPlaceholderArt(url, size.first, size.second)) return null
            File(songsDir, "${song.id}.jpg").also { it.writeBytes(bytes) }
        }
    } catch (_: Exception) { null } // the cover is optional, the song is still saved

    private companion object { const val MAX_PARALLEL = 3 }
}

/** The phone is full, however the failure was worded ("No space left on device", the check above). */
fun isNoSpace(e: Throwable): Boolean =
    generateSequence(e) { it.cause }.any { t ->
        t.message?.let { it.contains("no space", ignoreCase = true) || it.contains("not enough space", ignoreCase = true) } == true
    }

/** [needed] more bytes fit in [usable]. An unknown usable space (0 or less) never blocks a save. */
fun enoughSpace(usable: Long, needed: Long): Boolean = usable <= 0 || needed <= usable

/**
 * Files in the app's own songs folder [dir] that no saved row keeps ([keep] holds file names): downloads cut
 * short and whole songs or covers left behind by a crash. Only the shapes a save writes are ever named here,
 * and only directly in [dir] — nothing of the listener's outside the app folder is touched.
 */
fun orphanSongFiles(dir: File, keep: Set<String>): List<File> = orphanSongFiles(dir.listFiles().orEmpty().toList(), keep)

/** The orphans among [files] (a snapshot, so files landing after it are never named). */
fun orphanSongFiles(files: List<File>, keep: Set<String>): List<File> =
    files.filter { f ->
        f.isFile && f.name !in keep && f.extension.lowercase() in setOf("part", "m4a", "webm", "flac", "jpg")
    }

/** A JPEG's pixel size from its frame header, or null when [bytes] is not a JPEG that says. */
internal fun jpegSize(bytes: ByteArray): Pair<Int, Int>? {
    if (bytes.size < 4 || bytes[0] != 0xFF.toByte() || bytes[1] != 0xD8.toByte()) return null
    var i = 2
    while (i + 9 < bytes.size) {
        if (bytes[i] != 0xFF.toByte()) return null
        val marker = bytes[i + 1].toInt() and 0xFF
        val length = ((bytes[i + 2].toInt() and 0xFF) shl 8) or (bytes[i + 3].toInt() and 0xFF)
        if (length < 2) return null
        // start of frame (not the Huffman/JPGn/DAC markers that share the range): height, then width
        if (marker in 0xC0..0xCF && marker != 0xC4 && marker != 0xC8 && marker != 0xCC) {
            val height = ((bytes[i + 5].toInt() and 0xFF) shl 8) or (bytes[i + 6].toInt() and 0xFF)
            val width = ((bytes[i + 7].toInt() and 0xFF) shl 8) or (bytes[i + 8].toInt() and 0xFF)
            return width to height
        }
        i += 2 + length
    }
    return null
}
