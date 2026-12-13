package app.ascend.designsystem

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/*
 * Ascend's visual language: white and black, with one orange accent.
 *
 * Following Apple's habits: light first, content leads, one accent colour, and
 * hierarchy carried by type and spacing rather than boxes or glow. Primary
 * actions are black on white (white on black in dark mode); orange marks
 * progress and moments worth noticing (streaks, completions, Premium). Dark
 * mode dims rather than inverts: true black behind, lighter surfaces on top.
 * Every text/background pair below meets WCAG AA contrast.
 */

private object Palette {
    // Light
    val Canvas = Color(0xFFF5F5F7)
    val Card = Color(0xFFFFFFFF)
    val Sunken = Color(0xFFE8E8ED)
    val Ink = Color(0xFF111111)
    val InkMuted = Color(0xFF5E5E63)
    val Line = Color(0xFFD2D2D7)
    val Orange = Color(0xFFFF7A00)
    val OrangeInk = Color(0xFFB54500) // orange for text on white (5.0:1)
    val OrangeSoft = Color(0xFFFFE9D6)
    val Error = Color(0xFFC4141F)
    val ErrorSoft = Color(0xFFFCE1E1)

    // Dark
    val Black = Color(0xFF000000)
    val Night1 = Color(0xFF1C1C1E)
    val Night2 = Color(0xFF2C2C2E)
    val Night3 = Color(0xFF3A3A3C)
    val Snow = Color(0xFFF5F5F7)
    val SnowMuted = Color(0xFFA1A1A6)
    val NightLine = Color(0xFF38383A)
    val OrangeBright = Color(0xFFFF8A1F)
    val OrangeNight = Color(0xFF3D2008)
    val ErrorLight = Color(0xFFFF6B6B)
    val ErrorNight = Color(0xFF4A1416)
}

private val LightColors = lightColorScheme(
    primary = Palette.Ink,
    onPrimary = Color.White,
    primaryContainer = Palette.Sunken,
    onPrimaryContainer = Palette.Ink,
    secondary = Palette.Orange,
    onSecondary = Palette.Ink,
    secondaryContainer = Palette.OrangeSoft,
    onSecondaryContainer = Color(0xFF4A1D00),
    tertiary = Palette.OrangeInk,
    onTertiary = Color.White,
    background = Palette.Canvas,
    onBackground = Palette.Ink,
    surface = Palette.Canvas,
    onSurface = Palette.Ink,
    surfaceVariant = Palette.Sunken,
    onSurfaceVariant = Palette.InkMuted,
    surfaceContainerLowest = Palette.Card,
    surfaceContainerLow = Palette.Card,
    surfaceContainer = Palette.Card,
    surfaceContainerHigh = Color(0xFFF0F0F3),
    surfaceContainerHighest = Palette.Sunken,
    outline = Color(0xFF86868B),
    outlineVariant = Palette.Line,
    error = Palette.Error,
    onError = Color.White,
    errorContainer = Palette.ErrorSoft,
    onErrorContainer = Color(0xFF5C0A0F),
)

private val DarkColors = darkColorScheme(
    primary = Palette.Snow,
    onPrimary = Palette.Black,
    primaryContainer = Palette.Night3,
    onPrimaryContainer = Palette.Snow,
    secondary = Palette.OrangeBright,
    onSecondary = Palette.Black,
    secondaryContainer = Palette.OrangeNight,
    onSecondaryContainer = Color(0xFFFFD9B8),
    tertiary = Palette.OrangeBright,
    onTertiary = Palette.Black,
    background = Palette.Black,
    onBackground = Palette.Snow,
    surface = Palette.Black,
    onSurface = Palette.Snow,
    surfaceVariant = Palette.Night2,
    onSurfaceVariant = Palette.SnowMuted,
    surfaceContainerLowest = Palette.Black,
    surfaceContainerLow = Palette.Night1,
    surfaceContainer = Palette.Night1,
    surfaceContainerHigh = Palette.Night2,
    surfaceContainerHighest = Palette.Night3,
    outline = Color(0xFF8E8E93),
    outlineVariant = Palette.NightLine,
    error = Palette.ErrorLight,
    onError = Palette.Black,
    errorContainer = Palette.ErrorNight,
    onErrorContainer = Color(0xFFFFD6D6),
)

/**
 * The seven-day streak: each day of a week-long run has its own shade, climbing
 * from pale grey through black (white in dark mode) to full orange on day seven.
 * Each entry pairs a fill with the text colour readable on it.
 */
