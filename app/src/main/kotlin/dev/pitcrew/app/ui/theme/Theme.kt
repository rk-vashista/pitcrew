package dev.pitcrew.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.text.TextStyle

/**
 * Colours that Material 3 has no slot for: the four voice states, a warning tone and the
 * text hierarchy used on Drive.
 */
@Immutable
data class PitcrewColors(
    val listening: Color,
    val thinking: Color,
    val speaking: Color,
    val error: Color,
    /** Idle and "nothing happening" grey. */
    val idle: Color,
    val warning: Color,
    /** Body text at 88 % and 72 %, already blended onto the surface so contrast is exact. */
    val textMedium: Color,
    val textLow: Color,
    /** Partial transcript and other hints, 56 %. Not for text the user must act on. */
    val textFaint: Color,
    val isDark: Boolean,
)

private fun darkColors() = PitcrewColors(
    listening = DarkListening,
    thinking = DarkThinking,
    speaking = DarkSpeaking,
    error = DarkError,
    idle = DarkOutline,
    warning = DarkWarning,
    textMedium = DarkOnSurface.copy(alpha = TextAlphaMedium).compositeOver(DarkSurface),
    textLow = DarkOnSurface.copy(alpha = TextAlphaLow).compositeOver(DarkSurface),
    textFaint = DarkOnSurface.copy(alpha = TextAlphaFaint).compositeOver(DarkSurface),
    isDark = true,
)

private fun lightColors() = PitcrewColors(
    listening = LightListening,
    thinking = LightThinking,
    speaking = LightSpeaking,
    error = LightError,
    idle = LightOutline,
    warning = LightWarning,
    textMedium = LightOnSurface.copy(alpha = TextAlphaMedium).compositeOver(LightSurface),
    textLow = LightOnSurface.copy(alpha = TextAlphaLow).compositeOver(LightSurface),
    textFaint = LightOnSurface.copy(alpha = TextAlphaFaint).compositeOver(LightSurface),
    isDark = false,
)

internal fun pitcrewDarkScheme(): ColorScheme = darkColorScheme(
    primary = DarkAccent,
    onPrimary = DarkOnAccent,
    primaryContainer = DarkAccentContainer,
    onPrimaryContainer = DarkOnAccentContainer,
    secondary = DarkAccent,
    onSecondary = DarkOnAccent,
    secondaryContainer = DarkAccentContainer,
    onSecondaryContainer = DarkOnAccentContainer,
    tertiary = DarkWarning,
    onTertiary = Color(0xFF2B1D00),
    background = DarkBackground,
    onBackground = DarkOnSurface,
    surface = DarkSurface,
    onSurface = DarkOnSurface,
    surfaceVariant = DarkSurfaceVariant,
    onSurfaceVariant = DarkOnSurface.copy(alpha = TextAlphaLow).compositeOver(DarkSurface),
    surfaceContainerLowest = DarkBackground,
    surfaceContainerLow = DarkSurface,
    surfaceContainer = DarkSurface,
    surfaceContainerHigh = DarkSurfaceVariant,
    surfaceContainerHighest = DarkSurfaceHighest,
    outline = DarkOutline,
    outlineVariant = DarkOutline,
    error = DarkError,
    onError = DarkOnError,
    errorContainer = Color(0xFF4A1616),
    onErrorContainer = Color(0xFFFFD9D9),
)

internal fun pitcrewLightScheme(): ColorScheme = lightColorScheme(
    primary = LightAccent,
    onPrimary = LightOnAccent,
    primaryContainer = LightAccentContainer,
    onPrimaryContainer = LightOnAccentContainer,
    secondary = LightAccent,
    onSecondary = LightOnAccent,
    secondaryContainer = LightAccentContainer,
    onSecondaryContainer = LightOnAccentContainer,
    tertiary = LightWarning,
    onTertiary = Color.White,
    background = LightBackground,
    onBackground = LightOnSurface,
    surface = LightSurface,
    onSurface = LightOnSurface,
    surfaceVariant = LightSurfaceVariant,
    onSurfaceVariant = LightOnSurface.copy(alpha = TextAlphaLow).compositeOver(LightSurface),
    surfaceContainerLowest = LightSurface,
    surfaceContainerLow = LightBackground,
    surfaceContainer = LightSurface,
    surfaceContainerHigh = LightSurfaceVariant,
    surfaceContainerHighest = LightSurfaceHighest,
    outline = LightOutline,
    outlineVariant = LightOutline,
    error = LightError,
    onError = LightOnError,
    errorContainer = Color(0xFFFEE2E2),
    onErrorContainer = Color(0xFF7F1D1D),
)

private val LocalPitcrewColors = staticCompositionLocalOf { darkColors() }
private val LocalTextStyles = staticCompositionLocalOf { DefaultTextStyles }
private val LocalMotion = staticCompositionLocalOf { PitcrewMotion(reduceMotion = false) }

/** Pitcrew design tokens that Material 3 has no slot for. */
object PitcrewTheme {
    val colors: PitcrewColors
        @Composable
        @ReadOnlyComposable
        get() = LocalPitcrewColors.current

    val text: PitcrewTextStyles
        @Composable
        @ReadOnlyComposable
        get() = LocalTextStyles.current

    val motion: PitcrewMotion
        @Composable
        @ReadOnlyComposable
        get() = LocalMotion.current

    /** Monospace style for sizes, speeds and other numbers. */
    val mono: TextStyle
        @Composable
        @ReadOnlyComposable
        get() = LocalTextStyles.current.mono
}

/**
 * The Pitcrew theme: teal accent on near-black (dark, the default look) or on soft white (light),
 * following the system setting.
 */
@Composable
fun PitcrewTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val reduceMotion = rememberReduceMotion()
    val motion = remember(reduceMotion) { PitcrewMotion(reduceMotion) }
    CompositionLocalProvider(
        LocalPitcrewColors provides (if (darkTheme) darkColors() else lightColors()),
        LocalTextStyles provides DefaultTextStyles,
        LocalMotion provides motion,
        LocalReduceMotion provides reduceMotion,
    ) {
        MaterialTheme(
            colorScheme = if (darkTheme) pitcrewDarkScheme() else pitcrewLightScheme(),
            typography = PitcrewTypography,
            shapes = PitcrewShapes,
        ) {
            // Text outside a Surface (and every preview) would otherwise default to black.
            CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onBackground, content = content)
        }
    }
}
