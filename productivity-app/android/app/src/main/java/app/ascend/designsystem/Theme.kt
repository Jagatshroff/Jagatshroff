package app.ascend.designsystem

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.ascend.R

/*
 * Ascend's visual language (see docs/DESIGN_SYSTEM.md): calm, dark first, and
 * precise. A near-black canvas with two tonal surface steps and hairline borders
 * instead of shadows. Purple is the brand and action colour; mint marks progress,
 * blue marks focus and attention, amber is kept for streak milestones and
 * warnings, and red only for errors and destructive actions. Every text colour
 * below, accents included, has at least 4.5:1 contrast (WCAG AA) on the
 * background and surfaces of its theme.
 */

/** The raw design tokens, one set per theme. */
@Immutable
data class AscendPalette(
    val background: Color,
    val surface: Color,
    val surfaceElevated: Color,
    val primary: Color,
    val onPrimary: Color,
    val primaryPressed: Color,
    val mint: Color,
    val onMint: Color,
    val blue: Color,
    val onBlue: Color,
    val amber: Color,
    val onAmber: Color,
    val danger: Color,
    val onDanger: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textMuted: Color,
    val border: Color,
    val overlay: Color,
)

val DarkPalette = AscendPalette(
    background = Color(0xFF0D1117),
    surface = Color(0xFF151B24),
    surfaceElevated = Color(0xFF1C2532),
    primary = Color(0xFF8B7CFF),
    onPrimary = Color(0xFF0D1117),
    primaryPressed = Color(0xFF7565E8),
    mint = Color(0xFF78E6B0),
    onMint = Color(0xFF0D1117),
    blue = Color(0xFF63B3FF),
    onBlue = Color(0xFF0D1117),
    amber = Color(0xFFF3BC65),
    onAmber = Color(0xFF0D1117),
    danger = Color(0xFFF27474),
    onDanger = Color(0xFF0D1117),
    textPrimary = Color(0xFFF4F6FA),
    textSecondary = Color(0xFFA6B0C0),
    textMuted = Color(0xFF818DA0),
    border = Color(0xFF283241),
    overlay = Color(0xFF080B10),
)

val LightPalette = AscendPalette(
    background = Color(0xFFF5F6FA),
    surface = Color(0xFFFFFFFF),
    surfaceElevated = Color(0xFFFFFFFF),
    primary = Color(0xFF6757E8),
    onPrimary = Color(0xFFFFFFFF),
    primaryPressed = Color(0xFF5545CE),
    mint = Color(0xFF127A51),
    onMint = Color(0xFFFFFFFF),
    blue = Color(0xFF1F6FB3),
    onBlue = Color(0xFFFFFFFF),
    amber = Color(0xFF94600F),
    onAmber = Color(0xFFFFFFFF),
    danger = Color(0xFFB83C3C),
    onDanger = Color(0xFFFFFFFF),
    textPrimary = Color(0xFF161B26),
    textSecondary = Color(0xFF606B7C),
    textMuted = Color(0xFF687281),
    border = Color(0xFFE1E5ED),
    overlay = Color(0xFF080B10),
)

private fun AscendPalette.toScheme(dark: Boolean): ColorScheme {
    // Selected chips, cards and nav items sit on a faint purple wash.
    val wash = if (dark) Color(0xFF232046) else Color(0xFFECE9FF)
    val dangerWash = if (dark) Color(0xFF3A1E24) else Color(0xFFFBE7E7)
    val base = if (dark) darkColorScheme() else lightColorScheme()
    return base.copy(
        primary = primary,
        onPrimary = onPrimary,
        primaryContainer = wash,
        onPrimaryContainer = textPrimary,
        inversePrimary = primary,
        // Secondary is progress (mint); tertiary is focus and attention (blue).
        secondary = mint,
        onSecondary = onMint,
        secondaryContainer = if (dark) Color(0xFF173A2E) else Color(0xFFDDF3E8),
        onSecondaryContainer = textPrimary,
        tertiary = blue,
        onTertiary = onBlue,
        tertiaryContainer = if (dark) Color(0xFF15304A) else Color(0xFFDDEBF8),
        onTertiaryContainer = textPrimary,
        background = background,
        onBackground = textPrimary,
        surface = background,
        onSurface = textPrimary,
        surfaceVariant = surfaceElevated,
        onSurfaceVariant = textSecondary,
        surfaceTint = Color.Transparent,
        inverseSurface = textPrimary,
        inverseOnSurface = background,
        error = danger,
        onError = onDanger,
        errorContainer = dangerWash,
        onErrorContainer = textPrimary,
        outline = textMuted,
        outlineVariant = border,
        scrim = overlay,
        surfaceBright = surfaceElevated,
        surfaceDim = background,
        surfaceContainerLowest = background,
        surfaceContainerLow = surface,
        surfaceContainer = surface,
        surfaceContainerHigh = surfaceElevated,
        surfaceContainerHighest = surfaceElevated,
    )
}

private val DarkColors = DarkPalette.toScheme(dark = true)
private val LightColors = LightPalette.toScheme(dark = false)

/** The current theme's tokens, for colours Material roles don't cover (amber, muted text, borders). */
val LocalAscendPalette = staticCompositionLocalOf { DarkPalette }

/** Shorthand: `AscendColors.mint`. */
val AscendColors: AscendPalette
    @Composable get() = LocalAscendPalette.current

/**
 * The seven-day streak: each day of a week-long run takes a deeper shade of mint,
 * and the seventh turns amber, the colour Ascend keeps for milestones.
 * Each entry pairs a fill with the text colour readable on it.
 */
@Immutable
data class StreakDay(val fill: Color, val onFill: Color)

