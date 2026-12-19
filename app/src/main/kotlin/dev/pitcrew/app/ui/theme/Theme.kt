package dev.pitcrew.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.text.TextStyle

private val PitcrewColorScheme = darkColorScheme(
    primary = Teal,
    onPrimary = OnTeal,
    primaryContainer = TealContainer,
    onPrimaryContainer = OnTealContainer,
    secondary = Teal,
    onSecondary = OnTeal,
    tertiary = Amber,
    onTertiary = OnAmber,
    background = Ink,
    onBackground = TextPrimary,
    surface = InkRaised,
    onSurface = TextPrimary,
    surfaceVariant = InkHigh,
    onSurfaceVariant = TextSecondary,
    surfaceContainerLowest = Ink,
    surfaceContainerLow = InkRaised,
    surfaceContainer = InkRaised,
    surfaceContainerHigh = InkHigh,
    surfaceContainerHighest = InkHighest,
    outline = Outline,
    outlineVariant = Outline,
    error = Danger,
    onError = OnDanger,
)

private val LocalMonoTextStyle = staticCompositionLocalOf { MonoTextStyle }

/** Pitcrew design tokens that Material 3 has no slot for. */
object PitcrewTheme {
    /** Monospace style for sizes, speeds and other numbers. */
    val mono: TextStyle
        @Composable
        @ReadOnlyComposable
        get() = LocalMonoTextStyle.current
}

/** Dark-first theme: near-black background, teal accent, rounded shapes. */
@Composable
fun PitcrewTheme(content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalMonoTextStyle provides MonoTextStyle) {
        MaterialTheme(
            colorScheme = PitcrewColorScheme,
            typography = PitcrewTypography,
            shapes = PitcrewShapes,
            content = content,
        )
    }
}
