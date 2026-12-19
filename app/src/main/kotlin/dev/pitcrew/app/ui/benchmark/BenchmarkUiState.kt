package dev.pitcrew.app.ui.benchmark

import androidx.compose.runtime.Immutable
import dev.pitcrew.app.benchmark.BenchSlot

/** A finished measurement, formatted for display. [bar] is 0..1 against the fastest model of the same slot. */
@Immutable
sealed interface ResultUi {
    val measuredAt: String

    data class Listener(
        val realTimeFactor: String,
        val speedup: String,
        val loadTime: String,
        val bar: Float,
        override val measuredAt: String,
    ) : ResultUi

    data class Thinker(
        val decode: String,
        val prefill: String,
        val loadTime: String,
        val bar: Float,
        override val measuredAt: String,
    ) : ResultUi

    /** [realTimeFactor] is synthesis time over speech length, measured without playback. */
    data class Voice(
        val realTimeFactor: String,
        val speedup: String,
        val loadTime: String,
        val bar: Float,
        override val measuredAt: String,
    ) : ResultUi
}

/** Where a row is in the current run. */
enum class RowState { Idle, Queued, Running }

@Immutable
data class BenchRow(
    val id: String,
    val name: String,
    val size: String,
    val state: RowState,
    val result: ResultUi?,
)

@Immutable
data class BenchSection(val slot: BenchSlot, val rows: List<BenchRow>)

/** The run in progress: which model, and how far through the queue. */
@Immutable
data class RunProgress(val modelName: String, val position: Int, val total: Int)

/** Something to tell the user about the last run. */
sealed interface BenchMessage {
    /** The phone is too warm to start. [celsius] is the reading, formatted. */
    data class TooHot(val celsius: String) : BenchMessage

    /** A model could not be measured. Nothing technical is shown. */
    data class Failed(val modelName: String) : BenchMessage

    data object Cancelled : BenchMessage

    data object Finished : BenchMessage
}

@Immutable
data class BenchmarkUiState(
    val device: String = "",
    val sections: List<BenchSection> = emptyList(),
    val progress: RunProgress? = null,
    val message: BenchMessage? = null,
) {
    val running: Boolean get() = progress != null
    val hasModels: Boolean get() = sections.any { it.rows.isNotEmpty() }
}
