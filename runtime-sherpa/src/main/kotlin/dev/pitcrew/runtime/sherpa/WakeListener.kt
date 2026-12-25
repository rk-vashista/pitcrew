package dev.pitcrew.runtime.sherpa

import dev.pitcrew.core.Transcriber
import dev.pitcrew.core.log.PitcrewLog
import dev.pitcrew.core.wake.WakeEvaluation
import dev.pitcrew.core.wake.WakeMatch
import dev.pitcrew.core.wake.WakeMatcher
import java.io.File
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

/**
 * The wake phrase was heard.
 *
 * @property heard what the wake model transcribed, for the debug log and the diagnostics only.
 * @property score how closely [heard] matched the phrase, `0..1`.
 * @property command what the user said after the phrase in the same breath, transcribed by the listener,
 *   or empty when only the phrase was said. A non-empty command should be handled as if it had been
 *   spoken after the tone; an empty one should open a capture.
 * @property preRollSeconds how much audio to take from before the capture starts so that a command begun
 *   while the phrase was still being recognised is not cut. It starts after the phrase.
 * @property decodeMillis how long the wake model took on the burst, and any re-transcription.
 * @property audio the burst the phrase and the command were heard in, 16 kHz mono, for the debug recorder. Never kept or written in a release build.
 */
public data class WakeEvent(
    val heard: String,
    val score: Float,
    val command: String,
    val preRollSeconds: Float,
    val decodeMillis: Long,
    val audio: FloatArray? = null,
) {
    // The audio is not part of what makes two events equal.
    override fun equals(other: Any?): Boolean = other is WakeEvent && heard == other.heard && score == other.score && command == other.command &&
        preRollSeconds == other.preRollSeconds && decodeMillis == other.decodeMillis

    override fun hashCode(): Int = listOf(heard, score, command, preRollSeconds, decodeMillis).hashCode()
}

/** Tuning for [WakeListener]. Durations in seconds. */
public data class WakeListenerConfig(
    /** A burst is judged on at most this much of its start; longer speech is judged on its first words. */
    val previewSeconds: Float = 2.5f,
    /** A burst longer than this is cut off. */
    val maxBurstSeconds: Float = 12f,
    /** Speech shorter than this cannot be a two-word phrase and is not decoded. */
    val minBurstSeconds: Float = 0.45f,
    /** Audio from before the detector noticed speech, so the first sound of a burst is not clipped. */
    val leadInSeconds: Float = 0.3f,
    /** After a wake, bursts are ignored for this long. */
    val cooldownSeconds: Float = 1.5f,
    /** After Pitcrew finishes speaking or a turn ends, the microphone is ignored for this long (the voice's tail). */
    val settleSeconds: Float = 0.8f,
    /**
     * A burst the wake model scored within this much below the threshold is heard again by the main listener, when that
     * is another model, and wakes if the phrase is there. 0 turns the second opinion off.
     */
    val secondOpinionReach: Float = 0.35f,
)

/** Counters for measuring the listener on a device. All times in milliseconds. */
public class WakeStats {
    private val _frames = AtomicLong()
    private val _bursts = AtomicLong()
    private val _decoded = AtomicLong()
    private val _decodeMillis = AtomicLong()
    private val _slowestMillis = AtomicLong()
    private val _wakes = AtomicLong()
    private val _audioMillis = AtomicLong()

    /** Frames the listener looked at. */
    public val frames: Long get() = _frames.get()

    /** Speech bursts the detector found. */
    public val bursts: Long get() = _bursts.get()

    /** Bursts that were transcribed. */
    public val decoded: Long get() = _decoded.get()

    /** Total time spent transcribing bursts. */
    public val decodeMillis: Long get() = _decodeMillis.get()

    /** The longest single transcription. */
    public val slowestMillis: Long get() = _slowestMillis.get()

    /** Total seconds of audio sent to the wake model, in milliseconds. */
    public val audioMillis: Long get() = _audioMillis.get()

    /** Times the phrase matched. */
    public val wakes: Long get() = _wakes.get()

    internal fun frame() = _frames.incrementAndGet()
    internal fun burst() = _bursts.incrementAndGet()
    internal fun wake() = _wakes.incrementAndGet()
    internal fun decode(audioMs: Long, ms: Long) {
        _decoded.incrementAndGet()
        _decodeMillis.addAndGet(ms)
        _audioMillis.addAndGet(audioMs)
        while (true) {
            val seen = _slowestMillis.get()
            if (ms <= seen || _slowestMillis.compareAndSet(seen, ms)) break
        }
    }
}

