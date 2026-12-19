package dev.pitcrew.runtime.sherpa

import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Brings a quiet recording up to a level the speech model handles well, without ever clipping.
 *
 * A phone on a dashboard hears a driver at a fraction of full scale. The gain aims at a target loudness
 * (RMS), is capped so noise is not amplified into speech, and is reduced further so the loudest sample
 * stays below [peakCeiling]. A recording that is already loud is left alone, except that one that would
 * clip is turned down.
 */
public object AudioNormalizer {
    public const val TARGET_RMS: Float = 0.08f
    public const val MAX_GAIN: Float = 8f
    public const val PEAK_CEILING: Float = 0.95f

    /** Below this loudness the recording is silence or hiss, and amplifying it only helps the model invent words. */
    public const val NOISE_FLOOR_RMS: Float = 0.002f

    /** Returns a normalized copy of [pcm], or [pcm] itself when there is nothing to change. */
    public fun normalize(pcm: FloatArray): FloatArray {
        if (pcm.isEmpty()) return pcm
        var peak = 0f
        var sumSquares = 0.0
        for (sample in pcm) {
            val a = abs(sample)
            if (a > peak) peak = a
            sumSquares += sample.toDouble() * sample
        }
        val rms = sqrt(sumSquares / pcm.size).toFloat()
        if (rms < NOISE_FLOOR_RMS || peak == 0f) return pcm
        val wanted = (TARGET_RMS / rms).coerceIn(1f, MAX_GAIN)
        val gain = minOf(wanted, PEAK_CEILING / peak)
        if (gain in 0.99f..1.01f) return pcm
        return FloatArray(pcm.size) { pcm[it] * gain }
    }
}
