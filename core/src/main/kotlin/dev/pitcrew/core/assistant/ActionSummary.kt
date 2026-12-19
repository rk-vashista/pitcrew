package dev.pitcrew.core.assistant

/**
 * A finished action, for the "last action" card and the transcript.
 *
 * @property description past-tense sentence, short enough to show in one line, for example
 *   "Replied to Rahul on WhatsApp" or "Paused Spotify".
 * @property kind what sort of action it was, so the UI can pick an icon.
 */
public data class ActionSummary(
    val description: String,
    val kind: ActionKind,
)

/** Broad category of an [ActionSummary]. */
public enum class ActionKind {
    /** Messages were read aloud. */
    READ_MESSAGES,

    /** A reply was sent. */
    REPLIED,

    /** Media was played, paused or skipped. */
    MEDIA,

    /** A call was answered or rejected. */
    CALL,

    /** Anything else, for example telling the time. */
    OTHER,
}
