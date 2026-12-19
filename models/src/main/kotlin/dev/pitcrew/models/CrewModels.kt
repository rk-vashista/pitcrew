package dev.pitcrew.models

/**
 * Catalogue ids that other modules need by name.
 *
 * The wake phrase has no slot of its own: it is heard by Moonshine base, which is also a listener. Giving it
 * a second catalogue entry would install the same 111 MB twice, so the wake detector looks the listener
 * entry up by this id. Deleting that model from the Crew screen therefore also turns the wake phrase off.
 */
public object CrewModels {
    /** Parakeet TDT 0.6B v2: the most accurate listener, 482 MB, about 0.45 s for a 4 s command on a Pixel 9a. */
    public const val PARAKEET: String = "parakeet-tdt-0.6b-v2-int8"

    /** The fast listener, which also hears the wake phrase. */
    public const val MOONSHINE_BASE: String = "moonshine-base-en"

    /** The model that detects the wake phrase. */
    public const val WAKE_DETECTOR: String = MOONSHINE_BASE

    /**
     * THE ONE-LINE SWITCH: the listener that is recommended, downloaded first by onboarding and chosen as the
     * default when several listeners are installed and the user has not picked one. Set it to [MOONSHINE_BASE] to
     * make the fast listener the default and offer Parakeet as the "most accurate" alternative; nothing else changes.
     */
    public const val DEFAULT_LISTENER: String = PARAKEET

    /** The small language model that turns fuzzy requests into commands. */
    public const val FUNCTION_GEMMA: String = "functiongemma-270m-it-q4km"

    /** The optional, larger language model for open questions. */
    public const val GEMMA: String = "gemma-3-1b-it-q4km"

    /** The default voice. */
    public const val PIPER_AMY: String = "piper-en-us-amy-medium"

    /** The voice activity model. */
    public const val SILERO_VAD: String = "silero-vad"

    /**
     * The models of the recommended crew, in the order they are downloaded. Moonshine base is always in it: it hears
     * the wake phrase even when Parakeet is the listener.
     */
    public val Recommended: List<String> = listOf(DEFAULT_LISTENER, MOONSHINE_BASE, FUNCTION_GEMMA, PIPER_AMY, SILERO_VAD).distinct()
}
