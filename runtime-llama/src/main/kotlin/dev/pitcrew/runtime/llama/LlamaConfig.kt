package dev.pitcrew.runtime.llama

/**
 * How [LlamaReasoner] loads a model.
 *
 * @property contextSize tokens of context: prompt plus reply. Costs KV cache memory.
 * @property threads CPU threads used for inference. Use the number of performance cores.
 * @property batchSize most prompt tokens evaluated in one step.
 * @property useMmap map the model file instead of reading it into memory. Loads faster and lets
 *   Android reclaim the pages under memory pressure.
 */
public data class LlamaConfig(
    val contextSize: Int = 2048,
    val threads: Int = 4,
    val batchSize: Int = 512,
    val useMmap: Boolean = true,
) {
    init {
        require(contextSize >= 128) { "contextSize must be at least 128, was $contextSize" }
        require(threads in 1..32) { "threads must be in 1..32, was $threads" }
        require(batchSize >= 1) { "batchSize must be positive, was $batchSize" }
    }
}
