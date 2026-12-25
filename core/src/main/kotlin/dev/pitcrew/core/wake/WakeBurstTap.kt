package dev.pitcrew.core.wake

/**
 * One burst of speech that the wake listener judged: it was transcribed and compared with the wake phrase.
 *
 * Misses are as useful as hits when the phrase "never works", so every judged burst is reported, not only the wakes.
 *
 * @property audio the audio that was transcribed, 16 kHz mono floats in `[-1, 1]` (the listener's own array, not to be changed).
 * @property heard what the deciding model wrote for it (the main listener when its second opinion found the phrase), which is
 *   empty when it wrote nothing. It may be anybody's speech.
 * @property score the best matcher score of the burst against the phrase, `0..1`.
 * @property threshold the acceptance threshold the score was held against.
 * @property accepted true when the burst matched, so the listener goes on to wake the assistant.
 * @property kind how the listener cut the burst: `COMPLETE` (judged whole) or `PREVIEW` (the first seconds of a long burst).
 * @property decodeMillis how long the decision took, the second opinion included.
 */
public class JudgedBurst(
    public val audio: FloatArray,
    public val heard: String,
    public val score: Float,
    public val threshold: Float,
    public val accepted: Boolean,
    public val kind: String,
    public val decodeMillis: Long,
)

/** Receives each [JudgedBurst]. */
public fun interface WakeBurstObserver {
    public fun onBurst(burst: JudgedBurst)
}

/**
 * Where the wake listener reports the bursts it judged, for the debug evaluation recorder. It is a plain holder, like
 * [dev.pitcrew.core.tools.MediaKeyGate.owner], so `core` stays free of Android and the listener needs no new parameter.
 *
 * [observer] is null unless a debug build is recording an evaluation session, so a normal run does nothing here and keeps no
 * audio. The listener calls [report] once for every burst it decodes:
 *
 * ```
 * WakeBurstTap.report { JudgedBurst(audio, decision.heard, decision.score, decision.threshold, decision.match != null, b.kind.name, took) }
 * ```
 *
 * The lambda is only run when somebody is observing, and it is inline, so there is no cost otherwise. The observer must not block:
 * it is called on the listener's own thread.
 */
public object WakeBurstTap {
    @Volatile
    public var observer: WakeBurstObserver? = null

    public inline fun report(build: () -> JudgedBurst) {
        val seen = observer ?: return
        seen.onBurst(build())
    }
}
