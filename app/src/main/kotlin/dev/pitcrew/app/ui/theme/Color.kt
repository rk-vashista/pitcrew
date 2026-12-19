package dev.pitcrew.app.ui.theme

import androidx.compose.ui.graphics.Color

// Colour tokens from docs/DESIGN.md section 8. Dark is the default theme.

internal val DarkBackground = Color(0xFF0B0F12)
internal val DarkSurface = Color(0xFF151B1F)
internal val DarkSurfaceVariant = Color(0xFF1E262B)
internal val DarkSurfaceHighest = Color(0xFF273036)
internal val DarkOnSurface = Color(0xFFE8EEF0)
internal val DarkAccent = Color(0xFF2DD4BF)
internal val DarkOnAccent = Color(0xFF04110F)
internal val DarkAccentContainer = Color(0xFF0F3A34)
internal val DarkOnAccentContainer = Color(0xFFA7F3E8)
internal val DarkOutline = Color(0xFF2E3A41)

internal val LightBackground = Color(0xFFF5F8F7)
internal val LightSurface = Color(0xFFFFFFFF)
internal val LightSurfaceVariant = Color(0xFFE9EFEE)
internal val LightSurfaceHighest = Color(0xFFDDE6E4)
internal val LightOnSurface = Color(0xFF0E1416)
internal val LightAccent = Color(0xFF0F766E)
internal val LightOnAccent = Color(0xFFFFFFFF)
internal val LightAccentContainer = Color(0xFFCCEFE9)
internal val LightOnAccentContainer = Color(0xFF053B36)
internal val LightOutline = Color(0xFFC5D0CE)

// Voice states.
internal val DarkListening = DarkAccent
internal val DarkThinking = Color(0xFFA78BFA)
internal val DarkSpeaking = Color(0xFF38BDF8)
internal val DarkError = Color(0xFFF87171)
internal val DarkOnError = Color(0xFF2B0A0A)
internal val DarkWarning = Color(0xFFFBBF24)

internal val LightListening = LightAccent
internal val LightThinking = Color(0xFF6D28D9)
internal val LightSpeaking = Color(0xFF0369A1)
internal val LightError = Color(0xFFB91C1C)
internal val LightOnError = Color(0xFFFFFFFF)
internal val LightWarning = Color(0xFF92400E)

/** Opacity steps for white-ish text on dark and dark text on light: high, medium, low. */
internal const val TextAlphaMedium = 0.88f
internal const val TextAlphaLow = 0.72f
internal const val TextAlphaFaint = 0.56f
