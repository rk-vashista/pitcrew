package dev.pitcrew.app.benchmark

import dev.pitcrew.core.ModelSlot
import kotlinx.serialization.Serializable

/** The crew members that can be benchmarked. */
@Serializable
enum class BenchSlot {
    LISTENER,
    THINKER,
    VOICE;

    val modelSlot: ModelSlot
        get() = when (this) {
            LISTENER -> ModelSlot.LISTENER
            THINKER -> ModelSlot.THINKER
            VOICE -> ModelSlot.VOICE
        }

    companion object {
        /** The benchmark for [slot], or null for slots with nothing to measure (voice detector, wake word). */
        fun of(slot: ModelSlot): BenchSlot? = when (slot) {
            ModelSlot.LISTENER -> LISTENER
            ModelSlot.THINKER -> THINKER
            ModelSlot.VOICE -> VOICE
            ModelSlot.VAD, ModelSlot.WAKE -> null
        }
    }
}

/**
 * Raw timings of one model on one phone, as kept in a small JSON file. Everything shown on the
 * Benchmark screen is derived from these numbers, so the formulas can change without losing results.
 *
 * Which fields are set depends on [slot]: a listener sets [audioSeconds] and [transcribeMs], a thinker
 * the token counts and timings, a voice only [loadMs].
 */
@Serializable
data class BenchmarkResult(
    val modelId: String,
    val modelName: String,
    val slot: BenchSlot,
    val device: String,
    val timestampMillis: Long,
    val loadMs: Long,
    val audioSeconds: Double? = null,
    val transcribeMs: Double? = null,
    val promptTokens: Int? = null,
    val generatedTokens: Int? = null,
    val prefillMs: Double? = null,
    val decodeMs: Double? = null,
) {
    /** Real-time factor: processing time over audio length. Below 1 is faster than real time. */
    val realTimeFactor: Double?
        get() = if (audioSeconds != null && transcribeMs != null && audioSeconds > 0) transcribeMs / 1000.0 / audioSeconds else null

    /** Prompt tokens evaluated per second, or null when nothing was measured. */
    val prefillTokensPerSecond: Double?
        get() = if (promptTokens != null && prefillMs != null && prefillMs > 0) promptTokens * 1000.0 / prefillMs else null

    /**
     * Tokens generated per second after the first. The first token comes from the prompt evaluation, so it is
     * not counted. Null when one token or none was generated, where the rate cannot be measured.
     */
    val decodeTokensPerSecond: Double?
        get() = if (generatedTokens != null && decodeMs != null && generatedTokens > 1 && decodeMs > 0) {
            (generatedTokens - 1) * 1000.0 / decodeMs
        } else {
            null
        }
}
