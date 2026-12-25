package dev.pitcrew.core.assistant

import dev.pitcrew.core.ModelSlot

/**
 * Which model fills each crew slot and whether it is ready. Drives the status strip on the Drive
 * screen and the empty and loading states.
 *
 * @property listener the speech-to-text model ([ModelSlot.LISTENER]).
 * @property thinker the language model ([ModelSlot.THINKER]).
 * @property voice the text-to-speech voice ([ModelSlot.VOICE]).
 */
public data class CrewStatus(
    val listener: CrewMember,
    val thinker: CrewMember,
    val voice: CrewMember,
) {
    /** True when the listener and voice are loaded. The thinker is optional, so none installed is fine. */
    public val isReady: Boolean
        get() = listener.state == LoadState.LOADED &&
            (thinker.state == LoadState.LOADED || thinker.state == LoadState.MISSING) &&
            voice.state == LoadState.LOADED

    public companion object {
        /** Nothing chosen and nothing loaded. The state before [AssistantSession.start]. */
        public val Empty: CrewStatus = CrewStatus(
            listener = CrewMember.Missing,
            thinker = CrewMember.Missing,
            voice = CrewMember.Missing,
        )
    }
}

/**
 * One crew slot.
 *
 * @property name display name of the model, for example "Moonshine tiny". Null when [state] is
 *   [LoadState.MISSING] because no model is installed for the slot.
 * @property state how far loading has got.
 * @property detail optional short text, for example a failure reason when [state] is
 *   [LoadState.FAILED].
 */
public data class CrewMember(
    val name: String?,
    val state: LoadState,
    val detail: String? = null,
) {
    public companion object {
        /** A slot with no installed model. */
        public val Missing: CrewMember = CrewMember(name = null, state = LoadState.MISSING)
    }
}

/** Whether a crew member's model is usable. */
public enum class LoadState {
    /** No model is installed for this slot. */
    MISSING,

    /** The model is being read into memory. */
    LOADING,

    /** The model is loaded and ready. */
    LOADED,

    /** The model is installed but could not be loaded. See [CrewMember.detail]. */
    FAILED,
}
