package dev.pitcrew.models

/**
 * Catalogue ids that other modules need by name.
 *
 * The wake phrase has no slot of its own: it is heard by Moonshine base, which is also a listener. Giving it
 * a second catalogue entry would install the same 111 MB twice, so the wake detector looks the listener
 * entry up by this id. Deleting that model from the Crew screen therefore also turns the wake phrase off.
 */
public object CrewModels {
    /** The recommended listener, Parakeet TDT 0.6B v2. */
    public const val PARAKEET: String = "parakeet-tdt-0.6b-v2-int8"

    /** The fast listener, which also hears the wake phrase. */
    public const val MOONSHINE_BASE: String = "moonshine-base-en"

    /** The model that detects the wake phrase. */
    public const val WAKE_DETECTOR: String = MOONSHINE_BASE

    /** The small language model that turns fuzzy requests into commands. */
    public const val FUNCTION_GEMMA: String = "functiongemma-270m-it-q4km"

    /** The optional, larger language model for open questions. */
    public const val GEMMA: String = "gemma-3-1b-it-q4km"

    /** The default voice. */
    public const val PIPER_AMY: String = "piper-en-us-amy-medium"

    /** The voice activity model. */
    public const val SILERO_VAD: String = "silero-vad"

    /** The models of the recommended crew, in the order they are downloaded. */
    public val Recommended: List<String> = listOf(PARAKEET, MOONSHINE_BASE, FUNCTION_GEMMA, PIPER_AMY, SILERO_VAD)
}
