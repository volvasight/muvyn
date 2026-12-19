package com.volvasight.muvyn.ui.nowplaying

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.hypot

class VinylTest {
    // a phone's full screen: 411 dp wide, 891 dp tall
    private val geo = vinylGeometry(411f, 891f)

    @Test fun theDeckIsSizedLikeSonorasButMirroredRightWithAShorterArm() {
        // the deck across the top, the disc 1.22 widths across with its centre at 83% — the
        // mirror of the old left-hand deck, same size, same height
        assertEquals(1.28f * 411f, geo.deckHeight, .01f)
        assertEquals(1.22f * 411f, geo.radius * 2, .01f)
        assertEquals(.83f * 411f, geo.center.x, .01f)
        assertEquals(geo.deckHeight / 2, geo.center.y, .01f)
        // right side off screen, left rim near 22% of the width, bottom near 59% of the height
        assertTrue(geo.center.x + geo.radius > 411f)
        assertTrue(geo.center.x - geo.radius in 411f * .20f..411f * .24f)
        assertTrue(geo.center.y + geo.radius in 891f * .56f..891f * .61f)
        // the cover label is 54% of the disc across, its right side cropped by the screen edge
        assertEquals(.54f * geo.radius * 2, geo.labelRadius * 2, .01f)
        assertTrue(geo.center.x - geo.labelRadius > 0f)
        assertTrue(geo.center.x + geo.labelRadius > 411f)
        // the much shorter tonearm pivots at 15% across and 13% down the deck — up in the
        // corner — about 24% of the deck long, less than half the 56% arm before it, so its
        // needle reaches only the upper grooves; its base stays clear of the disc's rim
        assertEquals(.15f * 411f, geo.pivot.x, .01f)
        assertEquals(.13f * geo.deckHeight, geo.pivot.y, .01f)
        assertEquals(.24f * geo.deckHeight, geo.armLength, 1f)
        assertTrue(geo.armLength < .56f * geo.deckHeight / 2)
        assertTrue(hypot(geo.pivot.x - geo.center.x, geo.pivot.y - geo.center.y) > geo.radius * 1.15f)
        assertEquals(82f, geo.armRest, .001f)
        assertEquals(75f, geo.armPlay, .001f)
        assertEquals(15f, geo.armWalk, .001f)
    }

    @Test fun turnedSidewaysTheDiscStandsNearlyFullHeightWithAShortLeftArm() {
        // the left pane the deck is given sideways on Kyra's phone, 481x411 (54% of the
        // width, the panel taking the rest): the disc nearly full height, the arm short
        // down its left side from a pivot well inside the screen — Kyra: the needle sat
        // at the very edge before
        val wide = vinylGeometry(481f, 411f)
        assertEquals(411f, wide.deckHeight, .01f)
        assertEquals(.94f * 411f, wide.radius * 2, .5f)
        assertEquals(.46f * 481f, wide.center.x, .01f)
        assertEquals(411f / 2, wide.center.y, .01f)
        // clear of the pane's right edge, where the words begin
        assertTrue(wide.center.x + wide.radius < 481f)
        assertEquals(.20f * 481f, wide.pivot.x, .01f)
        assertEquals(.12f * 411f, wide.pivot.y, .01f)
        // a short arm, about a quarter of the height — Kyra: not long, touching the left only
        assertEquals(.26f * 411f, wide.armLength, .5f)
        assertEquals(-16f, wide.armRest, .001f)
        assertEquals(-10f, wide.armPlay, .001f)
        assertEquals(-5f, wide.armWalk, .001f)
        // the needle rides the left grooves naturally, outer at rest and walking in,
        // never at the screen's edge, never across the top, never on the label
        val rest = vinylNeedle(wide.armRest, wide)
        assertTrue(hypot(rest.x - wide.center.x, rest.y - wide.center.y) in wide.radius * .82f..wide.radius * .87f)
        var lastGroove = Float.MAX_VALUE
        for (p in listOf(0f, .5f, 1f)) {
            val groove = vinylGrooveRadius(p, wide)
            assertTrue(groove in wide.radius * .72f..wide.radius * .81f)
            assertTrue(groove < lastGroove); lastGroove = groove
            val needle = vinylNeedle(vinylArmAngle(p, wide), wide)
            assertTrue(needle.x > 60f && needle.x < wide.center.x)
            assertTrue(groove > wide.labelRadius * 1.3f)
        }
    }

