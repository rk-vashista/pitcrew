package dev.pitcrew.app.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * Type uses the system sans (Roboto on most phones). No font is bundled: it would add weight to an
 * app that already ships 30 MB of native code, and the system face is already legible at a glance.
 * Sizes are in sp, so they follow the user's font scale.
 */
internal val PitcrewTypography = Typography().let { base ->
    base.copy(
        displaySmall = base.displaySmall.copy(fontSize = 40.sp, lineHeight = 46.sp, fontWeight = FontWeight.SemiBold),
        headlineMedium = base.headlineMedium.copy(fontSize = 32.sp, lineHeight = 38.sp, fontWeight = FontWeight.SemiBold),
        headlineSmall = base.headlineSmall.copy(fontSize = 28.sp, lineHeight = 34.sp, fontWeight = FontWeight.SemiBold),
        titleLarge = base.titleLarge.copy(fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.SemiBold),
        titleMedium = base.titleMedium.copy(fontWeight = FontWeight.SemiBold),
    )
}

/** Type styles the Material scale has no slot for. */
data class PitcrewTextStyles(
    /** Monospace for sizes, speeds and other numbers, so digits line up. */
    val mono: TextStyle,
    /** Larger monospace for headline numbers. */
    val monoLarge: TextStyle,
    /** The state caption on Drive: "Listening…". */
    val driveCaption: TextStyle,
    /** Transcript and card text while driving. 24 sp is the minimum. */
    val driveBody: TextStyle,
    /** Labels on Drive buttons. */
    val driveLabel: TextStyle,
    /** Small status text on Drive chips. Not interactive text, so it may be smaller than 24 sp. */
    val driveStatus: TextStyle,
)

internal val DefaultTextStyles = PitcrewTextStyles(
    mono = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Medium,
        fontSize = 13.sp,
        lineHeight = 18.sp,
        letterSpacing = 0.sp,
    ),
    monoLarge = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.SemiBold,
        fontSize = 22.sp,
        lineHeight = 28.sp,
        letterSpacing = 0.sp,
    ),
    driveCaption = TextStyle(fontSize = 32.sp, lineHeight = 38.sp, fontWeight = FontWeight.SemiBold),
    driveBody = TextStyle(fontSize = 24.sp, lineHeight = 30.sp, fontWeight = FontWeight.Normal),
    driveLabel = TextStyle(fontSize = 24.sp, lineHeight = 28.sp, fontWeight = FontWeight.SemiBold),
    driveStatus = TextStyle(fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium),
)