object StreakPalette {
    val light = listOf(
        StreakDay(Color(0xFFDDF3E8), Color(0xFF161B26)), // day 1
        StreakDay(Color(0xFFB8E8D0), Color(0xFF161B26)), // day 2
        StreakDay(Color(0xFF8DD9B5), Color(0xFF161B26)), // day 3
        StreakDay(Color(0xFF5CC596), Color(0xFF161B26)), // day 4
        StreakDay(Color(0xFF2FA874), Color(0xFF0B1A12)), // day 5
        StreakDay(Color(0xFF16885B), Color(0xFFFFFFFF)), // day 6
        StreakDay(Color(0xFFE2A23A), Color(0xFF161B26)), // day 7: amber, a full week
    )
    val dark = listOf(
        StreakDay(Color(0xFF1C3A30), Color(0xFFF4F6FA)),
        StreakDay(Color(0xFF245443), Color(0xFFF4F6FA)),
        StreakDay(Color(0xFF2F7058), Color(0xFFF4F6FA)),
        StreakDay(Color(0xFF4A9D7B), Color(0xFF0D1117)),
        StreakDay(Color(0xFF5FC496), Color(0xFF0D1117)),
        StreakDay(Color(0xFF78E6B0), Color(0xFF0D1117)),
        StreakDay(Color(0xFFF3BC65), Color(0xFF0D1117)), // day 7: amber
    )
    val names = listOf("First day", "Second day", "Third day", "Fourth day", "Fifth day", "Sixth day", "Full week")
}

/** Inter for everything you read. */
val Inter = FontFamily(
    Font(R.font.inter_regular, FontWeight.Normal),
    Font(R.font.inter_medium, FontWeight.Medium),
    Font(R.font.inter_semibold, FontWeight.SemiBold),
    Font(R.font.inter_bold, FontWeight.Bold),
)

/** JetBrains Mono for timers and countdowns, so digits never shift as they tick. */
val JetBrainsMono = FontFamily(
    Font(R.font.jetbrains_mono_medium, FontWeight.Medium),
    Font(R.font.jetbrains_mono_semibold, FontWeight.SemiBold),
)

private fun style(size: Int, weight: FontWeight, line: Int, tracking: Double = 0.0) =
    TextStyle(fontFamily = Inter, fontSize = size.sp, fontWeight = weight, lineHeight = line.sp, letterSpacing = tracking.sp)

/** The design's type scale (display 32, headline 28/22, title 17, body 15/13, label 15/12) mapped onto Material roles. */
val AscendTypography = Typography(
    displayLarge = style(36, FontWeight.Bold, 42, -0.75),
    displayMedium = style(32, FontWeight.Bold, 38, -0.5),
    displaySmall = style(32, FontWeight.Bold, 38, -0.5),
    headlineLarge = style(28, FontWeight.Bold, 34, -0.4),
    headlineMedium = style(28, FontWeight.Bold, 34, -0.4),
    headlineSmall = style(22, FontWeight.SemiBold, 28, -0.2),
    titleLarge = style(22, FontWeight.SemiBold, 28, -0.2),
    titleMedium = style(17, FontWeight.SemiBold, 24, -0.1),
    titleSmall = style(15, FontWeight.SemiBold, 20),
    bodyLarge = style(15, FontWeight.Normal, 22),
    bodyMedium = style(15, FontWeight.Normal, 22),
    bodySmall = style(13, FontWeight.Normal, 18),
    labelLarge = style(15, FontWeight.SemiBold, 20),
    labelMedium = style(12, FontWeight.Medium, 16, 0.1),
    labelSmall = style(12, FontWeight.Medium, 16, 0.1),
)

/** Tabular figures for numbers that change in place (counts, percentages, durations). */
val NumericStyle = TextStyle(fontFeatureSettings = "tnum")

/** The focus timer's large digits. */
val TimerStyle = TextStyle(fontFamily = JetBrainsMono, fontSize = 40.sp, fontWeight = FontWeight.SemiBold, lineHeight = 46.sp, letterSpacing = (-0.8).sp)

/** Small monospaced figures, such as "9 / 14d" on a challenge. */
val MonoLabelStyle = TextStyle(fontFamily = JetBrainsMono, fontSize = 14.sp, fontWeight = FontWeight.Medium, lineHeight = 20.sp)

/** Radii scale with the container: 8 for chips, 12 for buttons and fields, 16 for cards, 24 for sheets. */
private val AscendShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(24.dp),
)

/** The 4 dp grid. Pages use a 16 dp margin. */
@Immutable
data class Spacing(
    val xs: Dp = 4.dp,
    val sm: Dp = 8.dp,
    val md: Dp = 16.dp,
    val lg: Dp = 24.dp,
    val xl: Dp = 32.dp,
    val xxl: Dp = 48.dp,
)

val LocalSpacing = staticCompositionLocalOf { Spacing() }

/** The streak shades for the current light or dark theme. */
val LocalStreakDays = staticCompositionLocalOf { StreakPalette.dark }

/** Dark is Ascend's primary look; Light and Match phone are a setting away. */
enum class ThemeMode { System, Light, Dark }

@Composable
fun AscendTheme(mode: ThemeMode = ThemeMode.Dark, content: @Composable () -> Unit) {
    val dark = when (mode) {
        ThemeMode.System -> isSystemInDarkTheme()
        ThemeMode.Light -> false
        ThemeMode.Dark -> true
    }
    val colors: ColorScheme = if (dark) DarkColors else LightColors
    CompositionLocalProvider(
        LocalSpacing provides Spacing(),
        LocalAscendPalette provides if (dark) DarkPalette else LightPalette,
        LocalStreakDays provides if (dark) StreakPalette.dark else StreakPalette.light,
    ) {
        MaterialTheme(colorScheme = colors, typography = AscendTypography, shapes = AscendShapes, content = content)
    }
}
