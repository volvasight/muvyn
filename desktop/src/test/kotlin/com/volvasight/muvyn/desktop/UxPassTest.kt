@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.volvasight.muvyn.desktop

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.text.TextLayoutResult
import com.volvasight.muvyn.data.db.toEntity
import com.volvasight.muvyn.data.source.Song
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The desktop UX pass: one playlist row, small text that reads, places big enough to click, no clocks under reduce motion. */
class UxPassTest {
    private fun window(start: Route, prep: suspend (Services) -> Unit = {}, test: ComposeUiTest.() -> Unit) = runDesktopComposeUiTest(1280, 800) {
        val s = ShellTest().services().also { kotlinx.coroutines.runBlocking { prep(it) } }
        setContent { MuvynTheme { App(s, startOn = start) } }
        waitForIdle()
        test()
    }

    private suspend fun playlist(s: Services) {
        val db = s.library.db
        listOf("b", "c").forEach { db.songs().upsert(Song(it, "Song $it", "Kala Biru", 200, null).toEntity()) }
        val p = db.playlists().create("Road trip")
        listOf("a", "b", "c").forEach { db.playlists().addSong(p, it) }
    }

    @Test fun playlistHeaderIsOneRowAndMoreHoldsTheRest() = window(Route.Playlist(1), ::playlist) {
        val ys = listOf("Play all", "Shuffle", "Save 3 songs").map { onNodeWithText(it).fetchSemanticsNode().boundsInRoot.center.y } +
            onNodeWithTag("playlist-more").fetchSemanticsNode().boundsInRoot.center.y
        assertTrue("one row: $ys", ys.all { kotlin.math.abs(it - ys[0]) < 2f })
        listOf("Share", "Mix up your order", "Edit", "Delete").forEach { onNodeWithText(it).assertDoesNotExist() }
        onNodeWithTag("playlist-more").performClick(); waitForIdle()
        val items = listOf("Share", "Mix up your order", "Edit", "Delete").map { onNodeWithText(it).fetchSemanticsNode().boundsInRoot.top }
        assertEquals("in this order, Delete last", items.sorted(), items)
        onNodeWithText("Delete").performClick(); waitForIdle()
        onNodeWithText("Delete this playlist?").assertExists()
    }

    private fun contrast(a: Color, b: Color): Double {
        val (hi, lo) = listOf(a.luminance() + .05, b.luminance() + .05).sortedDescending()
        return hi / lo
    }

    /** The kicker reads 4.5:1 on the window and on Home's picture, whatever the picture: white (dark theme) or black (light) under the left edge's veil. */
    @Test fun kickerAndSmallGreysRead() {
        try {
            for (dark in listOf(true, false)) {
                Palette.dark = dark
                val photo = lerp(if (dark) Color.White else Color.Black, Palette.bg, .8f)
                for (under in listOf(Palette.bg, photo)) assertTrue("kicker, dark=$dark on $under", contrast(KickerInk.compositeOver(under), under) >= 4.5)
                // the times in the bar and Up next, and the day letters
                assertTrue("ink2, dark=$dark", contrast(Palette.ink2, Palette.bg) >= 4.5 && contrast(Palette.ink2, Palette.surface) >= 4.5)
            }
        } finally { Palette.dark = true }
    }

    @Test fun dayLettersAreAtLeast11sp() = window(Route.Home, { s -> s.library.db.listens().insert(com.volvasight.muvyn.data.db.ListenEntity(System.currentTimeMillis(), "a", 120)) }) {
        "MWF".forEach { letter ->
            val layouts = mutableListOf<TextLayoutResult>()
            onAllNodesWithText(letter.toString()).onFirst().fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!(layouts)
            assertTrue("$letter: ${layouts[0].layoutInput.style.fontSize}", layouts[0].layoutInput.style.fontSize.value >= 11f)
        }
    }

    /** A long mix name on a narrow card gets smaller until it fits, instead of being cut short. */
    @Test fun longMixNameFitsWithoutCut() = runDesktopComposeUiTest(600, 300) {
        setContent { MuvynTheme { MixCard("Night", emptyList(), "Your", "Late nights", "10 p.m. – 5 a.m.", wide = false) {} } }
        waitForIdle()
        val layouts = mutableListOf<TextLayoutResult>()
        onNodeWithText("Late nights", useUnmergedTree = true).fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!(layouts)
        assertEquals("cut at ${layouts[0].layoutInput.style.fontSize}", "Late nights".length, layouts[0].getLineEnd(0))
    }

    /** Every button in the player bar is at least 32 by 32. */
    @Test fun playerBarTargetsAreBigEnough() = window(Route.Home) {
        val nodes = onAllNodes(hasClickAction() and hasAnyAncestor(hasTestTag("player-bar"))).fetchSemanticsNodes()
        assertTrue(nodes.size >= 6)
        nodes.forEach { n -> assertTrue("${n.config} is ${n.size}", n.size.width >= 32 && n.size.height >= 32) }
    }

    /** Under reduce motion the bouncing bars and the mix card's drift ask for no frames at all; without it they do. */
    @Test fun noFrameClockUnderReduce() {
        for (reduce in listOf(true, false)) {
            var asked = 0
            val policy = object : androidx.compose.ui.platform.InfiniteAnimationPolicy {
                override suspend fun <R> onInfiniteOperation(block: suspend () -> R): R { asked++; return block() }
            }
            val scene = androidx.compose.ui.ImageComposeScene(600, 300, coroutineContext = kotlinx.coroutines.Dispatchers.Unconfined + policy) {
                MuvynTheme { CompositionLocalProvider(LocalReduceMotion provides reduce) {
                    androidx.compose.foundation.layout.Row { Bars(true); MixCard(null, emptyList(), "Mix", "Evening", "For now", wide = false) {} }
                } }
            }
            repeat(10) { scene.render(it * 50_000_000L) }
            scene.close()
            assertEquals("reduce=$reduce", !reduce, asked > 0)
        }
    }
}
