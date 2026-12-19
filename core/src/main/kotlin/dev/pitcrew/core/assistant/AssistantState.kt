package dev.pitcrew.core.assistant

/**
 * What the assistant is doing right now. The UI renders exactly one of these at a time, and the
 * voice-state orb, label and earcons are all derived from it.
 *
 * Normal flow: [Idle] -> [Listening] -> [Transcribing] -> [Thinking] -> [Speaking] -> [Idle].
 * A reply that needs a yes or no goes through [AwaitingConfirmation] before it is carried out.
 * [Error] can follow any state.
 */
public sealed interface AssistantState {
    /** Ready and waiting for push-to-talk. Also the state after a turn finishes or is cancelled. */
    public data object Idle : AssistantState

    /**
     * The microphone is open and the user is talking.
     *
     * @property level mic RMS, 0 (silence) to 1 (full scale). Emitted often while listening, so
     *   it is the only state that changes at audio-frame rate. Consumers should smooth it.
     */
    public data class Listening(val level: Float) : AssistantState

    /** The utterance has ended and speech to text is running. */
    public data object Transcribing : AssistantState

    /** The utterance is being routed, and the tool or the language model is working on it. */
    public data object Thinking : AssistantState

    /**
     * The voice is speaking.
     *
     * @property text what is being spoken, for the live transcript.
     */
    public data class Speaking(val text: String) : AssistantState

    /**
     * The assistant asked a yes or no question and is waiting for the answer, by voice or by
     * [AssistantSession.confirm]. Nothing in [action] has happened yet.
     *
     * @property prompt the question, as spoken, for example "Send 'On my way' to Rahul?".
     * @property action what happens if the user says yes.
     */
    public data class AwaitingConfirmation(
        val prompt: String,
        val action: PendingAction,
    ) : AssistantState

    /**
     * Something went wrong.
     *
     * @property message short text fit to show and to speak, without technical detail.
     * @property recoverable true if the user can simply try again. False if the session cannot
     *   continue, for example because no model could be loaded, and needs attention in Crew or
     *   Settings first.
     */
    public data class Error(val message: String, val recoverable: Boolean) : AssistantState
}