@Immutable
data class StreakDay(val fill: Color, val onFill: Color)

object StreakPalette {
    val light = listOf(
        StreakDay(Color(0xFFE8E8ED), Color(0xFF111111)), // day 1
        StreakDay(Color(0xFFC7C7CC), Color(0xFF111111)), // day 2
        StreakDay(Color(0xFF8E8E93), Color(0xFF111111)), // day 3
        StreakDay(Color(0xFF111111), Color(0xFFFFFFFF)), // day 4: black, the turn
        StreakDay(Color(0xFFFFC08A), Color(0xFF111111)), // day 5
        StreakDay(Color(0xFFFF9A3D), Color(0xFF111111)), // day 6
        StreakDay(Color(0xFFFF7A00), Color(0xFF111111)), // day 7: full orange
    )
    val dark = listOf(
        StreakDay(Color(0xFF2C2C2E), Color(0xFFF5F5F7)),
        StreakDay(Color(0xFF48484A), Color(0xFFF5F5F7)),
        StreakDay(Color(0xFF8E8E93), Color(0xFF000000)),
        StreakDay(Color(0xFFF5F5F7), Color(0xFF000000)), // day 4: white, the turn
        StreakDay(Color(0xFF9A4A0C), Color(0xFFFFFFFF)),
        StreakDay(Color(0xFFD96A0E), Color(0xFF000000)),
        StreakDay(Color(0xFFFF8A1F), Color(0xFF000000)),
    )
    val names = listOf("First day", "Second day", "Third day", "Fourth day", "Fifth day", "Sixth day", "Full week")
}

private val Base = Typography()

/** A calm, editorial type scale: tight headlines, roomy body text. */
val AscendTypography = Typography(
    displaySmall = Base.displaySmall.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-0.5).sp),
    headlineLarge = Base.headlineLarge.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-0.4).sp),
    headlineMedium = Base.headlineMedium.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-0.3).sp),
    headlineSmall = Base.headlineSmall.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-0.2).sp),
    titleLarge = Base.titleLarge.copy(fontWeight = FontWeight.SemiBold),
    titleMedium = Base.titleMedium.copy(fontWeight = FontWeight.SemiBold, letterSpacing = 0.sp),
    titleSmall = Base.titleSmall.copy(fontWeight = FontWeight.SemiBold, letterSpacing = 0.sp),
    bodyLarge = Base.bodyLarge.copy(lineHeight = 24.sp, letterSpacing = 0.sp),
    bodyMedium = Base.bodyMedium.copy(lineHeight = 21.sp, letterSpacing = 0.sp),
    labelLarge = Base.labelLarge.copy(fontWeight = FontWeight.Medium, letterSpacing = 0.sp),
    labelMedium = Base.labelMedium.copy(letterSpacing = 0.sp),
)

/** Tabular figures for numbers that change in place (timers, counts). */
val NumericStyle = TextStyle(fontFamily = FontFamily.Default, fontFeatureSettings = "tnum")

private val AscendShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

@Immutable
data class Spacing(
    val xs: androidx.compose.ui.unit.Dp = 4.dp,
    val sm: androidx.compose.ui.unit.Dp = 8.dp,
    val md: androidx.compose.ui.unit.Dp = 16.dp,
    val lg: androidx.compose.ui.unit.Dp = 24.dp,
    val xl: androidx.compose.ui.unit.Dp = 32.dp,
    val xxl: androidx.compose.ui.unit.Dp = 48.dp,
)

val LocalSpacing = staticCompositionLocalOf { Spacing() }

/** The streak shades for the current light or dark theme. */
val LocalStreakDays = staticCompositionLocalOf { StreakPalette.light }

enum class ThemeMode { System, Light, Dark }

@Composable
fun AscendTheme(mode: ThemeMode = ThemeMode.System, content: @Composable () -> Unit) {
    val dark = when (mode) {
        ThemeMode.System -> isSystemInDarkTheme()
        ThemeMode.Light -> false
        ThemeMode.Dark -> true
    }
    val colors: ColorScheme = if (dark) DarkColors else LightColors
    androidx.compose.runtime.CompositionLocalProvider(
        LocalSpacing provides Spacing(),
        LocalStreakDays provides if (dark) StreakPalette.dark else StreakPalette.light,
    ) {
        MaterialTheme(colorScheme = colors, typography = AscendTypography, shapes = AscendShapes, content = content)
    }
}
