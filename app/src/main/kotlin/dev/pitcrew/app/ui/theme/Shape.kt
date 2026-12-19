package dev.pitcrew.app.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.ui.unit.dp

/** Corner radii from DESIGN.md: 8 chips, 16 cards, 24 large surfaces, full for pills. */
internal val PitcrewShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(32.dp),
)

/** Fully rounded ends, for pills and the push-to-talk control. */
internal val PillShape = RoundedCornerShape(percent = 50)