/**
 * Listens for the user's wake phrase, with no keyword model: a voice-activity detector watches the shared
 * microphone, and each short burst of speech is transcribed by a small speech model and compared with the
 * phrase by [WakeMatcher]. The phrase can therefore be anything the user likes, and a new one needs no
 * download.
 *
 * - **Bursts.** A burst starts when the detector hears speech (with [WakeListenerConfig.leadInSeconds] of
 *   lead-in) and ends when the detector closes it. A burst of up to [WakeListenerConfig.previewSeconds] is
 *   transcribed whole. A longer one is judged on its first seconds; if they match, the listener keeps
 *   collecting until the speech ends and so can take the command that follows in the same breath. If they do
 *   not match, the rest of the burst is ignored without being decoded, which bounds the cost of a radio or
 *   a conversation.
 * - **Second opinion.** The small wake model often writes a near miss of an accented phrase. When the main listener is
 *   a different model, a burst that came close ([WakeListenerConfig.secondOpinionReach]) is transcribed by it too, and
 *   wakes if it wrote the phrase. It only ever adds a wake, never takes one away. See eval/README.md for the measurement.
 * - **Command in the same breath.** When text follows the phrase, the whole burst is transcribed again by
 *   [commandTranscriber] (the main listener) unless that is the model that already did it, and the phrase
 *   is cut off the front of the better text.
 * - **Echo.** While `accepting()` is false (a turn is running, so Pitcrew may be speaking) frames are dropped
 *   and the detector is reset; the microphone stays ignored for [WakeListenerConfig.settleSeconds] after.
 * - **Debounce.** After a wake nothing is judged for [WakeListenerConfig.cooldownSeconds].
 *
 * Transcribers are used but not owned. One instance serves one [run] at a time.
 */
