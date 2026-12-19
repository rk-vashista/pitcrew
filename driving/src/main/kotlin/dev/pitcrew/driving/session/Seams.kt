package dev.pitcrew.driving.session

import dev.pitcrew.core.Speaker
import dev.pitcrew.core.Transcriber
import dev.pitcrew.core.assistant.CrewStatus
import dev.pitcrew.core.intent.IntentRouter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/*
 * The session talks to the outside world only through these small interfaces, so the whole state
 * machine runs on the JVM with fakes and virtual time. The Android implementations live next to
 * the service.
 */

/** Time, injected so tests can run on virtual time. */
internal interface SessionClock {
    /** Monotonic milliseconds, for measuring latency. */
    fun elapsedMillis(): Long

    /** Wall-clock epoch milliseconds, for turn timestamps and "what time is it". */
    fun wallMillis(): Long
}

/** Opens the shared microphone for one utterance. */
internal interface Capturer {
    /**
     * Starts recording at once and returns. [noSpeechTimeoutSeconds] is how long to wait for the
     * user to start talking, or null for the default.
     */
    fun begin(scope: CoroutineScope, noSpeechTimeoutSeconds: Float?): CaptureHandle
}

/** One capture in progress. */
internal interface CaptureHandle {
    val level: StateFlow<Float>

    /** The user let go: end the capture and keep what was heard. */
    fun finish()

    /** Abandon the capture and discard the audio. */
    fun cancel()

    suspend fun await(): Captured
}

/** What a capture heard. [speech] is false when nobody spoke. */
internal class Captured(val pcm: FloatArray, val speech: Boolean)

/** Short sounds and vibration that tell the user when Pitcrew is listening. */
internal interface Cues {
    fun listeningStarted()

    fun listeningEnded()

    object None : Cues {
        override fun listeningStarted() = Unit

        override fun listeningEnded() = Unit
    }
}

/** Answers free-form questions with the thinker. Emits one sentence at a time, at most two. */
internal interface Chatter {
    /** True when a thinker is installed and allowed, so [answer] can produce something. */
    suspend fun isAvailable(): Boolean

    fun answer(question: String): Flow<String>
}

/** Loads and unloads the speech models. The thinker is not here: it loads on first use. */
internal interface ModelLoader {
    /** Loads the listener and the voice, reporting progress through [report]. Never throws for a missing or broken model. */
    suspend fun load(report: (CrewStatus) -> Unit)

    /** Frees everything [load] loaded. */
    fun unload(report: (CrewStatus) -> Unit)

    /** What is installed, without loading anything. */
    suspend fun describe(): CrewStatus

    /** Whether a voice is loaded, so the session knows if speaking can work. */
    val canSpeak: Boolean
}

/** Everything the session needs besides settings, tools and a scope. */
internal class SessionEngines(
    val transcriber: Transcriber,
    val speaker: Speaker,
    /** Rules first, then the model. Used for every utterance. */
    val router: IntentRouter,
    /** Rules only, used to tell a new command from a muddled answer without waking the model. */
    val fastRouter: IntentRouter,
    val chatter: Chatter,
    val capturer: Capturer,
    val loader: ModelLoader,
    val cues: Cues = Cues.None,
)

/** Where the session reports non-private diagnostics. Never given message text. */
internal fun interface SessionLog {
    fun log(line: String)

    companion object {
        val None = SessionLog { }
    }
}
