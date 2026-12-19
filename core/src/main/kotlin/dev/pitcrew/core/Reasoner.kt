package dev.pitcrew.core

import java.io.File
import kotlinx.coroutines.flow.Flow

/** Small language model. Fills the [ModelSlot.THINKER] slot. */
public interface Reasoner {
    /**
     * Loads the model stored in [modelDir]. Must be called before [generate].
     * Loading again replaces the previously loaded model.
     */
    public suspend fun load(modelDir: File)

    /**
     * Streams the completion of [prompt] as it is generated, one chunk of text per emission,
     * stopping after at most [maxTokens] tokens. Cancelling the collector aborts generation.
     */
    public fun generate(prompt: String, maxTokens: Int): Flow<String>

    /** Frees the loaded model. The instance can be [load]ed again afterwards. */
    public fun release()
}
