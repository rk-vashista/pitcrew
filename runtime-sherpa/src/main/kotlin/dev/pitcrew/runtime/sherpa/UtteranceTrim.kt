package dev.pitcrew.runtime.sherpa

/** Picks the part of a recording worth transcribing. */
internal object UtteranceTrim {
    /**
     * Returns the sample range `[start, end)` that covers speech from [speechStart] to
     * [speechEnd] plus [padding] samples on each side, clamped to a recording of [total] samples.
     */
    fun range(total: Int, speechStart: Long, speechEnd: Long, padding: Int): IntRange {
        val start = (speechStart - padding).coerceIn(0, total.toLong()).toInt()
        val end = (speechEnd + padding).coerceIn(start.toLong(), total.toLong()).toInt()
        return start until end
    }
}
