package dev.pitcrew.core

import java.io.File

/** Text to speech. Fills the [ModelSlot.VOICE] slot. */
public interface Speaker {
    /**
     * Loads the voice stored in [modelDir]. Must be called before [speak].
     * Loading again replaces the previously loaded voice.
     */
    public suspend fun load(modelDir: File)

    /** Speaks [text] aloud and suspends until playback has finished or [stop] was called. */
    public suspend fun speak(text: String)

    /** Interrupts any speech in progress. Safe to call when idle. */
    public fun stop()

    /** Frees the loaded voice. The instance can be [load]ed again afterwards. */
    public fun release()
}
