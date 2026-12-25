package dev.pitcrew.runtime.sherpa

import dev.pitcrew.core.Transcriber
import dev.pitcrew.core.log.PitcrewLog
import dev.pitcrew.core.wake.WakeMatch
import dev.pitcrew.core.wake.WakeMatcher
import kotlinx.coroutines.CancellationException

/**
 * Whether one burst of speech is the wake phrase.
 *
 * @property heard what the model that decided wrote: the main listener's text when its second opinion found the phrase,
 *   otherwise the wake model's.
 * @property match where the phrase is in [heard], or null for a miss.
 * @property score the match's score, or for a miss how close the wake model came.
 * @property threshold the score needed to match.
 * @property fromSecondOpinion true when only the main listener found the phrase.
 */
public class WakeDecision(
    public val heard: String,
    public val match: WakeMatch?,
    public val score: Float,
    public val threshold: Float,
    public val fromSecondOpinion: Boolean,
)

/**
 * The one decision on whether a burst wakes the assistant, used by [WakeListener] while driving and by "Test it", so
 * that the test cannot disagree with the road.
 *
 * The wake model hears the burst first. If it came close without matching, the main listener is asked as well. That
 * only ever adds a wake, never takes one away.
 *
 * @param secondTranscriber the main listener, or null when it is the wake model itself. It is asked for only when
 *   needed, so a caller can load it late; returning null skips the second opinion.
 * @param reach how far below the threshold a score may be and still get a second opinion. 0 turns it off.
 */
public class WakeDecider(
    private val matcher: WakeMatcher,
    private val wakeTranscriber: Transcriber,
    private val secondTranscriber: (suspend () -> Transcriber?)?,
    private val reach: Float = WakeListenerConfig().secondOpinionReach,
) {
    /** Judges [audio], 16 kHz mono, already normalised. */
    public suspend fun decide(audio: FloatArray): WakeDecision {
        val text = wakeTranscriber.transcribe(audio).trim()
        val evaluation = matcher.evaluate(text)
        evaluation.match?.let { return WakeDecision(text, it, it.score, evaluation.threshold, fromSecondOpinion = false) }
        if (reach > 0f && evaluation.bestScore >= evaluation.threshold - reach) {
            secondOpinion(audio)?.let { (heard, found) -> return WakeDecision(heard, found, found.score, evaluation.threshold, fromSecondOpinion = true) }
        }
        return WakeDecision(text, null, evaluation.bestScore, evaluation.threshold, fromSecondOpinion = false)
    }

    /** What the main listener wrote and where the phrase is in it, or null if it is not there or the model failed. */
    private suspend fun secondOpinion(audio: FloatArray): Pair<String, WakeMatch>? {
        val heard = try {
            secondTranscriber?.invoke()?.transcribe(audio)?.trim() ?: return null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            PitcrewLog.w(PitcrewLog.WAKE, "the main listener could not check a near miss", e)
            return null
        }
        val found = matcher.match(heard)
        PitcrewLog.user(PitcrewLog.WAKE) { "near miss checked by the main listener: heard \"$heard\" -> ${if (found != null) "WAKE" else "miss"}" }
        return found?.let { heard to it }
    }

    public companion object {
        /**
         * The part of a capture that driving would judge: its first [WakeListenerConfig.previewSeconds] plus the lead-in.
         */
        public fun judgedPart(pcm: FloatArray, config: WakeListenerConfig = WakeListenerConfig()): FloatArray {
            val limit = ((config.previewSeconds + config.leadInSeconds) * MicRecorder.SAMPLE_RATE).toInt()
            return if (pcm.size <= limit) pcm else pcm.copyOf(limit)
        }
    }
}
