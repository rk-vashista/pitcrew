package dev.pitcrew.runtime.sherpa

import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.takeWhile

/**
 * Push-to-talk capture. [start] opens the microphone and records until the user lets go
 * ([UtteranceSession.finish]) or, if a voice-activity model was given, until speech is
 * followed by [UtteranceConfig.silenceTimeoutSeconds] of silence.
 *
 * Requires `RECORD_AUDIO` and a visible activity or microphone foreground service; see
 * [MicRecorder].
 *
 * @param vadModel the `silero_vad.onnx` file. Without it only release and the duration cap end a capture.
 */
public class UtteranceCapture(
    private val vadModel: File? = null,
    private val config: UtteranceConfig = UtteranceConfig(),
    private val recorder: MicRecorder = MicRecorder(),
) {
    /** Starts recording in [scope] and returns at once. */
    public fun start(scope: CoroutineScope): UtteranceSession {
        val release = CompletableDeferred<Unit>()
        val result = scope.async(Dispatchers.Default) { collect(recorder.startRecording(), release) }
        return UtteranceSession(recorder.level, result, release) { recorder.stop() }
    }

    /**
     * Like [start], but listens to [mic], which is already open and shared with the wake word spotter,
     * instead of opening the microphone. Frames arriving in the first [skipSeconds] are ignored, so a
     * start tone that the microphone picks up is not mistaken for speech. [finish] and [cancel] end the
     * capture without touching the microphone.
     */
    public fun startFrom(scope: CoroutineScope, mic: SharedMic, skipSeconds: Float = 0f): UtteranceSession {
        val release = CompletableDeferred<Unit>()
        val skipFrames = (skipSeconds * 1000f / recorder.frameMillis).toInt().coerceAtLeast(0)
        val result = scope.async(Dispatchers.Default) {
            collect(mic.frames.drop(skipFrames), release)
        }
        return UtteranceSession(mic.level, result, release) { }
    }

    private suspend fun collect(frames: Flow<FloatArray>, release: CompletableDeferred<Unit>): Utterance {
        val vad = vadModel?.let { SherpaVad(it, VadSettings(minSilenceSeconds = config.silenceTimeoutSeconds, maxSpeechSeconds = config.maxDurationSeconds)) }
        try {
            return UtteranceCollector(vad, config, release).collect(frames)
        } finally {
            vad?.close()
        }
    }
}

/** A capture in progress, returned by [UtteranceCapture.start] or [UtteranceCapture.startFrom]. */
public class UtteranceSession internal constructor(
    /** Loudness of the latest frame, for a waveform display. See [MicRecorder.level]. */
    public val level: StateFlow<Float>,
    private val result: Deferred<Utterance>,
    private val release: CompletableDeferred<Unit>,
    private val stopMic: () -> Unit,
) {
    /** The user let go: ends the capture and makes [await] return what was heard so far. */
    public fun finish() {
        release.complete(Unit)
        stopMic()
    }

    /** Waits for the capture to end, by [finish], silence or a timeout. */
    public suspend fun await(): Utterance = result.await()

    /** Aborts the capture and discards the audio. */
    public fun cancel() {
        result.cancel()
        stopMic()
    }
}

/** Consumes frames, decides when an utterance is over and cuts out the speech. */
internal class UtteranceCollector(
    private val vad: SherpaVad?,
    private val config: UtteranceConfig,
    private val release: CompletableDeferred<Unit>,
) {
    private val sampleRate = MicRecorder.SAMPLE_RATE
    private var buffer = FloatArray(sampleRate * 4)
    private var size = 0
    private val segments = ArrayList<SpeechSegment>()
    private var endReason: EndReason? = null
    private var heardSpeech = false

    suspend fun collect(frames: Flow<FloatArray>): Utterance {
        frames.takeWhile { frame ->
            append(frame)
            endReason == null
        }.collect {}
        val reason = endReason ?: EndReason.RELEASED
        if (reason == EndReason.RELEASED || reason == EndReason.MAX_DURATION) vad?.let { segments += it.flush() }
        return build(reason)
    }

    private fun append(frame: FloatArray) {
        if (size + frame.size > buffer.size) buffer = buffer.copyOf(maxOf(buffer.size * 2, size + frame.size))
        frame.copyInto(buffer, size)
        size += frame.size

        vad?.let {
            segments += it.accept(frame)
            heardSpeech = heardSpeech || it.isSpeechDetected
        }
        val seconds = size.toFloat() / sampleRate
        endReason = when {
            release.isCompleted -> EndReason.RELEASED
            segments.isNotEmpty() -> EndReason.SILENCE
            seconds >= config.maxDurationSeconds -> EndReason.MAX_DURATION
            vad != null && !heardSpeech && seconds >= config.noSpeechTimeoutSeconds -> EndReason.NO_SPEECH
            else -> null
        }
    }

    private fun build(reason: EndReason): Utterance {
        val recording = buffer.copyOf(size)
        if (segments.isEmpty()) return Utterance(recording, reason, speechDetected = false)
        val range = UtteranceTrim.range(
            total = size,
            speechStart = segments.first().startSample,
            speechEnd = segments.last().endSample,
            padding = (config.paddingSeconds * sampleRate).toInt(),
        )
        return Utterance(recording.copyOfRange(range.first, range.last + 1), reason, speechDetected = true)
    }
}
