package com.volvasight.muvyn.ui.muvynwrapped

import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.graphics.Canvas
import android.os.Looper
import android.os.SystemClock
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.core.content.FileProvider
import androidx.test.core.app.ApplicationProvider
import com.volvasight.muvyn.data.TopSong
import com.volvasight.muvyn.data.db.SongEntity
import com.volvasight.muvyn.data.muvynwrapped.CardId
import com.volvasight.muvyn.data.muvynwrapped.MonthTop
import com.volvasight.muvyn.data.muvynwrapped.ObsessionDay
import com.volvasight.muvyn.data.muvynwrapped.ageStats
import com.volvasight.muvyn.data.muvynwrapped.stats
import com.volvasight.muvyn.ui.components.loadCover
import com.volvasight.muvyn.ui.share.CardBackground
import com.volvasight.muvyn.ui.share.SharePlayerArt
import com.volvasight.muvyn.ui.share.drawCard
import com.volvasight.muvyn.ui.share.clearSharedPictures
import com.volvasight.muvyn.ui.share.sharePictures
import kotlinx.coroutines.runBlocking
import com.volvasight.muvyn.ui.theme.AccentChoice
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.lang.ref.WeakReference
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.time.Duration
import java.time.LocalDate
import java.time.YearMonth

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PicturesTest {
    // an app screen on top, as in the app: the card is drawn under it
    private val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get().apply {
        setContent { Box(Modifier.fillMaxSize().background(Color.White)) }
    }
    private val decor get() = activity.window.decorView as ViewGroup
    private val accent = AccentChoice.EMBER.accent!!
    private val red = Color(0xFFFF0000).toArgb()

    private fun state(url: String? = null, path: String? = null): MuvynWrappedState {
        val song = SongEntity("s", "Paper Lanterns", "Hollow Birds", 200, url, null, null, path)
        val s = stats(
            plays = 400, songs = 80, seconds = 612 * 3600L, daySeconds = List(365) { 3600L + it * 30L },
            hours = List(24) { if (it == 3) 9000L else 600L + it * 100L }, nightShare = .4f, replayedSongs = 12,
            topSong = TopSong(song, 4600, 23), obsession = ObsessionDay(song, LocalDate.of(2026, 3, 14), 8, List(8) { 20f + it }),
            months = List(12) { MonthTop(YearMonth.of(2026, it + 1), song, 30 - it) },
            age = ageStats(1998, 1975, 40, 40).copy(years = List(40) { 1975 + it }),
        )
        return MuvynWrappedState(s, CardId.entries, emptyList(), 40, 0)
    }

    private val screen = Bitmap.createBitmap(decor.width.coerceAtLeast(1), decor.height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)

    /**
     * Runs [block] on the main thread the way the app does, letting Robolectric's clock and frames move until it ends.
     * Robolectric never draws the window by itself, so each frame draws it here, as the phone's display does (in software
     * here, on the GPU there).
     */
    private fun <T> onMain(block: suspend CoroutineScope.() -> T): T {
        val job = CoroutineScope(Dispatchers.Main).async(block = block)
        val until = System.currentTimeMillis() + 60_000
        while (!job.isCompleted) {
            check(System.currentTimeMillis() < until) { "capture hung" }
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16))
            decor.draw(Canvas(screen))
            Thread.sleep(1)
        }
        return job.getCompleted()
    }

    private fun capture(id: CardId, s: MuvynWrappedState = state(), limitMs: Long = 10_000, cover: suspend (SongEntity) -> Unit = {}) =
        onMain { captureStoryCard(activity, id, s, accent, limitMs, cover = cover) }

    private fun Bitmap.count(color: Int, x: IntRange = 0 until width, y: IntRange = 0 until height) =
        y.sumOf { j -> x.count { i -> getPixel(i, j) == color } }

    @Test fun eachCardIs1080By1920() {
        for (id in CardId.entries) {
            val b = capture(id)
            assertEquals("$id", 1080 to 1920, b.width to b.height)
            assertEquals(Bitmap.Config.ARGB_8888, b.config)
            b.recycle()
        }
    }

    @Test fun cardIsNotOneFlatColour() {
        for (id in CardId.entries) {
            val b = capture(id)
            val colours = (0 until 1920 step 7).flatMap { y -> (0 until 1080 step 7).map { x -> b.getPixel(x, y) } }.toSet()
            assertTrue("$id has ${colours.size} colours", colours.size > 50)
            b.recycle()
        }
    }

    @Test fun watermarkIsDrawnTopLeft() {
        val b = capture(CardId.INTRO)
        val bg = b.getPixel(1079, 100) // top right: the intro's flat background, nothing drawn there
        val marked = b.count(bg, 80 until 400, 90 until 145)
        assertTrue("watermark pixels: ${320 * 55 - marked}", 320 * 55 - marked > 1000)
        // and it stays in the band above the card
        assertEquals(320 * 30, b.count(bg, 80 until 400, 145 until 175))
        b.recycle()
    }

    @Test fun drawCardStillMatchesBeforeRefactor() {
        val b = drawCard(ApplicationProvider.getApplicationContext(), "Paper Lanterns", "Hollow Birds", null, listOf(null), false, true, CardBackground.BLACK, null, Color(0xFFFF7A3D))
        // the hash recorded from drawCard with the MUVYN watermark (CI run 49327322322)
        val band = IntArray(1080 * 160).also { b.getPixels(it, 0, 1080, 0, 0, 1080, 160) }
        assertEquals(996037014, band.contentHashCode())
    }

    @Test fun makeAPictureMirrorsThePlayerLayout() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        fun card(art: SharePlayerArt, story: Boolean = true, playlist: Boolean = false) =
            drawCard(ctx, "All Angels Cry", "SID Official Channel", "Most of their life", listOf(null), playlist, story, CardBackground.BLACK, null, Color(0xFFC6FF3D), art, .4f)
        fun hash(b: Bitmap): Int { val px = IntArray(b.width * b.height); b.getPixels(px, 0, b.width, 0, 0, b.width, b.height); return px.contentHashCode() }
        val cover = card(SharePlayerArt.Cover); val vinyl = card(SharePlayerArt.Vinyl); val poster = card(SharePlayerArt.Poster)
        // vinyl and poster are their own pictures, not the plain cover card
        assertTrue(hash(vinyl) != hash(cover)); assertTrue(hash(poster) != hash(cover)); assertTrue(hash(vinyl) != hash(poster))
        // square keeps the layout too, at square size
        val square = card(SharePlayerArt.Vinyl, story = false)
        assertEquals(1080, square.width); assertEquals(1080, square.height)
        assertTrue(hash(square) != hash(card(SharePlayerArt.Cover, story = false)))
        // a playlist has no player to mirror: its card is unchanged by the layout
        assertEquals(hash(card(SharePlayerArt.Cover, playlist = true)), hash(card(SharePlayerArt.Vinyl, playlist = true)))
        listOf(cover, vinyl, poster, square).forEach { it.recycle() }
    }

    @Test fun topSongWaitsForTheCover() {
        val file = File(ApplicationProvider.getApplicationContext<android.content.Context>().cacheDir, "late.png").apply { delete() }
        val url = "https://example.invalid/cover.jpg"
        // the file appears only after a blocking 300 ms, so a picture taken any earlier could not show it
        val late = capture(CardId.TOP_SONG, state(url, file.path)) {
            Thread.sleep(300)
            Bitmap.createBitmap(400, 400, Bitmap.Config.ARGB_8888).apply { eraseColor(red) }.let { b -> file.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }
            loadCover(null, it.thumbnailUrl, it.thumbPath, null)
        }
        assertTrue(late.count(red) > 10_000)
        late.recycle()
    }

    @Test fun aStalledCoverStillGivesThePictureWithinOneLimit() {
        val stalled = CountDownLatch(1)
        try {
            val start = SystemClock.uptimeMillis()
            val wall = System.currentTimeMillis()
            // blocks its thread like a download stuck in DNS, and ignores being cancelled
            val never = capture(CardId.TOP_SONG, state("https://example.invalid/cover.jpg", "/none.png"), limitMs = 2_000) { stalled.await(20, TimeUnit.SECONDS) }
            val took = SystemClock.uptimeMillis() - start
            assertTrue("took $took ms", took in 1_000 until 2_000)
            assertTrue(System.currentTimeMillis() - wall < 10_000)
            assertEquals(0, never.count(red))
            assertTrue(never.count(Color(0xFF0B0B0C).toArgb()) < 1080 * 1920) // still a picture of the card
            never.recycle()
        } finally { stalled.countDown() }
    }

    @Test fun typePictureHasNoButton() {
        val b = capture(CardId.TYPE)
        // where the Share button sits on screen: bottom left, above the card's 28 dp bottom padding
        val pill = b.count(accent.dark.toArgb(), 78 until 600, 1920 - 84 - 160 until 1920 - 84)
        assertEquals(0, pill)
        b.recycle()
    }

    @Test fun releasesBetweenCards() {
        val views = decor.childCount
        // not recycled here: Robolectric keeps a recycled bitmap reachable, which would hide what this checks
        val first = WeakReference(capture(CardId.INTRO))
        val second = WeakReference(capture(CardId.HOURS))
        assertEquals(views, decor.childCount)
        repeat(5) { System.gc(); Thread.sleep(20) }
        assertNull(first.get())
        assertNull(second.get())
    }

    @Before fun forgetProviderFolders() = forgetFileProviderFolders()

    private fun small() = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
    private val shares get() = File(activity.cacheDir, "shares")

    @Test fun sharePicturesWritesOneFilePerCardAndClearsTheOldOnes() {
        runBlocking { sharePictures(activity, 3) { small() } }
        assertEquals(listOf("muvynwrapped-1.png", "muvynwrapped-2.png", "muvynwrapped-3.png"), shares.list()!!.sorted())
        runBlocking { sharePictures(activity, 2) { small() } }
        assertEquals(listOf("muvynwrapped-1.png", "muvynwrapped-2.png"), shares.list()!!.sorted())
        val sent = shadowOf(activity).nextStartedActivity.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)!!
        assertEquals(Intent.ACTION_SEND_MULTIPLE, sent.action)
        assertEquals("image/png", sent.type)
        assertEquals(2, sent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)!!.size)
        assertEquals(2, sent.clipData!!.itemCount)
    }

    @Test fun bitmapsAreDrawnOneAtATime() {
        val drawn = mutableListOf<Bitmap>()
        runBlocking {
            sharePictures(activity, 3) { n ->
                // by now the previous picture is on disk and let go
                assertEquals(n, shares.list()!!.size)
                if (n > 0) assertTrue(drawn[n - 1].isRecycled)
                small().also { drawn += it }
            }
        }
        assertTrue(drawn.all { it.isRecycled })
    }

    @Test fun aFailingDrawSharesNothing() {
        while (shadowOf(activity).nextStartedActivity != null) Unit
        runCatching { runBlocking { sharePictures(activity, 3) { if (it == 1) error("no") else small() } } }
        assertNull(shadowOf(activity).nextStartedActivity)
    }

    @Test fun oneCardIsSentAsAPlainSend() {
        runBlocking { sharePictures(activity, 1) { small() } }
        val sent = shadowOf(activity).nextStartedActivity.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)!!
        assertEquals(Intent.ACTION_SEND, sent.action)
        assertTrue(sent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM) != null)
    }

    @Test fun noCardsIsRefused() {
        val r = runCatching { runBlocking { sharePictures(activity, 0) { small() } } }
        assertTrue(r.exceptionOrNull() is IllegalArgumentException)
    }

    @Test fun clearSharedPicturesDeletesOnlyTheSharesFolder() {
        runBlocking { sharePictures(activity, 2) { small() } }
        val other = File(activity.cacheDir, "keep.txt").apply { writeText("x") }
        clearSharedPictures(activity.cacheDir)
        assertEquals(0, shares.list()!!.size)
        assertTrue(other.exists())
    }
}
