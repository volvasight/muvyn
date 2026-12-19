package com.volvasight.muvyn.data.source

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** How good a source's sound is: lossless (Monochrome or an add-on), then JioSaavn's 320 kbps, then YouTube. 0 for a song not kept anywhere. */
fun qualityRank(origin: String?): Int = when {
    origin == "hifi" || origin == "monochrome" || isAddOnOrigin(origin) -> 3
    origin == "saavn" -> 2
    origin == "youtube" -> 1
    else -> 0
}

/**
 * Every place a song can come from is asked at once, the lossless and JioSaavn ones given [BACKGROUND_WAIT_MS] to answer
 * (an add-on [ADDON_WAIT_MS]).
 * The lossless ones ([lossless]: Monochrome and the add-ons that may be asked now, in the listener's order) race as an
 * [OrderedRace]: the highest in the list with a copy wins.
 * A song being played now starts from whichever answers first, YouTube held for a short head start so lossless
 * can win the first play; if a better copy arrives later,
 * [onBetter] hears of it so the stored copy can be upgraded between plays. A song looked up ahead of time
 * ([patient]) waits for the best answer instead, because nobody is waiting for it yet.
 * [prefer]: the origin of bytes already kept for the song, which it carries on from so one song never mixes two sources.
 * Low quality and files on the phone never ask.
 */
