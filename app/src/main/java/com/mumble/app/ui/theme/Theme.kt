package com.mumble.app.ui.theme

import androidx.annotation.FontRes
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.mumble.app.R
import com.mumble.app.data.ThemePreference

// Salt Lab's palette, from saltlab.app.
private val Obsidian = Color(0xFF1A1A1A)
private val Night = Color(0xFF0E0E0E)
private val Salt = Color(0xFFF5F4F0)
private val Mist = Color(0xFFE8E4DC)
private val Mineral = Color(0xFF8C8C8C)
private val Signal = Color(0xFF4A90D9)

/** Signal, deep enough for white text to be readable on it. */
private val SignalFill = Color(0xFF3577C2)

private val DarkColors = darkColorScheme(
    primary = Signal,
    onPrimary = Color.White,
    primaryContainer = Color(0xFF13202E),
    onPrimaryContainer = Color(0xFF7BB3E8),
    inversePrimary = Color(0xFF2F6FB8),
    secondary = Mist,
    onSecondary = Night,
    secondaryContainer = Color(0xFF131C26),
    onSecondaryContainer = Salt,
    tertiary = Color(0xFF4ADE80),
    onTertiary = Night,
    background = Night,
    onBackground = Salt,
    surface = Night,
    onSurface = Salt,
    surfaceVariant = Obsidian,
    onSurfaceVariant = Color(0xFF969694),
    surfaceTint = Color.Transparent,
    inverseSurface = Salt,
    inverseOnSurface = Obsidian,
    outline = Color(0xFF6E6E6D),
    outlineVariant = Salt.copy(alpha = 0.09f),
    error = Color(0xFFF87171),
    onError = Night,
    errorContainer = Color(0xFF291616),
    onErrorContainer = Color(0xFFFCA5A5),
    surfaceBright = Color(0xFF262626),
    surfaceDim = Night,
    surfaceContainerLowest = Color(0xFF0A0A0A),
    surfaceContainerLow = Color(0xFF121212),
    surfaceContainer = Color(0xFF151515),
    surfaceContainerHigh = Obsidian,
    surfaceContainerHighest = Color(0xFF232323),
)

private val LightColors = lightColorScheme(
    primary = Color(0xFF2F6FB8),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE0EAF4),
    onPrimaryContainer = Color(0xFF1F548F),
    inversePrimary = Color(0xFF7BB3E8),
    secondary = Color(0xFF55524C),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFE3EBF3),
    onSecondaryContainer = Obsidian,
    tertiary = Color(0xFF1E8E4A),
    onTertiary = Color.White,
    background = Salt,
    onBackground = Obsidian,
    surface = Salt,
    onSurface = Obsidian,
    surfaceVariant = Mist,
    onSurfaceVariant = Color(0xFF65625C),
    surfaceTint = Color.Transparent,
    inverseSurface = Obsidian,
    inverseOnSurface = Salt,
    outline = Color(0xFF85817A),
    outlineVariant = Obsidian.copy(alpha = 0.12f),
    error = Color(0xFFB93838),
    onError = Color.White,
    errorContainer = Color(0xFFF7E3E0),
    onErrorContainer = Color(0xFF8C2323),
    surfaceBright = Color.White,
    surfaceDim = Mist,
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFF9F8F5),
    surfaceContainer = Color(0xFFFCFBF9),
    surfaceContainerHigh = Color(0xFFEFEDE7),
    surfaceContainerHighest = Mist,
)

/** The few brand values Material has no slot for. */
@Immutable
class Brand(val fill: Color, val signal: Color, val signalLight: Color, val dark: Boolean) {
    /** The site's blue headline: a slight lift in tone through the middle of the word. */
    val headline = Brush.linearGradient(listOf(signal, signalLight, signal))
}

private val DarkBrand = Brand(SignalFill, Signal, Color(0xFF7BB3E8), dark = true)
private val LightBrand = Brand(SignalFill, Color(0xFF2F6FB8), Signal, dark = false)
val LocalBrand = staticCompositionLocalOf { DarkBrand }

private val weights = listOf(FontWeight.Normal, FontWeight.Medium, FontWeight.SemiBold, FontWeight.Bold)

private fun variable(@FontRes id: Int) = FontFamily(
    weights.map { Font(id, it, variationSettings = FontVariation.Settings(FontVariation.weight(it.weight))) },
)

private val Display = variable(R.font.space_grotesk)
private val Reading = variable(R.font.inter)
val Mono = variable(R.font.jetbrains_mono)

private fun display(size: TextUnit, line: TextUnit, weight: FontWeight = FontWeight.Bold, tracking: TextUnit = (-0.025).em) =
    TextStyle(fontFamily = Display, fontWeight = weight, fontSize = size, lineHeight = line, letterSpacing = tracking)

private fun reading(size: TextUnit, line: TextUnit, weight: FontWeight = FontWeight.Normal) =
    TextStyle(fontFamily = Reading, fontWeight = weight, fontSize = size, lineHeight = line, letterSpacing = 0.sp)

private val MumbleTypography = Typography(
    displayLarge = display(56.sp, 56.sp, tracking = (-0.04).em),
    displayMedium = display(44.sp, 44.sp, tracking = (-0.035).em),
    displaySmall = display(36.sp, 38.sp, tracking = (-0.03).em),
    headlineLarge = display(32.sp, 36.sp),
    headlineMedium = display(28.sp, 32.sp),
    headlineSmall = display(24.sp, 34.sp, FontWeight.SemiBold, (-0.015).em),
    titleLarge = display(20.sp, 28.sp, FontWeight.SemiBold, (-0.02).em),
    titleMedium = reading(16.sp, 24.sp, FontWeight.Medium),
    titleSmall = reading(14.sp, 20.sp, FontWeight.Medium),
    bodyLarge = reading(16.sp, 26.sp),
    bodyMedium = reading(14.sp, 21.sp),
    bodySmall = reading(12.sp, 18.sp),
    labelLarge = reading(14.sp, 20.sp, FontWeight.Medium),
    labelMedium = reading(12.sp, 16.sp, FontWeight.Medium),
    labelSmall = reading(11.sp, 16.sp, FontWeight.Medium),
)

/** Figures, times and other small facts. */
val MonoText = TextStyle(fontFamily = Mono, fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Normal)

/** The site's section labels: small, blue, monospaced and spaced out. */
val MonoLabel = MonoText.copy(fontSize = 11.sp, letterSpacing = 0.14.em)

private val MumbleShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(24.dp),
)

@Composable
fun isDark(preference: ThemePreference) = when (preference) {
    ThemePreference.SYSTEM -> isSystemInDarkTheme()
    ThemePreference.LIGHT -> false
    ThemePreference.DARK -> true
}

@Composable
fun MumbleTheme(preference: ThemePreference, content: @Composable () -> Unit) {
    val dark = isDark(preference)
    val colors: ColorScheme = if (dark) DarkColors else LightColors
    CompositionLocalProvider(LocalBrand provides if (dark) DarkBrand else LightBrand) {
        MaterialExpressiveTheme(
            colorScheme = colors,
            motionScheme = MotionScheme.standard(),
            shapes = MumbleShapes,
            typography = MumbleTypography,
            content = content,
        )
    }
}
