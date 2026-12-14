@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.volvasight.muvyn.desktop

import androidx.compose.animation.core.SnapSpec
import androidx.compose.animation.core.TweenSpec
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.dp
import com.volvasight.muvyn.data.source.PageLink
import com.volvasight.muvyn.data.source.SearchType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MotionTest {
    /** Reduce motion: what moved now snaps, and a page only fades, briefly. */
    @Test fun reduceMotionIsInstant() {
        assertTrue(Motion.move<Float>(reduce = true) is SnapSpec<*>)
        assertTrue(Motion.small<Float>(reduce = true) is SnapSpec<*>)
        listOf(Motion.enter<Float>(reduce = true), Motion.exit<Float>(reduce = true)).forEach { assertTrue((it as TweenSpec<*>).durationMillis <= 150) }
        Move.entries.forEach { assertEquals(0.dp, Motion.pageShift(it, reduce = true)) }
        // and with motion on, the tokens are Material's
        assertEquals(300, (Motion.move<Float>(reduce = false) as TweenSpec<*>).durationMillis)
        assertEquals(250, (Motion.enter<Float>(reduce = false) as TweenSpec<*>).durationMillis)
        assertEquals(180, (Motion.exit<Float>(reduce = false) as TweenSpec<*>).durationMillis)
    }

    /** Going deeper the new page comes from the right; Back from the left; a tab only fades. */
    @Test fun deeperSlidesFromRight() {
        val nav = NavStack(Route.Home)
        nav.go(Route.Found(PageLink(SearchType.ALBUMS, "a1", "Kala", "Kala Biru", null)))
        assertEquals(24.dp, Motion.pageShift(nav.move, reduce = false))
        nav.back()
        assertEquals((-24).dp, Motion.pageShift(nav.move, reduce = false))
        nav.tab(Route.Search)
        assertEquals(0.dp, Motion.pageShift(nav.move, reduce = false))
    }

    /** The same song's label drawn again (back on Now playing, the panel shown again) doesn't glint again; with reduce motion it never does. */
    @Test fun shineOncePerSongAndStillWhenReduced() = runDesktopComposeUiTest(400, 100) {
        var shown by mutableStateOf(true)
        var song by mutableStateOf("once")
        var reduce by mutableStateOf(false)
        mainClock.autoAdvance = false
        setContent { MuvynTheme { androidx.compose.runtime.CompositionLocalProvider(LocalReduceMotion provides reduce) { Box(Modifier.testTag("pill").padding(10.dp)) { if (shown) QualityPill("Hi-Res Lossless", song) } } } }
        fun shot() = onNodeWithTag("pill").captureToImage().toPixelMap().let { m -> IntArray(m.width * m.height) { m[it % m.width, it / m.width].hashCode() } }
        mainClock.advanceTimeBy(5_000)
        val rest = shot()
        shown = false; mainClock.advanceTimeBy(100); shown = true
        mainClock.advanceTimeBy(1_600)
        assertTrue("drawn again for the same song: no glint", rest.contentEquals(shot()))
        reduce = true; song = "next"
        mainClock.advanceTimeBy(1_600)
        assertTrue("reduce motion: no glint", rest.contentEquals(shot()))
    }

    /** A title too long for its room scrolls, except under reduce motion. */
    @Test fun titlesStayStillWhenReduced() {
        for (reduce in listOf(true, false)) runDesktopComposeUiTest(300, 100) {
            mainClock.autoAdvance = false
            setContent { MuvynTheme { androidx.compose.runtime.CompositionLocalProvider(LocalReduceMotion provides reduce) {
                androidx.compose.material3.Text("A very long song title that never fits in this room", maxLines = 1, softWrap = false, modifier = Modifier.testTag("t").width(200.dp).titleMarquee())
            } } }
            fun shot() = onNodeWithTag("t").captureToImage().toPixelMap().let { m -> IntArray(m.width * m.height) { m[it % m.width, it / m.width].hashCode() } }
            mainClock.advanceTimeBy(3_000); val a = shot()
            mainClock.advanceTimeBy(2_000); val b = shot()
            assertEquals("moves: ${!reduce}", reduce, a.contentEquals(b))
        }
    }

    /** The Hi-Res Lossless glint runs once when a song starts, then the label rests; the next song runs it again. */
    @Test fun shinePlaysOnce() = runDesktopComposeUiTest(400, 100) {
        var song by mutableStateOf("s1")
        mainClock.autoAdvance = false
        setContent { MuvynTheme { Box(Modifier.testTag("pill").padding(10.dp)) { QualityPill("Hi-Res Lossless", song) } } }
        fun shot() = onNodeWithTag("pill").captureToImage().toPixelMap().let { m -> IntArray(m.width * m.height) { m[it % m.width, it / m.width].hashCode() } }
        mainClock.advanceTimeBy(1_600)
        val during = shot()
        mainClock.advanceTimeBy(4_000)
        val rest = shot()
        mainClock.advanceTimeBy(1_600)
        assertTrue("still after it ran once", rest.contentEquals(shot()))
        assertFalse(during.contentEquals(rest))
        song = "s2"
        mainClock.advanceTimeBy(1_600)
        assertFalse("runs again for the next song", rest.contentEquals(shot()))
    }
}
