package dev.pitcrew.driving.runtime

import dev.pitcrew.core.assistant.AssistantState

/** What the persistent notification says. Never includes message text. */
internal object StatusText {
    /** [wakePhrase] is the phrase being listened for, or null when the wake phrase is off. */
    fun of(state: AssistantState, wakePhrase: String?, micFailed: Boolean): String = when {
        micFailed -> "Microphone unavailable"
        state is AssistantState.Error -> state.message
        state is AssistantState.Listening -> "Listening"
        state is AssistantState.Transcribing -> "Understanding"
        state is AssistantState.Thinking -> "Thinking"
        state is AssistantState.Speaking -> "Speaking"
        state is AssistantState.AwaitingConfirmation -> "Waiting for yes or no"
        wakePhrase != null -> "Listening for '$wakePhrase'"
        else -> "Ready. Tap Talk to speak"
    }
}
