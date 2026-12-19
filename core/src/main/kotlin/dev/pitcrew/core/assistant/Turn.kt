package dev.pitcrew.core.assistant

/**
 * One entry in the conversation transcript.
 *
 * @property id unique within a session and increasing. Use it as a stable list key.
 * @property role who produced the entry.
 * @property text what was said, as transcribed or as spoken. Never empty.
 * @property timestampMillis wall-clock time the entry was created, in epoch milliseconds.
 * @property action what the assistant did as a result of this entry, if anything. Set on
 *   [TurnRole.ASSISTANT] entries and [TurnRole.SYSTEM_EVENT] entries, never on [TurnRole.USER].
 */
public data class Turn(
    val id: Long,
    val role: TurnRole,
    val text: String,
    val timestampMillis: Long,
    val action: ActionSummary? = null,
)

/** Who a [Turn] belongs to. */
public enum class TurnRole {
    /** The driver: transcribed speech or typed text. */
    USER,

    /** The assistant's spoken reply. */
    ASSISTANT,

    /** Something that happened on the phone without the user asking, for example "Call from Asha". */
    SYSTEM_EVENT,
}
