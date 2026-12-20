package dev.pitcrew.runtime.sherpa

/** Why a capture ended. */
public enum class EndReason {
    /** The user let go of the push-to-talk button. */
    RELEASED,

    /** Speech was followed by the configured silence. */
    SILENCE,

    /** Nobody spoke within the no-speech timeout. */
    NO_SPEECH,

    /** The recording hit the maximum duration. */
    MAX_DURATION,
}

/**
 * Audio captured by [UtteranceCapture].
 *
 * @property pcm 16 kHz mono samples in `[-1, 1]`. When [speechDetected] is true, leading and
 *   trailing silence is trimmed. Otherwise this is the whole recording, which may be empty.
 * @property endReason what ended the capture.
 * @property speechDetected whether the voice detector heard speech. Skip transcription when
 *   false, since models tend to invent words for silence.
 */
public class Utterance(
    public val pcm: FloatArray,
    public val endReason: EndReason,
    public val speechDetected: Boolean,
) {
    /** Length of [pcm] in seconds. */
    public val durationSeconds: Float get() = pcm.size / MicRecorder.SAMPLE_RATE.toFloat()
}

/**
 * Tuning for [UtteranceCapture]. All durations are in seconds.
 *
 * @property silenceTimeoutSeconds silence after speech that ends the capture.
 * @property noSpeechTimeoutSeconds how long to wait for the user to start talking.
 * @property maxDurationSeconds hard cap on the recording.
 * @property paddingSeconds audio kept before and after the detected speech when trimming.
 * @property zeroGapMillis a run of exactly-zero samples longer than this is the system muting the recording (a Bluetooth
 *   link opening, a route change), not a quiet room: it is logged, and the capture is extended by its length so the
 *   timeouts do not run out while nothing could be heard. 0 turns the check off.
 * @property maxGapExtensionSeconds the most the zero gaps can extend one capture by, so a microphone that stays muted
 *   still ends.
 */
public data class UtteranceConfig(
    val silenceTimeoutSeconds: Float = 0.8f,
    val noSpeechTimeoutSeconds: Float = 6f,
    val maxDurationSeconds: Float = 25f,
    val paddingSeconds: Float = 0.5f,
    val zeroGapMillis: Int = 150,
    val maxGapExtensionSeconds: Float = 5f,
) {
    init {
        require(silenceTimeoutSeconds > 0f && noSpeechTimeoutSeconds > 0f && maxDurationSeconds > 0f) {
            "Timeouts must be positive"
        }
        require(paddingSeconds >= 0f) { "paddingSeconds must not be negative" }
        require(zeroGapMillis >= 0 && maxGapExtensionSeconds >= 0f) { "gap settings must not be negative" }
    }
}
