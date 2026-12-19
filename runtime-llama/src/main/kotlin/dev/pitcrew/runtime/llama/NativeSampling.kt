package dev.pitcrew.runtime.llama

import dev.pitcrew.core.GenerationOptions

/** [GenerationOptions] in the form the native sampler takes. */
internal data class NativeSampling(
    val maxTokens: Int,
    val temperature: Float,
    val topP: Float,
    val minP: Float,
    /** llama.cpp's `LLAMA_DEFAULT_SEED` (0xFFFFFFFF, which is -1 as an Int) means a random seed. */
    val seed: Int,
    val greedy: Boolean,
)

internal const val RANDOM_SEED: Int = -1

internal fun GenerationOptions.toNativeSampling(): NativeSampling = NativeSampling(
    maxTokens = maxTokens,
    temperature = temperature,
    topP = topP,
    minP = minP,
    seed = seed ?: RANDOM_SEED,
    // A temperature of zero means "always the best token", which is what greedy does.
    greedy = greedy || temperature == 0f,
)