class ChoosingSource(
    private val youtube: MusicSource,
    private val saavn: suspend (Song) -> ResolvedStream?,
    private val enabled: () -> Boolean,
    private val lossless: () -> List<Lossless> = { emptyList() },
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    /** Set after construction: the storage that upgrades songs is built from things this is built with. */
    var onBetter: (Song, ResolvedStream) -> Unit = { _, _ -> },
    /** Ends when Monochrome's playback pass is ready (or no check can run); a save waits for it, a tap does not. Add-ons never wait for it. */
    private val losslessReady: suspend () -> Unit = {},
    /** InnerTube, asked for artist pages and Home's browse shelves only; null keeps every page on [youtube]. Search and playback never go here. */
    private val artistBrowse: MusicSource? = null,
    /** How long a tapped song lets lossless answer before YouTube may start it; 0 is first-answer-wins as before. */
    private val headStartMs: () -> Long = { HEAD_START_MS },
    /** How long a lookup ahead waits for the best answer; the background limit, because nobody is waiting yet. */
    private val patientWaitMs: Long = BACKGROUND_WAIT_MS,
) : MusicSource by youtube {
    override val waitsForBest: Boolean get() = lossless().isNotEmpty() || enabled()

    /**
     * An artist page comes from the InnerTube browse when there is one; anything else, and an artist the browse
     * can't answer (no channel id, a failed call, an empty page), comes from [youtube] exactly as before.
     */
    override suspend fun artistPage(link: PageLink): PageContent {
        val browse = artistBrowse
        if (browse == null || link.type != SearchType.ARTISTS) return youtube.page(link)
        val page = try {
            browse.artistPage(link)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        return if (page != null && (page.songs.isNotEmpty() || page.albums.isNotEmpty() || page.singlesEps.isNotEmpty())) page else youtube.page(link)
    }

    /**
     * Home's shelves, from the InnerTube browse alone: unlike the artist screen there is no [youtube] fallback
     * behind these, so a browse that fails or has nothing to say hides its shelf instead of turning into searches.
     */
    override suspend fun browseArtist(link: PageLink): PageContent? = artistBrowse?.browseArtist(link)

    override suspend fun trendingSongs(): List<Song> = artistBrowse?.trendingSongs() ?: emptyList()

    /** The best [qualityRank] the switches allow right now. */
    fun bestRank(): Int = if (lossless().isNotEmpty()) 3 else if (enabled()) 2 else 1

    override suspend fun resolve(song: Song, low: Boolean): ResolvedStream = resolve(song, low, patient = false, prefer = null)

    override suspend fun resolve(song: Song, low: Boolean, patient: Boolean, prefer: String?): ResolvedStream {
        val ll = lossless()
        val jioOn = enabled()
        if (low || song.isLocal || (ll.isEmpty() && !jioOn) || prefer == "youtube") return youtube.resolve(song, low)
        if (prefer != null) return carryOn(song, prefer, ll, jioOn, patient)
        val r = races.computeIfAbsent(song.id) { start(song, low, ll, jioOn, patient) }
        if (patient) {
            // the save waits for Monochrome's check as before; the add-ons were asked already and don't wait for it
            if (ll.any { it.origin == MONOCHROME }) withTimeoutOrNull(CHECK_WAIT_MS) { losslessReady() }
            val chosen = r.ll?.let { withTimeoutOrNull(patientWaitMs) { it.winner.await() } ?: it.bestSoFar() }
                ?: r.jio?.let { withTimeoutOrNull(patientWaitMs) { it.await() } }
                ?: r.yt.await().getOrThrow()
            // a lookup ahead settles when its wait runs out, and that link is what plays: a better answer coming later must still be heard of
            offerLater(song, r, chosen)
            return chosen
        }
        val first = CompletableDeferred<ResolvedStream>()
        r.ll?.let { scope.launch { it.first.await()?.let(first::complete) } }
        r.jio?.let { scope.launch { it.await()?.let(first::complete) } }
        // lossless gets a head start on a tap: YouTube's answer is held for it, unless every better source
        // has already answered with nothing, so a song with no lossless copy is not held up for the whole wait
        val headStart = headStartMs().takeIf { it > 0 && r.ll != null } ?: 0L
        val tappedAt = System.currentTimeMillis()
        scope.launch {
            r.yt.await().onSuccess { yt ->
                if (headStart > 0 && !first.isCompleted) {
                    val betterSettled = scope.async { r.ll?.first?.await(); r.jio?.await() }
                    withTimeoutOrNull((tappedAt + headStart - System.currentTimeMillis()).coerceAtLeast(0)) { betterSettled.await() }
                }
                first.complete(yt)
            }.onFailure { e -> if (r.ll?.first?.await() == null && r.jio?.await() == null) first.completeExceptionally(e) }
        }
        val chosen = first.await()
        offerLater(song, r, chosen)
        return chosen
    }

    /** The best copy better than [chosen] that answers later is passed to [onBetter], for the next play. */
    private fun offerLater(song: Song, r: Race, chosen: ResolvedStream) = scope.launch {
        listOfNotNull(r.ll?.winner, r.jio).mapNotNull { it.await() }.filter { qualityRank(it.origin) > qualityRank(chosen.origin) }
            .maxByOrNull { qualityRank(it.origin) }?.let { onBetter(song, it) }
    }

    private class Race(val ll: OrderedRace?, val jio: Deferred<ResolvedStream?>?, val yt: Deferred<Result<ResolvedStream>>)

    /** The lookups running for a song, shared: a song tapped while one is running takes whatever answers first, not the whole wait. */
    private val races = ConcurrentHashMap<String, Race>()

    private fun start(song: Song, low: Boolean, ll: List<Lossless>, jioOn: Boolean, patient: Boolean): Race {
        val race = Race(
            // a late answer still counts: the song starts from whoever is first, and a better copy arriving later is offered as the upgrade
            if (ll.isNotEmpty()) OrderedRace(scope, ll.map { l -> suspend { lookUp(l, song, patient) } }) else null,
            if (jioOn) scope.async { ask(saavn, song, BACKGROUND_WAIT_MS) } else null,
            scope.async { runCatching { youtube.resolve(song, low) } },
        )
        scope.launch { race.ll?.winner?.await(); race.jio?.await(); race.yt.await(); races.remove(song.id) }
        return race
    }

    /** One lossless source in the race: Monochrome waits for its check first when nobody is listening yet. */
    private suspend fun lookUp(l: Lossless, song: Song, patient: Boolean): ResolvedStream? {
        if (patient && l.origin == MONOCHROME) withTimeoutOrNull(CHECK_WAIT_MS) { losslessReady() }
        return ask(l.find, song, waitOf(l))
    }

    /** An add-on's lookup is three calls of up to 20 s each (search, stream, check), and some take 15 s a call: it gets a minute. */
    private fun waitOf(l: Lossless) = if (isAddOnOrigin(l.origin)) ADDON_WAIT_MS else BACKGROUND_WAIT_MS

    /** A better copy of a song kept at quality [than] (an origin), or null. For a song already playing; YouTube is not asked. */
    suspend fun findBetter(song: Song, than: String?): ResolvedStream? {
        if (song.isLocal) return null
        // nobody waits for this one, so the slow lossless servers get longer than a tap would give them
        val ll = lossless().takeIf { it.isNotEmpty() && qualityRank(than) < 3 }?.let { list -> OrderedRace(scope, list.map { l -> suspend { ask(l.find, song, waitOf(l)) } }) }
        val jio = if (enabled() && qualityRank(than) < 2) scope.async { ask(saavn, song, BACKGROUND_WAIT_MS) } else null
        return ll?.winner?.await() ?: jio?.await()
    }

    /** Bytes of [prefer] are already kept: ask that one first, then the ones below it, the rest being YouTube. */
    private suspend fun carryOn(song: Song, prefer: String, ll: List<Lossless>, jioOn: Boolean, patient: Boolean): ResolvedStream {
        ll.firstOrNull { it.origin == prefer }?.let { l ->
            // a tap plays from ExoPlayer's loading thread: only a save waits for the check
            if (patient && l.origin == MONOCHROME) withTimeoutOrNull(CHECK_WAIT_MS) { losslessReady() }
            ask(l.find, song, if (patient) waitOf(l) else WAIT_MS)?.let { return it }
        }
        if (prefer != "youtube" && jioOn) ask(saavn, song, if (patient) BACKGROUND_WAIT_MS else WAIT_MS)?.let { return it }
        return youtube.resolve(song, false)
    }

    private suspend fun ask(source: suspend (Song) -> ResolvedStream?, song: Song, waitMs: Long = WAIT_MS): ResolvedStream? = try {
        withTimeoutOrNull(waitMs) { source(song) }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) { null }

    private companion object {
        const val MONOCHROME = "monochrome"
        const val WAIT_MS = 5_000L; const val HEAD_START_MS = 2_000L; const val BACKGROUND_WAIT_MS = 25_000L; const val ADDON_WAIT_MS = 60_000L; const val CHECK_WAIT_MS = 90_000L
    }
}
