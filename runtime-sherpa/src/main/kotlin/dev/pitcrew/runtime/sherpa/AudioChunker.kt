package dev.pitcrew.runtime.sherpa

import kotlin.math.abs

/**
 * Splits long audio into pieces a Whisper model can take. Whisper silently drops everything
 * after about 29.5 s, so each piece stays within [maxChunkSeconds].
 *
 * To avoid cutting through a word, each cut is moved to the quietest short window found in
 * the last [searchSeconds] of a piece.
 */
internal object AudioChunker {
    const val SAMPLE_RATE = 16_000
    const val DEFAULT_MAX_CHUNK_SECONDS = 28f
    private const val SEARCH_SECONDS = 4f
    private const val WINDOW_SAMPLES = SAMPLE_RATE / 20 // 50 ms

    /** Returns [pcm] as consecutive chunks of at most [maxChunkSeconds] seconds each. */
    fun split(
        pcm: FloatArray,
        maxChunkSeconds: Float = DEFAULT_MAX_CHUNK_SECONDS,
        searchSeconds: Float = SEARCH_SECONDS,
    ): List<FloatArray> {
        require(maxChunkSeconds > 0f) { "maxChunkSeconds must be positive" }
        val maxSamples = (maxChunkSeconds * SAMPLE_RATE).toInt()
        if (pcm.size <= maxSamples) return listOf(pcm)

        val searchSamples = (searchSeconds * SAMPLE_RATE).toInt().coerceAtMost(maxSamples / 2)
        val chunks = ArrayList<FloatArray>()
        var start = 0
        while (pcm.size - start > maxSamples) {
            val cut = quietestCut(pcm, from = start + maxSamples - searchSamples, to = start + maxSamples)
            chunks += pcm.copyOfRange(start, cut)
            start = cut
        }
        chunks += pcm.copyOfRange(start, pcm.size)
        return chunks
    }

    /** Picks the centre of the lowest-energy window within `[from, to]`; [to] if none fits. */
    private fun quietestCut(pcm: FloatArray, from: Int, to: Int): Int {
        var bestStart = to - WINDOW_SAMPLES
        var bestEnergy = Float.MAX_VALUE
        var windowStart = from
        while (windowStart + WINDOW_SAMPLES <= to) {
            var energy = 0f
            for (i in windowStart until windowStart + WINDOW_SAMPLES) energy += abs(pcm[i])
            if (energy < bestEnergy) {
                bestEnergy = energy
                bestStart = windowStart
            }
            windowStart += WINDOW_SAMPLES / 2
        }
        return (bestStart + WINDOW_SAMPLES / 2).coerceIn(from + 1, to)
    }
}
