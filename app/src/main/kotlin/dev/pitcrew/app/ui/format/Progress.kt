package dev.pitcrew.app.ui.format

/** Fraction of [totalBytes] already downloaded, in 0..1. A non-positive total counts as 0. */
fun progressFraction(downloadedBytes: Long, totalBytes: Long): Float =
    if (totalBytes <= 0L) 0f else (downloadedBytes.toDouble() / totalBytes).coerceIn(0.0, 1.0).toFloat()

/** Download progress as a whole percentage in 0..100, rounded down, for example "34%". */
fun formatPercent(downloadedBytes: Long, totalBytes: Long): String =
    "${(progressFraction(downloadedBytes, totalBytes) * 100).toInt()}%"
