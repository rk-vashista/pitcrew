package dev.pitcrew.app.ui.settings

import java.util.Locale
import kotlin.math.roundToInt

/** Sensitivity as a whole percentage, for example "50%". */
fun formatSensitivity(value: Float): String = "${(value * 100).roundToInt()}%"

/** Speech rate with its multiplication sign, for example "1.00×". */
fun formatSpeechRate(rate: Float): String = String.format(Locale.ROOT, "%.2f×", rate)

/** Follow-up window in seconds, for example "6 s". Zero is shown as off by the screen, not here. */
fun formatSeconds(seconds: Int): String = "$seconds s"

/** Rounds a slider position to the 0.05 steps the speech rate uses, so the stored value is tidy. */
fun snapSpeechRate(rate: Float): Float = (rate * 20).roundToInt() / 20f

/** Rounds a sensitivity slider position to whole percents. */
fun snapSensitivity(value: Float): Float = (value * 100).roundToInt() / 100f
