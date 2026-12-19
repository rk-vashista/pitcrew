package dev.pitcrew.core.assistant

import kotlinx.coroutines.flow.StateFlow

/**
 * The one object the UI talks to. It owns the voice pipeline (microphone, voice activity detection,
 * transcription, routing, tools, language model and speech) and exposes its progress as state.
 *
 * The UI never touches models or tools directly: it sends input through the functions below and
 * renders the three flows. The implementation lives in the `driving` module.
 *
 * All functions may be called from the main thread and return quickly, except [start], which
 * suspends while models load. All flows are safe to collect from any thread.
 */
public interface AssistantSession {
    /** What the assistant is doing now. Starts as [AssistantState.Idle]. */
    public val state: StateFlow<AssistantState>

    /** The conversation so far, oldest first. Emits a new list for every change. */
    public val transcript: StateFlow<List<Turn>>

    /** Which model fills each slot and whether it is loaded. Starts as [CrewStatus.Empty]. */
    public val crewStatus: StateFlow<CrewStatus>

    /**
     * Loads the crew: the default model of each slot. Suspends until every member is either
     * [LoadState.LOADED] or [LoadState.FAILED] and then returns, so the caller can show a loading
     * state for exactly as long as the call runs. Calling it again after a model swap reloads.
     * Cancelling the caller cancels the load. Failures are reported through [crewStatus] and an
     * [AssistantState.Error], not thrown.
     */
    public suspend fun start()

    /** Ends the session: cancels anything in flight, closes the microphone and frees every model. */
    public fun stop()

    /**
     * The push-to-talk control was pressed. Opens the microphone and moves to
     * [AssistantState.Listening]. Interrupts speech if the assistant is speaking.
     */
    public fun pushToTalkDown()

    /**
     * The push-to-talk control was released. Ends the utterance, and the turn proceeds through
     * [AssistantState.Transcribing]. Ignored if the microphone is not open.
     */
    public fun pushToTalkUp()

    /** Abandons the current turn, stops speech and returns to [AssistantState.Idle]. Safe when idle. */
    public fun cancel()

    /**
     * Answers an [AssistantState.AwaitingConfirmation]. [accepted] true carries out the pending
     * action, false drops it. Ignored in any other state.
     */
    public fun confirm(accepted: Boolean)

    /**
     * Processes [text] as if it had been spoken, skipping the microphone and transcription. For
     * typing and for testing without a mic. A blank [text] is ignored.
     */
    public fun submitText(text: String)
}
