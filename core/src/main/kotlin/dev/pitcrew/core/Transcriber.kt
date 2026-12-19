package dev.pitcrew.core

import java.io.File

/** Speech to text. Fills the [ModelSlot.LISTENER] slot. */
public interface Transcriber {
    /**
     * Loads the model stored in [modelDir]. Must be called before [transcribe].
     * Loading again replaces the previously loaded model.
     */
    public suspend fun load(modelDir: File)

    /**
     * Transcribes [pcm], which holds 16 kHz mono samples normalised to `[-1, 1]`,
     * and returns the recognised text (empty if nothing was recognised).
     */
    public suspend fun transcribe(pcm: FloatArray): String

    /** Frees the loaded model. The instance can be [load]ed again afterwards. */
    public fun release()
}
