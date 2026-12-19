package dev.pitcrew.core.tools

import kotlinx.coroutines.flow.Flow

/**
 * Sees, answers and rejects phone calls. Needs [Requirement.READ_PHONE_STATE] to know about a call,
 * [Requirement.ANSWER_PHONE_CALLS] to act on it and [Requirement.READ_CONTACTS] to name the caller.
 */
public interface CallTool : Tool {
    /** Emits the ringing call when one starts, and null when it is answered, rejected or missed. */
    public val ringingChanges: Flow<IncomingCall?>

    /** The call that is ringing right now, or null. */
    public suspend fun ringing(): IncomingCall?

    /** Answers the ringing call. Fails with [FailureReason.NOT_FOUND] if nothing is ringing. */
    public suspend fun answer(): ToolResult

    /** Rejects the ringing call. Fails with [FailureReason.NOT_FOUND] if nothing is ringing. */
    public suspend fun reject(): ToolResult
}

/**
 * A ringing call.
 *
 * @property number the caller's number, or null if withheld or not readable.
 * @property displayName the contact name, or null if the number is not in the contacts or
 *   [Requirement.READ_CONTACTS] is missing.
 */
public data class IncomingCall(
    val number: String?,
    val displayName: String?,
)
