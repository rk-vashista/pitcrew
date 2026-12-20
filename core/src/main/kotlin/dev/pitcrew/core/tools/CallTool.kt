package dev.pitcrew.core.tools

import kotlinx.coroutines.flow.Flow

/** What the phone is doing about calls. */
public enum class CallPhase {
    /** No call. */
    IDLE,

    /** A call is ringing and nobody has answered. */
    RINGING,

    /** A call is in progress (answered, or one the user is dialling). The call owns the microphone and the speaker. */
    OFFHOOK,
}

/**
 * Sees, answers and rejects phone calls. Needs [Requirement.READ_PHONE_STATE] to know about a call,
 * [Requirement.ANSWER_PHONE_CALLS] to act on it and [Requirement.READ_CONTACTS] to name the caller.
 */
public interface CallTool : Tool {
    /** Emits the ringing call when one starts, and null when it is answered, rejected or missed. */
    public val ringingChanges: Flow<IncomingCall?>

    /**
     * The phone's call state each time it changes, starting with the current one. Empty when the phone state cannot be
     * read ([Requirement.READ_PHONE_STATE] missing), which callers treat as "no call".
     */
    public val phases: Flow<CallPhase>

    /** The call that is ringing right now, or null. */
    public suspend fun ringing(): IncomingCall?

    /**
     * Answers the ringing call and returns once the phone is really in the call. Tries the platform's own accept, then
     * the phone app's notification Answer action, and checks after each that the call went off-hook. Fails with
     * [FailureReason.NOT_FOUND] if nothing is ringing and [FailureReason.NOT_SUPPORTED] if no way worked.
     */
    public suspend fun answer(): ToolResult

    /**
     * Rejects the ringing call and returns once it has stopped ringing, trying the platform's own end-call and then the
     * notification's Decline action. Fails with [FailureReason.NOT_FOUND] if nothing is ringing.
     */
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
