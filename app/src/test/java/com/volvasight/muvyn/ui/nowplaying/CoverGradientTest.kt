package com.volvasight.muvyn.ui.nowplaying

import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import androidx.compose.ui.graphics.Color
import com.volvasight.muvyn.ui.theme.contrastRatio
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CoverGradientTest {

    private fun bitmap(left: Int, right: Int): Bitmap {
        val b = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
        for (y in 0 until 64) for (x in 0 until 64) b.setPixel(x, y, if (x < 40) left else right)
        return b
    }

    @Test fun twoDominantHuesBecomeTopAndMidDarkened() {
        // a mostly green cover with a strong red part, like the preview: green on top, red at
        // the middle, sinking to near-black, all dark enough for white text and the lime accent
        val g = coverGradientColors(bitmap(AndroidColor.rgb(90, 130, 60), AndroidColor.rgb(190, 30, 25)))
        assertTrue("top=$g", g.top.green > g.top.red && g.top.green > g.top.blue)
        assertTrue("mid=$g", g.mid.red > g.mid.green && g.mid.red > g.mid.blue)
        assertTrue("bottom=$g", g.bottom.red < .08f && g.bottom.green < .08f && g.bottom.blue < .08f)
        for (c in listOf(g.top, g.mid)) {
            assertTrue("white on $c", contrastRatio(Color.White, c) >= 7.0)
            assertTrue("lime on $c", contrastRatio(Color(0xFFC6FF3D), c) >= 4.5)
        }
    }

    @Test fun oneHueGivesThatHueTwiceDeeperAtTheMiddle() {
        val g = coverGradientColors(bitmap(AndroidColor.rgb(40, 80, 200), AndroidColor.rgb(40, 80, 200)))
        assertTrue("top=$g", g.top.blue > g.top.red && g.top.blue > g.top.green)
        assertTrue("mid=$g", g.mid.blue > g.mid.red && g.mid.blue > g.mid.green)
        assertTrue("mid deeper/brighter than top: $g", g.mid.blue > g.top.blue)
    }

    @Test fun noCoverOrNoColourFallsBackToBlack() {
        val black = CoverGradient(Color(0xFF0D0D10), Color(0xFF0A0A0D), Color(0xFF0A0A0D))
        assertEquals(black, coverGradientColors(null))
        assertEquals(black, coverGradientColors(bitmap(AndroidColor.rgb(128, 128, 128), AndroidColor.rgb(20, 20, 20))))
        assertEquals(black, coverGradientColors(bitmap(AndroidColor.rgb(0, 0, 0), AndroidColor.rgb(245, 245, 245))))
    }
}