    @Test fun theNeedleWalksTheUpperGroovesFromTheOuterGrooveInward() {
        // at rest the needle sits on the outer groove up at about 10:40 on the record; playing,
        // it walks in along the top — never down the middle-left where the longer arm reached,
        // never off the disc, and nowhere near the label
        val rest = vinylNeedle(geo.armRest, geo)
        fun groove(n: VinylPoint) = hypot(n.x - geo.center.x, n.y - geo.center.y)
        assertTrue(groove(rest) in geo.radius * .92f..geo.radius * .95f)
        val start = vinylNeedle(vinylArmAngle(0f, geo), geo)
        val middle = vinylNeedle(vinylArmAngle(.5f, geo), geo)
        val end = vinylNeedle(vinylArmAngle(1f, geo), geo)
        assertTrue(groove(start) in geo.radius * .89f..geo.radius * .91f)
        assertTrue(groove(end) in geo.radius * .85f..geo.radius * .87f)
        assertEquals(vinylGrooveRadius(0f, geo), groove(start), .5f)
        assertTrue(groove(rest) > groove(start) && groove(start) > groove(middle) && groove(middle) > groove(end))
        // the needle visibly travels as the song plays, up in the record's top-left quadrant
        assertTrue(hypot(end.x - start.x, end.y - start.y) > 25f)
        for (n in listOf(rest, start, middle, end)) {
            assertEquals(geo.armLength, hypot(n.x - geo.pivot.x, n.y - geo.pivot.y), .5f)
            assertTrue(n.x > geo.pivot.x && n.y > geo.pivot.y)
            assertTrue(n.x in 0f..411f && n.y in 0f..891f)
            assertTrue(groove(n) <= geo.radius)
            // above and left of the centre, in the top stretch of the screen — about
            // 10 to 11 o'clock, not the middle-left
            assertTrue(n.x < geo.center.x && n.y < geo.center.y)
            assertTrue(n.y < geo.deckHeight * .3f)
        }
        // and it never walks onto the label itself
        assertTrue(groove(end) > geo.labelRadius * 1.4f)
    }

    @Test fun aShorterScreenKeepsTheShortNeedleOnTheGroove() {
        // decks proportioned differently (the disc capped by the deck height) still land the
        // needle on the upper groove at rest and through the song, never floating off the disc
        for ((w, h) in listOf(360f to 640f, 480f to 800f)) {
            val g = vinylGeometry(w, h)
            val rest = vinylNeedle(g.armRest, g)
            assertTrue(hypot(rest.x - g.center.x, rest.y - g.center.y) <= g.radius)
            for (p in listOf(0f, .5f, 1f)) {
                assertTrue(vinylGrooveRadius(p, g) in g.labelRadius * 1.4f..g.radius)
            }
        }
    }

    @Test fun theArmAngleEasesFifteenDegreesBackAndClamps() {
        assertEquals(75f, vinylArmAngle(0f, geo), .001f)
        assertEquals(67.5f, vinylArmAngle(.5f, geo), .001f)
        assertEquals(60f, vinylArmAngle(1f, geo), .001f)
        // past either end of the song the needle stays on the first or last groove
        assertEquals(vinylArmAngle(0f, geo), vinylArmAngle(-2f, geo), .001f)
        assertEquals(vinylArmAngle(1f, geo), vinylArmAngle(3f, geo), .001f)
    }

    @Test fun progressIsClampedAndRadioSitsAtTheStart() {
        assertEquals(0f, vinylProgress(0, 200_000), .001f)
        assertEquals(.5f, vinylProgress(100_000, 200_000), .001f)
        assertEquals(1f, vinylProgress(400_000, 200_000), .001f)
        assertEquals(0f, vinylProgress(-5_000, 200_000), .001f)
        assertEquals(0f, vinylProgress(50_000, 0), .001f)
    }

    @Test fun playingSpinsUpToFifteenDegreesASecondAndPausingCoastsToRest() {
        var spin = VinylSpin()
        repeat(120) { spin = advanceVinylSpin(spin, playing = true, dtMs = 16f) }
        assertEquals(15f, VINYL_FULL_SPEED, .001f)
        assertEquals(VINYL_FULL_SPEED, spin.speedDegPerSec, .001f)
        val atPause = spin.angleDeg
        var coasted = 0f
        repeat(240) {
            val next = advanceVinylSpin(spin, playing = false, dtMs = 16f)
            coasted += (next.angleDeg - spin.angleDeg + 360f) % 360f
            spin = next
        }
        assertEquals(0f, spin.speedDegPerSec, .001f)
        // it travelled a few degrees while coasting, and never went backwards
        assertTrue(coasted in 2f..12f)
        assertTrue(spin.angleDeg != atPause)
    }

    @Test fun resumingContinuesFromTheCoastedAngleWithoutJumping() {
        var spin = VinylSpin(angleDeg = 200f, speedDegPerSec = VINYL_FULL_SPEED)
        repeat(30) { spin = advanceVinylSpin(spin, playing = false, dtMs = 16f) }
        val resumed = advanceVinylSpin(spin, playing = true, dtMs = 16f)
        val moved = (resumed.angleDeg - spin.angleDeg + 360f) % 360f
        // one frame's worth of turn at most, from exactly where the coast left it
        assertTrue(moved in 0f..(VINYL_FULL_SPEED * .016f + .01f))
        assertTrue(resumed.speedDegPerSec > spin.speedDegPerSec)
    }

