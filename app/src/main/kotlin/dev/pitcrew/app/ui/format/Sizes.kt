package dev.pitcrew.app.ui.format

import java.util.Locale
import kotlin.math.roundToLong

private const val BYTES_PER_KB = 1_000L
private const val BYTES_PER_MB = 1_000_000L
private const val BYTES_PER_GB = 1_000_000_000L
private const val MB_PER_GB = 1_000.0

private enum class SizeUnit(val label: String, val bytes: Long) {
    B("B", 1L),
    KB("kB", BYTES_PER_KB),
    MB("MB", BYTES_PER_MB),
    GB("GB", BYTES_PER_GB),
}

/**
 * Picks the unit a size is shown in. A size moves up a unit once it would otherwise round to
 * 1000 of the smaller one, so 999.6 MB reads as "1.0 GB" rather than "1000 MB".
 */
private fun unitFor(bytes: Long): SizeUnit = when {
    bytes < BYTES_PER_KB -> SizeUnit.B
    (bytes + BYTES_PER_KB / 2) / BYTES_PER_KB < BYTES_PER_KB -> SizeUnit.KB
    (bytes + BYTES_PER_MB / 2) / BYTES_PER_MB < BYTES_PER_KB -> SizeUnit.MB
    else -> SizeUnit.GB
}

private fun number(bytes: Long, unit: SizeUnit): String = when (unit) {
    SizeUnit.GB -> String.format(Locale.ROOT, "%.1f", bytes.toDouble() / unit.bytes)
    else -> ((bytes + unit.bytes / 2) / unit.bytes).toString()
}

/**
 * Formats a byte count for display: bytes, kB and MB as whole numbers, GB with one decimal,
 * for example "512 kB", "806 MB" and "1.6 GB".
 *
 * Units are decimal (1 kB = 1000 B, 1 MB = 1000 kB, 1 GB = 1000 MB), the same convention as
 * Android's storage settings and the download hosts model files come from, so the sizes shown
 * here match what the user sees elsewhere. Negative values are treated as zero. Digits are
 * always ASCII with a "." separator, whatever the device locale, because they are rendered in
 * a monospace style.
 */
fun formatSize(bytes: Long): String {
    val value = bytes.coerceAtLeast(0L)
    val unit = unitFor(value)
    return "${number(value, unit)} ${unit.label}"
}

/**
 * Formats download progress as "downloaded / total unit", with both numbers in the unit of
 * [totalBytes], for example "120 / 806 MB" or "0.4 / 1.6 GB". Uses the same decimal units as
 * [formatSize].
 */
fun formatProgress(downloadedBytes: Long, totalBytes: Long): String {
    val total = totalBytes.coerceAtLeast(0L)
    val unit = unitFor(total)
    val downloaded = downloadedBytes.coerceIn(0L, total)
    return "${number(downloaded, unit)} / ${number(total, unit)} ${unit.label}"
}

/**
 * Formats a RAM requirement given in megabytes, for example "512 MB", "2 GB" or "3.5 GB".
 * Uses decimal units like [formatSize]; GB values are rounded to one decimal and drop a
 * trailing ".0".
 */
fun formatRamMb(megabytes: Int): String {
    if (megabytes < MB_PER_GB) return "$megabytes MB"
    val tenthsOfGb = (megabytes / MB_PER_GB * 10).roundToLong()
    val whole = tenthsOfGb / 10
    val tenth = tenthsOfGb % 10
    return if (tenth == 0L) "$whole GB" else "$whole.$tenth GB"
}
