package dev.pitcrew.core

/**
 * A role in the crew. Each slot holds exactly one default model at a time,
 * and the user can swap it for any other model that fits the slot.
 *
 * @property label Human-facing name of the crew member.
 * @property role Short description of what the crew member does.
 */
public enum class ModelSlot(public val label: String, public val role: String) {
    /** Automatic speech recognition. */
    LISTENER("The listener", "Speech to text"),

    /** Small language model used for fuzzy requests. */
    THINKER("The thinker", "Understands and replies"),

    /** Text to speech. */
    VOICE("The voice", "Text to speech"),

    /** Voice activity detection. */
    VAD("Voice detector", "Detects when you speak"),

    /** Keyword spotting for the "Hey Pitcrew" wake phrase. */
    WAKE("Wake word", "Listens for “Hey Pitcrew”"),
}
