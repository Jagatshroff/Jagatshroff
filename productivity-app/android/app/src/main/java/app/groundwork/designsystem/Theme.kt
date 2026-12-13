package app.groundwork.designsystem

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
 * Groundwork's visual language: warm paper and ink, one grounded accent (moss)
 * and one warm secondary (clay). No gradients or glow; hierarchy comes from
 * type, spacing and a few quiet surfaces. Every text/background pair below
 * meets WCAG AA contrast.
 */

private object Palette {
    val Paper = Color(0xFFF6F3EC)
    val PaperRaised = Color(0xFFFFFDF8)
    val PaperSunken = Color(0xFFECE7DC)
    val Ink = Color(0xFF1E1F1C)
    val InkMuted = Color(0xFF55574F)
    val Line = Color(0xFFD9D3C5)
    val Moss = Color(0xFF3B6448)
    val MossDeep = Color(0xFF2A4934)
    val MossSoft = Color(0xFFDDE8DD)
    val Clay = Color(0xFF9C5430)
    val ClaySoft = Color(0xFFF3E0D4)
    val Error = Color(0xFFA8322D)
    val ErrorSoft = Color(0xFFF7DEDB)

    val Night = Color(0xFF141613)
    val NightRaised = Color(0xFF1D201C)
    val NightSunken = Color(0xFF0F110E)
    val Bone = Color(0xFFE9E6DD)
    val BoneMuted = Color(0xFFA9AA9F)
    val NightLine = Color(0xFF34382F)
    val MossLight = Color(0xFF8DB997)
    val MossNight = Color(0xFF233428)
    val ClayLight = Color(0xFFE3A07A)
    val ClayNight = Color(0xFF3E2619)
    val ErrorLight = Color(0xFFF1A29B)
    val ErrorNight = Color(0xFF4A1C19)
}

private val LightColors = lightColorScheme(
    primary = Palette.Moss,
    onPrimary = Color.White,
    primaryContainer = Palette.MossSoft,
    onPrimaryContainer = Palette.MossDeep,
    secondary = Palette.Clay,
    onSecondary = Color.White,
    secondaryContainer = Palette.ClaySoft,
    onSecondaryContainer = Color(0xFF4F2711),
    tertiary = Palette.MossDeep,
    background = Palette.Paper,
    onBackground = Palette.Ink,
    surface = Palette.Paper,
    onSurface = Palette.Ink,
    surfaceVariant = Palette.PaperSunken,
    onSurfaceVariant = Palette.InkMuted,
    surfaceContainerLowest = Palette.PaperRaised,
    surfaceContainerLow = Palette.PaperRaised,
    surfaceContainer = Color(0xFFF1EDE4),
    surfaceContainerHigh = Palette.PaperSunken,
    surfaceContainerHighest = Color(0xFFE5DFD2),
    outline = Color(0xFF8A8679),
    outlineVariant = Palette.Line,
    error = Palette.Error,
    onError = Color.White,
    errorContainer = Palette.ErrorSoft,
    onErrorContainer = Color(0xFF5C1410),
)

private val DarkColors = darkColorScheme(
    primary = Palette.MossLight,
    onPrimary = Color(0xFF0F2416),
    primaryContainer = Palette.MossNight,
    onPrimaryContainer = Color(0xFFC6E2CB),
    secondary = Palette.ClayLight,
    onSecondary = Color(0xFF3A1A08),
    secondaryContainer = Palette.ClayNight,
    onSecondaryContainer = Color(0xFFF6D3BF),
    tertiary = Palette.MossLight,
    background = Palette.Night,
    onBackground = Palette.Bone,
    surface = Palette.Night,
    onSurface = Palette.Bone,
    surfaceVariant = Palette.NightRaised,
    onSurfaceVariant = Palette.BoneMuted,
    surfaceContainerLowest = Palette.NightSunken,
    surfaceContainerLow = Palette.NightRaised,
    surfaceContainer = Color(0xFF20231F),
    surfaceContainerHigh = Color(0xFF262925),
    surfaceContainerHighest = Color(0xFF2E322C),
    outline = Color(0xFF7D7F74),
    outlineVariant = Palette.NightLine,
    error = Palette.ErrorLight,
    onError = Color(0xFF3B0907),
    errorContainer = Palette.ErrorNight,
    onErrorContainer = Color(0xFFF9D6D2),
)

private val Base = Typography()

/** A calm, editorial type scale: tight headlines, roomy body text. */
val GroundworkTypography = Typography(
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

private val GroundworkShapes = Shapes(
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

enum class ThemeMode { System, Light, Dark }

@Composable
fun GroundworkTheme(mode: ThemeMode = ThemeMode.System, content: @Composable () -> Unit) {
    val dark = when (mode) {
        ThemeMode.System -> isSystemInDarkTheme()
        ThemeMode.Light -> false
        ThemeMode.Dark -> true
    }
    val colors: ColorScheme = if (dark) DarkColors else LightColors
    androidx.compose.runtime.CompositionLocalProvider(LocalSpacing provides Spacing()) {
        MaterialTheme(colorScheme = colors, typography = GroundworkTypography, shapes = GroundworkShapes, content = content)
    }
}
