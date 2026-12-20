package dev.pitcrew.driving.engine

import dev.pitcrew.core.log.PitcrewLog
import dev.pitcrew.runtime.sherpa.SharedMic
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.sqrt

/**
 * Debug builds only. While a phone call is in progress the session lets go of the microphone and listens to nothing, which
 * is the honest default. This opens it once, for [windowMillis], to find out whether Android hands a third-party recorder the
 * call's audio or silences it: it counts the frames that are exactly zero (the system muting the recording, as opposed to a
 * quiet room) and the loudest frame, and logs a verdict. It never keeps, transcribes or sends the audio; only the numbers
 * are logged.
 *
 * Turn it off from adb with `dev.pitcrew.debug.CALL_MIC_PROBE --ez on false` if opening the microphone in a call disturbs it.
 */
internal class CallMicProbe(
    private val mic: SharedMic,
    private val scope: CoroutineScope,
    private val windowMillis: Long = WINDOW_MILLIS,
    private val settleMillis: Long = SETTLE_MILLIS,
    private val enabled: () -> Boolean = { PitcrewLog.debug && on },
) {
    private var job: Job? = null

    /** What the probe saw. */
    data class Result(val frames: Int, val zeroFrames: Int, val peak: Float, val rms: Float) {
        val verdict: String
            get() = when {
                frames == 0 -> "NO FRAMES: the microphone gave nothing at all"
                zeroFrames == frames -> "SILENCED: every frame was exactly zero"
                zeroFrames * 2 > frames -> "MOSTLY SILENCED: more than half the frames were exactly zero"
                else -> "LIVE: the frames carry sound"
            }
    }

    /** The call went off hook: after a moment, listen for [windowMillis] and log what came. Replaces a probe still running. */
    fun start() {
        if (!enabled()) return
        job?.cancel()
        job = scope.launch {
            delay(settleMillis)
            var opened = false
            try {
                mic.open(this)
                opened = true
                val result = measure(mic.frames, windowMillis)
                PitcrewLog.i(
                    PitcrewLog.MIC,
                    "call microphone probe: ${result.frames} frames, ${result.zeroFrames} exactly zero, peak ${"%.4f".format(result.peak)}, " +
                        "rms ${"%.4f".format(result.rms)} -> ${result.verdict}",
                )
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Throwable) {
                PitcrewLog.w(PitcrewLog.MIC, "call microphone probe failed", e)
            } finally {
                if (opened) mic.close()
            }
        }
    }

    /** The call is over: end the probe and wait for the microphone to be let go, so the caller may reopen it. */
    suspend fun stop() {
        val running = job ?: return
        job = null
        running.cancel()
        running.join()
    }

    companion object {
        const val WINDOW_MILLIS = 3_000L
        const val SETTLE_MILLIS = 1_000L

        /** Turned off by the debug broadcast. */
        @Volatile
        var on: Boolean = true

        /** Counts what [frames] delivers for [millis]. */
        suspend fun measure(frames: Flow<FloatArray>, millis: Long): Result {
            var count = 0
            var zero = 0
            var peak = 0f
            var energy = 0.0
            var samples = 0L
            withTimeoutOrNull(millis) {
                frames.collect { frame ->
                    count++
                    var allZero = true
                    for (v in frame) {
                        if (v != 0f) allZero = false
                        val a = kotlin.math.abs(v)
                        if (a > peak) peak = a
                        energy += v.toDouble() * v
                    }
                    samples += frame.size
                    if (allZero) zero++
                }
            }
            return Result(count, zero, peak, if (samples == 0L) 0f else sqrt(energy / samples).toFloat())
        }
    }
}