    @Test fun reducedMotionHoldsTheLabelStill() {
        val spin = VinylSpin(angleDeg = 123f, speedDegPerSec = VINYL_FULL_SPEED)
        val held = advanceVinylSpin(spin, playing = true, dtMs = 16f, reducedMotion = true)
        assertEquals(123f, held.angleDeg, .001f)
        assertEquals(0f, held.speedDegPerSec, .001f)
    }

    @Test fun aLongFrameGapDoesNotTeleportTheLabel() {
        val spin = VinylSpin(angleDeg = 10f, speedDegPerSec = VINYL_FULL_SPEED)
        val next = advanceVinylSpin(spin, playing = true, dtMs = 60_000f)
        assertTrue(next.angleDeg - spin.angleDeg <= VINYL_FULL_SPEED * .1f + .01f)
    }
    @Test fun theBlockUnderTheRecordMovesDownClearOfItsBottomEdge() {
        // 411x891 with the block measuring 366 dp: the cover height's top (515) leaves the title 2 dp
        // under the disc's bottom edge (513.75); the shared block shifts down into the slack and the
        // bottom padding until it is 20 dp clear, gaps untouched, tools row still on screen
        val layout = vinylBodyLayout(411f, 891f, 366f, 0f)
        assertEquals(18.75f, layout.shiftDp, .01f)
        assertEquals(0f, layout.reclaimDp, .01f)
        val discBottom = geo.center.y + geo.radius
        assertEquals(discBottom + VINYL_BODY_GAP_DP, 515f + layout.shiftDp, .01f)
        // the tools row's bottom keeps at least 6 dp above the screen's bottom edge
        assertTrue(515f + layout.shiftDp + 366f - 20f <= 891f - 6f)
    }

    @Test fun aShortScreenTightensTheGapsInsteadOfPushingControlsOff() {
        // the same phone with a 24 dp navigation inset in the measure (390): the inner gaps
        // tighten by the overrun — button sizes never change — and the title still lands 20 dp
        // clear with the tools row 6 dp above the bottom
        val layout = vinylBodyLayout(411f, 891f, 390f, 0f)
        assertEquals(18.75f, layout.reclaimDp, .01f)
        assertTrue(layout.gapFraction in 0f..1f)
        assertEquals(10f - 8f * layout.gapFraction, vinylGapDp(10f, 2f, layout), .01f)
        assertEquals(16f - 12f * layout.gapFraction, vinylGapDp(16f, 4f, layout), .01f)
        val titleTop = layout.titleTopDp
        assertEquals(geo.center.y + geo.radius + VINYL_BODY_GAP_DP, titleTop, .01f)
        assertTrue(titleTop + (390f - layout.reclaimDp) - 20f <= 891f - 6f)
        // re-measuring with the tightened gaps gives the same layout back, no oscillation
        assertEquals(layout, vinylBodyLayout(411f, 891f, 390f - layout.reclaimDp, layout.reclaimDp))
    }

    @Test fun aVeryShortScreenGivesUpTheGapBeforeTheControls() {
        // 360x800: even with the gaps fully tightened the shared top would push the tools row
        // off the bottom, so the title gives up a little of its place — controls stay on screen
        val layout = vinylBodyLayout(360f, 800f, 390f, 0f)
        assertEquals(VINYL_BODY_MAX_RECLAIM_DP, layout.reclaimDp, .01f)
        val titleTop = layout.titleTopDp
        assertEquals(462f, titleTop, .01f)
        assertTrue(titleTop + (390f - layout.reclaimDp) - 20f <= 800f - 6f)
        assertEquals(layout, vinylBodyLayout(360f, 800f, 390f - layout.reclaimDp, layout.reclaimDp))
    }

