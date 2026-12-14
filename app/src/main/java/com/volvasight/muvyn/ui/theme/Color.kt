package com.volvasight.muvyn.ui.theme

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/** Ember orange, kept as a ready accent choice. */
val Ember = Color(0xFFFF8A3D)
val EmberDeep = Color(0xFFC2410C)
/** MUVYN neon lime (the logo's colour) on deep black: the default accent. [LimeDeep] is its readable shade on light. */
val NeonLime = Color(0xFFC6FF3D)
val LimeDeep = Color(0xFF4D7C0F)
val DeepBlack = Color(0xFF101014)
/** The background of the Muvyn Wrapped story, on either theme. */
val StoryBlack = Color(0xFF0B0B0C)

/** Muted tones for covers that have no image yet. Not part of the interface palette. */
val placeholderTones = listOf(Color(0xFF6D8FB0), Color(0xFF4F6D63), Color(0xFF8A4A5A), Color(0xFF5D5785), Color(0xFF7A5B37))

val darkColors = darkColorScheme(
    background = DeepBlack,
    surface = Color(0xFF17191E),
    surfaceContainer = Color(0xFF17191E),
    surfaceContainerHigh = Color(0xFF1F2228),
    outlineVariant = Color(0xFF1F2228),
    outline = Color(0xFF2A2E35),
    onBackground = Color(0xFFF2F3F5),
    onSurface = Color(0xFFF2F3F5),
    onSurfaceVariant = Color(0xFFA6ADB6),
    primary = NeonLime,
    onPrimary = DeepBlack,
    secondaryContainer = Color(0xFF1F2228),
    onSecondaryContainer = Color(0xFFF2F3F5),
    error = Color(0xFFF2877A),
)

val lightColors = lightColorScheme(
    background = Color(0xFFF4F5F7),
    surface = Color(0xFFFFFFFF),
    surfaceContainer = Color(0xFFFFFFFF),
    surfaceContainerHigh = Color(0xFFE6E8EC),
    outlineVariant = Color(0xFFE1E4E8),
    outline = Color(0xFFC9CDD3),
    onBackground = Color(0xFF15181C),
    onSurface = Color(0xFF15181C),
    onSurfaceVariant = Color(0xFF525A64),
    primary = LimeDeep,
    onPrimary = Color.White,
    secondaryContainer = Color(0xFFE6E8EC),
    onSecondaryContainer = Color(0xFF15181C),
    error = Color(0xFFB3261E),
)

/** The colour schemes with [a] as the accent; [black] swaps the dark greys for true black, cards a step above it. */
fun darkColors(a: Accent, black: Boolean = false) = darkColors.copy(primary = a.dark, onPrimary = onAccent(a.dark)).let {
    if (!black) it else it.copy(
        background = Color.Black, surface = Color(0xFF0E0F12), surfaceContainer = Color(0xFF0E0F12),
        surfaceContainerHigh = Color(0xFF191B20), outlineVariant = Color(0xFF191B20), secondaryContainer = Color(0xFF191B20),
    )
}
fun lightColors(a: Accent) = lightColors.copy(primary = a.light, onPrimary = onAccent(a.light))

/** The "saved on this phone" mark takes the accent. */
@Composable
fun savedMarkColor(): Color = LocalAccent.current.forTheme(isDark())