public class WakeListener internal constructor(
    private val vad: SpeechDetector,
    private val wakeTranscriber: Transcriber,
    private val commandTranscriber: Transcriber,
    private val matcher: WakeMatcher,
    private val config: WakeListenerConfig = WakeListenerConfig(),
    private val clock: () -> Long = System::currentTimeMillis,
) : AutoCloseable {
    /** Measurements since this listener was created. */
    public val stats: WakeStats = WakeStats()

    private val frameMillis = 50
    private val leadInFrames = (config.leadInSeconds * 1000 / frameMillis).toInt().coerceAtLeast(0)
    private val previewFrames = (config.previewSeconds * 1000 / frameMillis).toInt()
    private val maxFrames = (config.maxBurstSeconds * 1000 / frameMillis).toInt()
    private val minFrames = (config.minBurstSeconds * 1000 / frameMillis).toInt()

    private val lead = ArrayDeque<FloatArray>()
    private var burst: ArrayList<FloatArray>? = null
    private var burstId = 0L
    private var previewSent = false
    private var paused = false
    private var ignoreUntil = 0L

    /** False after a pause until the detector has seen quiet, so speech already under way is never judged from its middle. */
    private var armed = false
    private var leadCount = 0

    // Written by the processing coroutine only.
    private var cooldownUntil = 0L
    private var pendingPreview: Pair<Long, WakeMatch>? = null

    private enum class Kind { COMPLETE, PREVIEW, LONG_END }

    private class Burst(val id: Long, val kind: Kind, val pcm: FloatArray, val closedAt: Long)

    /**
     * Listens to [frames] until the flow ends or the caller cancels. [accepting] says whether a wake would be
     * acted on now; [onWake] is called for each wake, one at a time.
     */
    public suspend fun run(frames: Flow<FloatArray>, accepting: () -> Boolean, onWake: suspend (WakeEvent) -> Unit) {
        val queue = Channel<Burst>(capacity = QUEUE, onBufferOverflow = BufferOverflow.DROP_OLDEST)
        try {
            coroutineScope {
                val processor = launch {
                    for (b in queue) {
                        try {
                            process(b, accepting, onWake)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            // A recogniser that is not loaded or was released must cost one burst, not the app.
                            pendingPreview = null
                            PitcrewLog.w(TAG, "a burst could not be judged", e)
                        }
                    }
                }
                try {
                    frames.collect { segment(it, accepting, queue) }
                } finally {
                    queue.close()
                    processor.cancel()
                }
            }
        } catch (e: CancellationException) {
            throw e
        }
    }

    override fun close() {
        vad.close()
    }

    // ------------------------------------------------------------------ finding bursts

    private fun segment(frame: FloatArray, accepting: () -> Boolean, queue: Channel<Burst>) {
        stats.frame()
        val now = clock()
        if (!accepting()) {
            if (!paused) {
                paused = true
                armed = false
                burst = null
                lead.clear()
                vad.reset()
            }
            ignoreUntil = now + (config.settleSeconds * 1000).toLong()
            return
        }
        if (now < ignoreUntil) {
            armed = false
            return
        }
        paused = false

        vad.accept(frame) // the segments it returns are not needed: bursts are cut here, to see them as they start
        val speaking = vad.isSpeechDetected
        val current = burst
        if (current == null) {
            if (!speaking) armed = true
            if (speaking && armed) {
                leadCount = lead.size
                val fresh = ArrayList<FloatArray>(lead)
                fresh += frame
                burst = fresh
                previewSent = false
                burstId++
                stats.burst()
            } else if (!speaking) {
                lead += frame
                if (lead.size > leadInFrames) lead.removeFirst()
            }
            return
        }
        if (speaking && current.size < maxFrames) current += frame
        if (!speaking || current.size >= maxFrames) {
            finish(current, now, queue, stillSpeaking = speaking)
            return
        }
        if (!previewSent && current.size >= previewFrames + leadInFrames) {
            previewSent = true
            queue.trySend(Burst(burstId, Kind.PREVIEW, join(current), now))
        }
    }

    private fun finish(frames: List<FloatArray>, now: Long, queue: Channel<Burst>, stillSpeaking: Boolean) {
        burst = null
        lead.clear()
        // The detector keeps reporting speech for its closing delay after the last word; drop most of that quiet.
        val hang = if (stillSpeaking) 0 else (vad.closeDelaySeconds * 1000 / frameMillis).toInt() - KEEP_TAIL_FRAMES
        val kept = if (hang > 0 && frames.size > hang) frames.subList(0, frames.size - hang) else frames
        if (kept.size - leadCount < minFrames) return
        // A burst that was already judged on its start is only sent again if that start matched; the processor decides.
        queue.trySend(Burst(burstId, if (previewSent) Kind.LONG_END else Kind.COMPLETE, join(kept), now))
    }

    private fun join(frames: List<FloatArray>): FloatArray {
        val out = FloatArray(frames.sumOf { it.size })
        var at = 0
        for (f in frames) {
            f.copyInto(out, at)
            at += f.size
        }
        return out
    }

    // ------------------------------------------------------------------ judging bursts

    private suspend fun process(b: Burst, accepting: () -> Boolean, onWake: suspend (WakeEvent) -> Unit) {
        if (clock() < cooldownUntil || !accepting()) {
            pendingPreview = null
            return
        }
        val started = clock()
        if (b.kind == Kind.LONG_END) {
            val (id, match) = pendingPreview ?: return
            pendingPreview = null
            if (id != b.id) return
            wake(b, match, wakeText = null, started, onWake, accepting)
            return
        }
        // Judge at most the preview length of a COMPLETE or PREVIEW burst; bursts only get longer if they match.
        val audio = AudioNormalizer.normalize(b.pcm)
        var text = wakeTranscriber.transcribe(audio).trim()
        var took = clock() - started
        stats.decode(audio.size * 1000L / MicRecorder.SAMPLE_RATE, took)
        val evaluation = matcher.evaluate(text)
        var match = evaluation.match
        var fromListener = false
        if (match == null && nearly(evaluation)) {
            secondOpinion(audio)?.let { (heard, found) ->
                text = heard
                match = found
                fromListener = true
                took = clock() - started
            }
        }
        // Misses are as useful as hits when the phrase "never works": what the model wrote and how far it was from the threshold.
        PitcrewLog.user(TAG) {
            "burst ${"%.1f".format(audio.size / 16000f)} s, ${b.kind}, $took ms: heard \"$text\" -> score ${"%.2f".format(evaluation.bestScore)} " +
                "vs threshold ${"%.2f".format(evaluation.threshold)}: ${if (match != null) "WAKE" else "miss"}"
        }
        if (match == null) {
            PitcrewLog.i(
                TAG,
                "wake miss: burst ${"%.1f".format(audio.size / 16000f)} s decoded in $took ms, score ${"%.2f".format(evaluation.bestScore)} " +
                    "vs threshold ${"%.2f".format(evaluation.threshold)}",
            )
            return
        }
        if (b.kind == Kind.PREVIEW) {
            pendingPreview = b.id to match!!
            return
        }
        wake(b, match!!, text, started, onWake, accepting, fromListener)
    }

    private fun nearly(evaluation: WakeEvaluation): Boolean =
        commandTranscriber !== wakeTranscriber && config.secondOpinionReach > 0f && evaluation.bestScore >= evaluation.threshold - config.secondOpinionReach

    /** What the main listener wrote and where the phrase is in it, or null if it is not there or the model failed. */
    private suspend fun secondOpinion(audio: FloatArray): Pair<String, WakeMatch>? {
        val heard = try {
            commandTranscriber.transcribe(audio).trim()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            PitcrewLog.w(TAG, "the main listener could not check a near miss", e)
            return null
        }
        val found = matcher.match(heard)
        PitcrewLog.user(TAG) { "near miss checked by the main listener: heard \"$heard\" -> ${if (found != null) "WAKE" else "miss"}" }
        return found?.let { heard to it }
    }

    private suspend fun wake(
        b: Burst,
        first: WakeMatch,
        wakeText: String?,
        started: Long,
        onWake: suspend (WakeEvent) -> Unit,
        accepting: () -> Boolean,
        fromListener: Boolean = false,
    ) {
        var heard = wakeText ?: ""
        var match = first
        var command = if (wakeText != null) first.command else ""
        val audio = AudioNormalizer.normalize(b.pcm)
        val sameModel = commandTranscriber === wakeTranscriber
        // The full burst of a long utterance, or any burst with a command after the phrase, goes to the main listener.
        if (wakeText == null || (hasWords(command) && !sameModel && !fromListener)) {
            PitcrewLog.i(TAG, "re-transcribing the burst with the main listener (${if (wakeText == null) "long burst" else "command after the phrase"})")
            val better = try {
                commandTranscriber.transcribe(audio).trim()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                PitcrewLog.w(TAG, "the main listener could not re-transcribe the burst", e)
                ""
            }
            val m = matcher.match(better)
            PitcrewLog.user(TAG) { "main listener heard \"$better\" -> ${if (m != null) "score ${"%.2f".format(m.score)}" else "no match"}" }
            if (m != null) {
                heard = better
                match = m
                command = m.command
            } else if (!sameModel && wakeText == null) {
                val fallback = wakeTranscriber.transcribe(audio).trim() // may throw: process() drops the burst
                val fm = matcher.match(fallback)
                if (fm != null) {
                    heard = fallback
                    match = fm
                    command = fm.command
                }
            } // else: keep the wake model's own remainder for a complete burst
        }
        if (!hasWords(command)) command = ""
        val took = clock() - started
        if (clock() < cooldownUntil || !accepting()) return
        cooldownUntil = clock() + (config.cooldownSeconds * 1000).toLong()
        stats.wake()
        val sinceClose = (clock() - b.closedAt) / 1000f
        // Start the capture just after the phrase ended: the detector closed the burst about its own delay later.
        val preRoll = (sinceClose + vad.closeDelaySeconds * 0.6f).coerceIn(MIN_PRE_ROLL, MAX_PRE_ROLL)
        PitcrewLog.i(
            TAG,
            "wake phrase heard (score ${"%.2f".format(match.score)} vs threshold ${"%.2f".format(matcher.acceptanceThreshold)}, " +
                "command ${command.length} characters, $took ms)",
        )
        onWake(WakeEvent(heard, match.score, command, preRoll, took, audio))
    }

    private fun hasWords(text: String): Boolean = text.count { it.isLetter() } >= 2

    public companion object {
        private const val TAG = PitcrewLog.WAKE
        private const val QUEUE = 4
        private const val KEEP_TAIL_FRAMES = 3
        private const val MIN_PRE_ROLL = 0.3f
        private const val MAX_PRE_ROLL = 1.5f

        /**
         * A listener on the Silero model [vadModel]. The two transcribers must already be loaded; pass the same
         * one twice when the wake model is also the listener.
         */
        public fun create(
            vadModel: File,
            wakeTranscriber: Transcriber,
            commandTranscriber: Transcriber,
            matcher: WakeMatcher,
            config: WakeListenerConfig = WakeListenerConfig(),
        ): WakeListener = WakeListener(
            SherpaVad(
                vadModel,
                VadSettings(threshold = VAD_THRESHOLD, minSilenceSeconds = VAD_SILENCE_SECONDS, minSpeechSeconds = 0.2f, maxSpeechSeconds = 30f),
            ),
            wakeTranscriber,
            commandTranscriber,
            matcher,
            config,
        )

        /** Silero threshold for the idle microphone: a little higher than the capture's, so a noisy cabin is not a stream of bursts. */
        public const val VAD_THRESHOLD: Float = 0.5f

        /** Silence that closes a burst. Long enough to bridge the pause between "Hey" and the name. */
        public const val VAD_SILENCE_SECONDS: Float = 0.45f
    }
}
