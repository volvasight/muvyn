package com.volvasight.muvyn.ui

import androidx.compose.ui.graphics.Color
import com.volvasight.muvyn.ui.theme.darkColors
import com.volvasight.muvyn.ui.theme.lightColors
import org.junit.Assert.assertEquals
import org.junit.Test

class ThemeTest {
    @Test fun darkIsDefaultPalette() {
        assertEquals(Color(0xFF101014), darkColors.background)
        assertEquals(Color(0xFFF4F5F7), lightColors.background)
        assertEquals(Color(0xFFC6FF3D), darkColors.primary)
        assertEquals(Color(0xFFFFFFFF), lightColors.onPrimary)
    }

    @Test fun pureBlackKeepsCardsVisibleAndTextReadable() {
        val a = com.volvasight.muvyn.ui.theme.AccentChoice.EMBER.accent!!
        val black = com.volvasight.muvyn.ui.theme.darkColors(a, black = true)
        assertEquals(Color.Black, black.background)
        org.junit.Assert.assertTrue(black.surface != black.background)
        org.junit.Assert.assertTrue(com.volvasight.muvyn.ui.theme.contrastRatio(black.onSurfaceVariant, black.surfaceContainerHigh) >= 4.5)
        assertEquals(com.volvasight.muvyn.ui.theme.darkColors(a).primary, black.primary)
    }
}
