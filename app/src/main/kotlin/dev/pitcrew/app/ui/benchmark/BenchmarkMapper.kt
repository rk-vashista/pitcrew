package dev.pitcrew.app.ui.benchmark

import dev.pitcrew.app.benchmark.BenchSlot
import dev.pitcrew.app.benchmark.BenchmarkResult
import dev.pitcrew.app.ui.format.formatSize
import dev.pitcrew.models.InstallState
import dev.pitcrew.models.ModelState
import java.time.ZoneId
import java.util.Locale

/**
 * Builds the sections of the Benchmark screen from the installed models and the saved results.
 *
 * Only installed listeners, thinkers and voices appear, in crew order and by name. [queued] holds the ids
 * still waiting in the current run and [running] the one being measured.
 */
fun buildBenchSections(
    models: List<ModelState>,
    results: Map<String, BenchmarkResult>,
    queued: Set<String> = emptySet(),
    running: String? = null,
    zone: ZoneId = ZoneId.systemDefault(),
    locale: Locale = Locale.getDefault(),
): List<BenchSection> {
    val installed = models.filter { it.install is InstallState.Installed }
    return BenchSlot.entries.map { slot ->
        val inSlot = installed.filter { it.entry.slot == slot.modelSlot }.sortedBy { it.entry.name.lowercase() }
        val inSlotResults = inSlot.mapNotNull { results[it.entry.id] }
        val fastestSpeedup = inSlotResults.mapNotNull { it.realTimeFactor?.let { rtf -> 1 / rtf } }.maxOrNull()
        val fastestDecode = inSlotResults.mapNotNull { it.decodeTokensPerSecond }.maxOrNull()
        BenchSection(
            slot = slot,
            rows = inSlot.map { model ->
                val result = results[model.entry.id]
                BenchRow(
                    id = model.entry.id,
                    name = model.entry.name,
                    size = formatSize((model.install as InstallState.Installed).sizeOnDiskBytes),
                    state = when (model.entry.id) {
                        running -> RowState.Running
                        in queued -> RowState.Queued
                        else -> RowState.Idle
                    },
                    result = result?.toUi(fastestSpeedup, fastestDecode, zone, locale),
                )
            },
        )
    }
}

private fun BenchmarkResult.toUi(fastestSpeedup: Double?, fastestDecode: Double?, zone: ZoneId, locale: Locale): ResultUi {
    val measuredAt = formatMeasuredAt(timestampMillis, zone, locale)
    return when (slot) {
        BenchSlot.LISTENER -> ResultUi.Listener(
            realTimeFactor = formatRtf(realTimeFactor),
            speedup = formatSpeedup(realTimeFactor),
            loadTime = formatLoadTime(loadMs),
            bar = relative(realTimeFactor?.let { 1 / it }, fastestSpeedup),
            measuredAt = measuredAt,
        )
        BenchSlot.THINKER -> ResultUi.Thinker(
            decode = formatTokensPerSecond(decodeTokensPerSecond),
            prefill = formatTokensPerSecond(prefillTokensPerSecond),
            loadTime = formatLoadTime(loadMs),
            bar = relative(decodeTokensPerSecond, fastestDecode),
            measuredAt = measuredAt,
        )
        BenchSlot.VOICE -> ResultUi.Voice(
            realTimeFactor = formatRtf(realTimeFactor),
            speedup = formatSpeedup(realTimeFactor),
            loadTime = formatLoadTime(loadMs),
            bar = relative(realTimeFactor?.let { 1 / it }, fastestSpeedup),
            measuredAt = measuredAt,
        )
    }
}

private fun relative(value: Double?, best: Double?): Float =
    if (value == null || best == null || best <= 0) 0f else (value / best).coerceIn(0.0, 1.0).toFloat()
