package dev.pitcrew.app.ui.benchmark

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Shown where a number could not be measured. */
const val NotAvailable = "n/a"

/** Real-time factor with two decimals, for example "0.11". */
fun formatRtf(rtf: Double?): String = rtf?.let { String.format(Locale.ROOT, "%.2f", it) } ?: NotAvailable

/** How many times faster than real time a listener runs, for example "9.1×". */
fun formatSpeedup(rtf: Double?): String =
    if (rtf != null && rtf > 0) String.format(Locale.ROOT, "%.1f×", 1 / rtf) else NotAvailable

/** Tokens per second with one decimal below 100 and none above, for example "13.2" and "205". */
fun formatTokensPerSecond(rate: Double?): String = when {
    rate == null || rate <= 0 -> NotAvailable
    rate >= 100 -> String.format(Locale.ROOT, "%.0f", rate)
    else -> String.format(Locale.ROOT, "%.1f", rate)
}

/** Load time as milliseconds below a second and seconds above it, for example "640 ms" and "1.2 s". */
fun formatLoadTime(millis: Long): String =
    if (millis < 1_000) "$millis ms" else String.format(Locale.ROOT, "%.1f s", millis / 1_000.0)

/** The time a result was measured, for example "19 Dec 2026, 16:40". */
fun formatMeasuredAt(
    epochMillis: Long,
    zone: ZoneId = ZoneId.systemDefault(),
    locale: Locale = Locale.getDefault(),
): String = DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm", locale).withZone(zone).format(Instant.ofEpochMilli(epochMillis))

/** Battery temperature with one decimal, for example "41.2". */
fun formatCelsius(celsius: Float): String = String.format(Locale.ROOT, "%.1f", celsius)
