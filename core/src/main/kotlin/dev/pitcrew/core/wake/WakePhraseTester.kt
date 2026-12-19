package dev.pitcrew.core.wake

/** What "Test it" found out. */
public sealed interface WakeTestResult {
    /** Speech was heard. [matched] says whether [heard] contains the wake phrase. */
    public data class Heard(val heard: String, val matched: Boolean, val score: Float) : WakeTestResult

    /** Nobody spoke within the time allowed. */
    public data object NoSpeech : WakeTestResult

    /** The model that hears the wake phrase is not installed. */
    public data object ModelMissing : WakeTestResult

    /** The microphone could not be used, for example because the permission is missing or another app holds it. */
    public data class Failed(val reason: String) : WakeTestResult
}

/**
 * Lets the user check a wake phrase without starting a driving session: it listens once, for up to
 * [LISTEN_SECONDS], and says what it heard and whether that matches [phrase]. The caller must hold the
 * microphone permission and be visible.
 */
public interface WakePhraseTester {
    /** Listens once. Cancelling the call stops the recording. */
    public suspend fun test(phrase: String, sensitivity: Float): WakeTestResult

    public companion object {
        /** The longest "Test it" listens. */
        public const val LISTEN_SECONDS: Int = 4
    }
}
