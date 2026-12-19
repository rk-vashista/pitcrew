package dev.pitcrew.runtime.sherpa

import kotlin.math.sqrt

/** Loudness helpers for a waveform display. */
internal object AudioLevel {
    /** Root mean square of [samples] in `[0, 1]` for input normalised to `[-1, 1]`; 0 when empty. */
    fun rms(samples: FloatArray, length: Int = samples.size): Float {
        val n = length.coerceIn(0, samples.size)
        if (n == 0) return 0f
        var sum = 0.0
        for (i in 0 until n) sum += samples[i] * samples[i]
        return sqrt(sum / n).toFloat().coerceIn(0f, 1f)
    }
}
