package dev.pitcrew.app.ui.theme

import androidx.compose.ui.unit.dp

/** Spacing scale from DESIGN.md: 4, 8, 12, 16, 24, 32, 48, 64 dp. */
object Spacing {
    val Xxs = 4.dp
    val Xs = 8.dp
    val S = 12.dp
    val M = 16.dp
    val L = 24.dp
    val Xl = 32.dp
    val Xxl = 48.dp
    val Xxxl = 64.dp
}

/** Minimum touch targets: 64 dp while driving, 48 dp everywhere else. */
object TouchTarget {
    val Standard = 48.dp
    val Driving = 64.dp
}
