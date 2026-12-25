package dev.pitcrew.driving.session

import dev.pitcrew.core.Speaker
import dev.pitcrew.core.Transcriber
import dev.pitcrew.core.assistant.CrewStatus
import dev.pitcrew.core.intent.IntentRouter
import dev.pitcrew.driving.announce.Summarizer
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

/**
 * How one capture listens.
 *
 * @property silenceSeconds how long the speaker must be quiet after speaking for the capture to end.
 *   A command needs room for short pauses between words; a yes or no does not.
 * @property preRollSeconds audio from just before the capture started to include. Only safe right after
 *   the wake word, when nothing of Pitcrew's own was playing: anywhere else the microphone holds its voice.
 */
internal data class CaptureOptions(val silenceSeconds: Float, val preRollSeconds: Float = 0f) {
    companion object {
        /** A spoken command: a pause of a second ends it, shorter pauses between words do not. */
        val Command = CaptureOptions(silenceSeconds = 1.1f)

        /** The wake word was just heard, so the first word of the command may already be under way. */
        val AfterWakeWord = CaptureOptions(silenceSeconds = 1.1f, preRollSeconds = 0.3f)

        /** "Yes", "no", "read it": short answers that should not wait a full second to finish. */
        val Answer = CaptureOptions(silenceSeconds = 0.7f)
    }
}

/** Opens the shared microphone for one utterance. */
internal interface Capturer {
    /**
     * Gets the microphone ready for the capture that [begin] is about to start, and returns when it is. A car's Bluetooth
     * microphone needs a moment to open, and the listening tone must not play, nor the user start speaking, into that
     * gap, so the session calls this first. [allowCarMic] is false while a call rings or runs, when the call owns the
     * Bluetooth link. A capture whose [prepare] was skipped just uses the phone's microphone.
     */
    suspend fun prepare(allowCarMic: Boolean = true) = Unit

    /** [prepare] was called but [begin] will not follow: give back whatever it took. */
    fun cancelPrepared() = Unit

    /**
     * Starts recording at once and returns. [noSpeechTimeoutSeconds] is how long to wait for the
     * user to start talking, or null for the default.
     */
    fun begin(scope: CoroutineScope, noSpeechTimeoutSeconds: Float?, options: CaptureOptions = CaptureOptions.Command): CaptureHandle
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

/**
 * Keeps what was captured, for judging speech recognition. Only the debug build does anything; the
 * session calls it for every capture, with the transcript of what the user said.
 */
internal fun interface UtteranceSink {
    /** [transcript] is empty when nothing was recognized. */
    fun record(pcm: FloatArray, transcript: String)

    /** Adds a line about what became of the utterance recorded last (what it was routed to, what was said back). Debug only. */
    fun annotate(note: String) = Unit

    /** A new turn begins: lines added from now on belong to an utterance recorded in this turn, or to none. Debug only. */
    fun nextTurn() = Unit

    companion object {
        val None = UtteranceSink { _, _ -> }
    }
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
    val utterances: UtteranceSink = UtteranceSink.None,
    /** Says what a long message is about. The default has no model, so long messages use the first words instead. */
    val summarizer: Summarizer = Summarizer.None,
)

/** Where the session reports non-private diagnostics. Never given message text. */
internal fun interface SessionLog {
    fun log(line: String)

    companion object {
        val None = SessionLog { }
    }
}