    @Test fun coverVinylAndPosterShareTheOneBlockTop() {
        // the same phone in the three layouts: Cover and Vinyl measure a 366 dp block, Poster's
        // taller lyric preview makes it 390 — each layout's own measure goes through the one
        // placement, the poster's gaps tightening to absorb its preview, and the title row
        // lands at the same top in all three, 20 dp clear of the disc's bottom edge, with the
        // tools row on screen every time
        // the top is a function of the screen alone: whatever body a layout measures, the
        // same screen hands back the same top — identical by construction, not by the
        // measures happening to normalise to the same number
        fun titleTop(bodyDp: Float, heightDp: Float = 891f, navInsetDp: Float = 0f): Pair<Float, VinylBodyLayout> {
            val layout = vinylBodyLayout(411f, heightDp, bodyDp, 0f, navInsetDp = navInsetDp)
            return layout.titleTopDp to layout
        }
        val (coverTop, cover) = titleTop(366f)
        val (posterTop, poster) = titleTop(390f)
        assertEquals(geo.center.y + geo.radius + VINYL_BODY_GAP_DP, coverTop, .01f)
        assertEquals(coverTop, posterTop, .01f)
        assertEquals(0f, cover.reclaimDp, .01f)
        assertTrue(poster.reclaimDp > cover.reclaimDp)
        assertTrue(coverTop + 366f - 20f <= 891f - 6f)
        assertTrue(posterTop + (390f - poster.reclaimDp) - 20f <= 891f - 6f)
        // with a 24 dp navigation inset inside both measures (390 / 414) the top gives up the
        // same 4.75 dp in both layouts — figured from the poster's taller block either way —
        // the poster's gaps tighten fully to absorb its preview plus the inset, and the tools
        // row stays above the inset: this is the measure the phone actually reports
        val (coverNavTop, _) = titleTop(390f, navInsetDp = 24f)
        val (posterNavTop, posterNav) = titleTop(414f, navInsetDp = 24f)
        assertEquals(529f, coverNavTop, .01f)
        assertEquals(coverNavTop, posterNavTop, .01f)
        assertEquals(VINYL_BODY_MAX_RECLAIM_DP, posterNav.reclaimDp, .01f)
        assertTrue(posterNavTop + (414f - posterNav.reclaimDp) - 20f - 24f <= 891f - 24f)
        // and in the shorter window the page actually gets once the system bars are taken out
        // of the display (843 of the 891): the top gives up more, but the same in both layouts,
        // the poster's gaps fully tightened and its tools row still on screen — figuring the
        // give-up from each layout's own measure is what moved the poster's title up alone here
        val (coverShortTop, _) = titleTop(366f, heightDp = 843f)
        val (posterShortTop, posterShort) = titleTop(390f, heightDp = 843f)
        assertEquals(505f, coverShortTop, .01f)
        assertEquals(coverShortTop, posterShortTop, .01f)
        assertEquals(VINYL_BODY_MAX_RECLAIM_DP, posterShort.reclaimDp, .01f)
        assertTrue(posterShortTop + (390f - posterShort.reclaimDp) - 20f <= 843f - 6f)
        // a tall phone (412x960) too: the title clears the disc by the same 20 dp in both
        // measures, where the poster's 61% hero would otherwise run over it
        val tallGeo = vinylGeometry(412f, 960f)
        for (bodyDp in listOf(366f, 390f, 0f)) {
            val layout = vinylBodyLayout(412f, 960f, bodyDp, 0f)
            assertEquals(tallGeo.center.y + tallGeo.radius + VINYL_BODY_GAP_DP, layout.titleTopDp, .01f)
        }
    }

    @Test fun aShortPhoneWithLargeTextStillFitsTheWholeBlock() {
        // 360x640 at font scale 1.3: the block's words stand taller (Cover with a note about
        // 417, Poster's preview about 442) while its buttons do not, and the gaps alone cannot
        // absorb that — the shared top itself gives up more, figured from the font scale (the
        // same in every layout), so the top stays identical across layouts and the tools row
        // still lands on screen
        val cover = vinylBodyLayout(360f, 640f, 417f, 0f, fontScale = 1.3f)
        val poster = vinylBodyLayout(360f, 640f, 442f, 0f, fontScale = 1.3f)
        assertEquals(cover.titleTopDp, poster.titleTopDp, .01f)
        assertTrue(cover.titleTopDp + (417f - cover.reclaimDp) - 20f <= 640f - 6f)
        assertTrue(poster.titleTopDp + (442f - poster.reclaimDp) - 20f <= 640f - 6f)
        // and the title still clears the header at the top of the artwork
        assertTrue(cover.titleTopDp > 120f)
        // normal text on the same phone keeps the higher top the constant alone gives
        assertTrue(vinylBodyLayout(360f, 640f, 366f, 0f).titleTopDp > cover.titleTopDp)
    }

    @Test fun noMeasureYetNoShift() {
        // unmeasured, the block already sits at its shared top — the usual measure stands in —
        // and the gaps settle once it measures
        val unmeasured = vinylBodyLayout(411f, 891f, 0f, 0f)
        assertEquals(18.75f, unmeasured.shiftDp, .01f)
        assertEquals(0f, unmeasured.reclaimDp, .01f)
        assertEquals(geo.center.y + geo.radius + VINYL_BODY_GAP_DP, unmeasured.titleTopDp, .01f)
        // a taller phone with slack to spare shifts by the slack alone, gaps and padding intact
        val layout = vinylBodyLayout(411f, 914f, 390f, 0f)
        assertEquals(0f, layout.reclaimDp, .01f)
        assertTrue(layout.shiftDp > 0f)
    }
}
