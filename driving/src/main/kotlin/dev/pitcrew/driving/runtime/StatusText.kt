package dev.pitcrew.driving.runtime

import dev.pitcrew.core.assistant.AssistantState

/** What the persistent notification says. Never includes message text. */
internal object StatusText {
    fun of(state: AssistantState, wakeWordOn: Boolean, micFailed: Boolean): String = when {
        micFailed -> "Microphone unavailable"
        state is AssistantState.Error -> state.message
        state is AssistantState.Listening -> "Listening"
        state is AssistantState.Transcribing -> "Understanding"
        state is AssistantState.Thinking -> "Thinking"
        state is AssistantState.Speaking -> "Speaking"
        state is AssistantState.AwaitingConfirmation -> "Waiting for yes or no"
        wakeWordOn -> "Listening for 'Hey Pitcrew'"
        else -> "Ready. Tap Talk to speak"
    }
}
