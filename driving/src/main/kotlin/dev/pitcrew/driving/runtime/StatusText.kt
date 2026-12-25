package dev.pitcrew.driving.runtime

import dev.pitcrew.core.assistant.AssistantState

/** What the persistent notification says. Never includes message text. */
internal object StatusText {
    /** [wakePhrase] is the phrase being listened for, or null when the wake phrase is off. */
    fun of(state: AssistantState, wakePhrase: String?, micFailed: Boolean, callActive: Boolean = false): String = when {
        micFailed -> "Microphone unavailable"
        state is AssistantState.Error -> state.message
        callActive -> "On a call. Pitcrew is not listening"
        state is AssistantState.Listening -> "Listening"
        state is AssistantState.Transcribing -> "Understanding"
        state is AssistantState.Thinking -> "Thinking"
        state is AssistantState.Speaking -> "Speaking"
        state is AssistantState.AwaitingConfirmation -> "Waiting for yes or no"
        wakePhrase != null -> "Listening for '$wakePhrase'"
        else -> "Ready. Tap Talk to speak"
    }
}

/** The buttons of the session notification. */
internal enum class SessionAction { TALK, END_CALL, STOP }

/** Which buttons the session notification shows: while a call is up Talk is no use (Pitcrew is not listening), so End call takes its place. */
internal fun sessionActions(callActive: Boolean): List<SessionAction> =
    if (callActive) listOf(SessionAction.END_CALL, SessionAction.STOP) else listOf(SessionAction.TALK, SessionAction.STOP)
