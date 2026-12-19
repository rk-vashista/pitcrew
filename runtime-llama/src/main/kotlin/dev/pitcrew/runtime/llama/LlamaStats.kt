package dev.pitcrew.runtime.llama

/** Why a generation ended. */
public enum class FinishReason {
    /** The model produced an end-of-turn token. */
    END_OF_TEXT,

    /** [dev.pitcrew.core.GenerationOptions.maxTokens] was reached. */
    LENGTH,

    /** One of the stop strings appeared. */
    STOP_STRING,

    /** The collector was cancelled or the model was released. */
    CANCELLED,

    /** The context window filled up before `maxTokens` was reached. */
    CONTEXT_FULL,
}

/**
 * Timings of one generation, for the Benchmark screen.
 *
 * @property promptTokens tokens in the prompt, after templating.
 * @property generatedTokens tokens sampled, including a final one that was cut by a stop string.
 * @property prefillMs time to evaluate the prompt.
 * @property decodeMs time from the end of the prompt to the end of the reply.
 * @property loadMs how long loading the model took. With mmap this is mostly mapping the file;
 *   the weights are read in during the first prefill.
 * @property finishReason why generation ended.
 */
public data class LlamaStats(
    val promptTokens: Int,
    val generatedTokens: Int,
    val prefillMs: Double,
    val decodeMs: Double,
    val loadMs: Long,
    val finishReason: FinishReason,
) {
    /** Prompt tokens per second, or 0 when nothing was evaluated. */
    val prefillTokensPerSecond: Double
        get() = if (prefillMs > 0) promptTokens * 1000.0 / prefillMs else 0.0

    /**
     * Generated tokens per second. The first token comes from the prompt evaluation, so only the
     * following ones are counted against [decodeMs].
     */
    val decodeTokensPerSecond: Double
        get() = if (decodeMs > 0 && generatedTokens > 1) (generatedTokens - 1) * 1000.0 / decodeMs else 0.0
}
