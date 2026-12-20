package dev.pitcrew.runtime.sherpa

import dev.pitcrew.core.log.PitcrewLog
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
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
        val result = scope.async(Dispatchers.Default) { collect(recorder.startRecording(), release, 0, 0) }
        return UtteranceSession(recorder.level, result, release) { recorder.stop() }
    }

    /**
     * Like [start], but listens to [mic], which is already open and shared with the wake word spotter,
     * instead of opening the microphone. [finish] and [cancel] end the capture without touching the microphone.
     *
     * @param toneSeconds the voice detector is deaf for this long after the capture starts, so the tone
     *   that says "listening" is not mistaken for speech. The audio itself is kept, so a first word spoken
     *   over the tone is not cut.
     * @param preRollSeconds audio from just before the capture started, to include. Use it after the wake
     *   word, where the user may already be speaking. Never use it after Pitcrew spoke: the microphone
     *   would have caught its own voice.
     */
    public fun startFrom(
        scope: CoroutineScope,
        mic: SharedMic,
        toneSeconds: Float = 0f,
        preRollSeconds: Float = 0f,
    ): UtteranceSession {
        val release = CompletableDeferred<Unit>()
        val frames = if (preRollSeconds > 0f) mic.framesWithPreRoll(preRollSeconds) else mic.frames
        val toneSamples = (toneSeconds * MicRecorder.SAMPLE_RATE).toInt().coerceAtLeast(0)
        // The tone starts with the live audio, after whatever pre-roll came first.
        val toneFrom = if (preRollSeconds > 0f) mic.preRollFrameCount(preRollSeconds) * mic.frameMillis * MicRecorder.SAMPLE_RATE / 1000 else 0
        val result = scope.async(Dispatchers.Default) { collect(frames, release, toneSamples, toneFrom) }
        return UtteranceSession(mic.level, result, release) { }
    }

    private suspend fun collect(frames: Flow<FloatArray>, release: CompletableDeferred<Unit>, toneSamples: Int, toneFrom: Int): Utterance {
        val vad = vadModel?.let { createVad(it, config) }
        try {
            return UtteranceCollector(vad, config, release, toneSamples, toneFrom).collect(frames)
        } finally {
            vad?.close()
        }
    }

    internal companion object {
        /** The detector as the capture uses it, so a device test can run the very same one. */
        fun createVad(model: File, config: UtteranceConfig): SherpaVad = SherpaVad(
            model,
            VadSettings(
                threshold = VAD_THRESHOLD,
                // The detector only splits speech into segments; the capture ends on its own trailing-silence rule.
                minSilenceSeconds = minOf(SEGMENT_SILENCE_SECONDS, config.silenceTimeoutSeconds),
                minSpeechSeconds = MIN_SPEECH_SECONDS,
                maxSpeechSeconds = config.maxDurationSeconds,
            ),
        )

        /** A little lower than Silero's default 0.5, which misses quiet or noisy speech in a car. */
        const val VAD_THRESHOLD = 0.4f

        /** Shortest burst that counts as speech; "no" and "yes" are about this long. */
        const val MIN_SPEECH_SECONDS = 0.2f

        /** Pause that closes a speech segment inside the detector. Shorter than any end-of-command silence. */
        const val SEGMENT_SILENCE_SECONDS = 0.3f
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

/**
 * Consumes frames, decides when an utterance is over and cuts out the speech.
 *
 * The utterance ends once speech has been heard and the audio since the last speech has been silent for
 * [UtteranceConfig.silenceTimeoutSeconds]. A pause shorter than that, between two words or two parts of a
 * command, does not end it, even when the detector closes a segment in the middle.
 *
 * @param toneSamples the detector is fed silence for this many samples from [toneFrom], while the recording
 *   keeps the real audio.
 * @param toneFrom where the start tone begins: after any pre-roll, which came before the tone was played.
 */
internal class UtteranceCollector(
    private val vad: SpeechDetector?,
    private val config: UtteranceConfig,
    private val release: CompletableDeferred<Unit>,
    private val toneSamples: Int = 0,
    private val toneFrom: Int = 0,
) {
    private val sampleRate = MicRecorder.SAMPLE_RATE
    private var buffer = FloatArray(sampleRate * 4)
    private var size = 0
    private val segments = ArrayList<SpeechSegment>()
    private var endReason: EndReason? = null
    private var lastSpeechSample = 0

    // Runs of exactly-zero frames: the system silenced the recording. The part of the recording they cover does not count towards the timeouts.
    private val zeroGapSamples = config.zeroGapMillis * sampleRate / 1000
    private var zeroRun = 0
    private var gapSamples = 0
    private var gapCount = 0

    /** Trailing silence still needed once the detector has closed a segment, since its own wait counted as silence. */
    private val silenceSamples = vad?.let { ((config.silenceTimeoutSeconds - it.closeDelaySeconds).coerceAtLeast(0f) * sampleRate).toInt() } ?: 0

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
        val before = size
        frame.copyInto(buffer, size)
        size += frame.size
        trackZeroGap(frame.size, frame.all { it == 0f })

        vad?.let {
            // The detector gets silence in place of the start tone, so sample positions still line up.
            val heard = if (before >= toneFrom && before < toneFrom + toneSamples) FloatArray(frame.size) else frame
            val completed = it.accept(heard)
            segments += completed
            if (completed.isNotEmpty() || it.isSpeechDetected) lastSpeechSample = counted()
        }
        // Time that counts: what was recorded, less the stretches in which nothing could be heard.
        val seconds = counted().toFloat() / sampleRate
        val speaking = vad != null && (segments.isNotEmpty() || vad.isSpeechDetected)
        endReason = when {
            release.isCompleted -> EndReason.RELEASED
            seconds >= config.maxDurationSeconds || size.toFloat() / sampleRate >= config.maxDurationSeconds + config.maxGapExtensionSeconds -> EndReason.MAX_DURATION
            vad != null && segments.isNotEmpty() && !vad.isSpeechDetected && counted() - lastSpeechSample >= silenceSamples -> EndReason.SILENCE
            vad != null && !speaking && seconds >= config.noSpeechTimeoutSeconds -> EndReason.NO_SPEECH
            else -> null
        }
    }

    /** Samples recorded so far that count towards the timeouts. */
    private fun counted(): Int = size - gapSamples

    /**
     * Notes whether [length] more samples extend a run of exact zeros. A run longer than the configured gap is counted
     * from its start (so the whole gap is added once it is long enough), up to the extension limit, and logged once.
     */
    private fun trackZeroGap(length: Int, zero: Boolean) {
        if (zeroGapSamples <= 0) return
        if (!zero) {
            zeroRun = 0
            return
        }
        val limit = (config.maxGapExtensionSeconds * sampleRate).toInt()
        val before = zeroRun
        zeroRun += length
        val added = when {
            zeroRun < zeroGapSamples -> 0
            before < zeroGapSamples -> zeroRun // the run just became a gap: count what it already covers
            else -> length
        }
        if (added > 0 && before < zeroGapSamples) {
            gapCount++
            PitcrewLog.w(
                PitcrewLog.MIC,
                "the recording was digital silence for more than ${config.zeroGapMillis} ms from ${"%.2f".format((size - zeroRun).toFloat() / sampleRate)} s, " +
                    "so the capture is extended by that gap (gap $gapCount)",
            )
        }
        gapSamples = minOf(gapSamples + added, limit)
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
