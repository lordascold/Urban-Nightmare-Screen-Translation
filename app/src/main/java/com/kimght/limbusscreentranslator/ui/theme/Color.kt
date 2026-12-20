package com.kimght.limbusscreentranslator.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color

// The palette is read through getters so every screen follows AppTheme.light at once
// (AppTheme.light is Compose state, so reads during composition recompose on change).
private fun pick(dark: Long, light: Long): Color = Color(if (AppTheme.light) light else dark)

val Limbus50: Color get() = pick(0xFFFBF8EB, 0xFF3B1B0D)
val Limbus100: Color get() = pick(0xFFF7EDCA, 0xFF4A2412)
val Limbus200: Color get() = pick(0xFFF0DA98, 0xFF66361D)
val Limbus300: Color get() = pick(0xFFE8BD5C, 0xFF8A4A16)
val Limbus400: Color get() = pick(0xFFDFA330, 0xFFA65E12)
val Limbus500: Color get() = pick(0xFFCF8D23, 0xFF9C5A14)
val Limbus600: Color get() = pick(0xFFB36D1B, 0xFFB07A3A)
val Limbus700 = Color(0xFF94511A)
val Limbus800 = Color(0xFF773F1C)
val Limbus900 = Color(0xFF66361D)
val Limbus950 = Color(0xFF3B1B0D)

val BgBackground: Color get() = pick(0xFF0E0E11, 0xFFF6F1E7)

val Danger = Color(0xFFCF3723)

val DangerBright: Color get() = pick(0xFFE57F6E, 0xFFB3301E)

val Hairline: Color get() = Limbus600.copy(alpha = if (AppTheme.light) 0.40f else 0.30f)

val HairlineStrong: Color get() = Limbus600.copy(alpha = if (AppTheme.light) 0.65f else 0.50f)

val InsetBg: Color get() = pick(0xFF17171C, 0xFFEDE4D3)

fun limbusColorScheme(): ColorScheme = if (AppTheme.light) {
    lightColorScheme(
        primary = Limbus500, onPrimary = BgBackground,
        primaryContainer = Limbus600, onPrimaryContainer = Limbus50,
        secondary = Limbus400, onSecondary = BgBackground,
        tertiary = Limbus300, onTertiary = BgBackground,
        background = BgBackground, onBackground = Limbus200,
        surface = BgBackground, onSurface = Limbus200,
        surfaceVariant = BgBackground, onSurfaceVariant = Limbus200,
        surfaceContainer = BgBackground, surfaceContainerHigh = BgBackground,
        outline = Limbus500, outlineVariant = Hairline,
        error = Danger, onError = Color.White,
    )
} else {
    darkColorScheme(
        primary = Limbus500, onPrimary = BgBackground,
        primaryContainer = Limbus600, onPrimaryContainer = Limbus50,
        secondary = Limbus400, onSecondary = BgBackground,
        tertiary = Limbus300, onTertiary = BgBackground,
        background = BgBackground, onBackground = Limbus200,
        surface = BgBackground, onSurface = Limbus200,
        surfaceVariant = BgBackground, onSurfaceVariant = Limbus200,
        surfaceContainer = BgBackground, surfaceContainerHigh = BgBackground,
        outline = Limbus500, outlineVariant = Hairline,
        error = Danger, onError = Limbus50,
    )
}
