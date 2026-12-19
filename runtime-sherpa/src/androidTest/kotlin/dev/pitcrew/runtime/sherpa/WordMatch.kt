package dev.pitcrew.runtime.sherpa

/** Word-level comparison of a transcript against its reference, ignoring case and punctuation. */
object WordMatch {
    fun words(text: String): List<String> =
        text.lowercase().replace(Regex("[^a-z0-9' ]"), " ").split(' ').filter { it.isNotBlank() }

    /** Word error rate: edit distance over words divided by the reference length. */
    fun wordErrorRate(reference: String, hypothesis: String): Float {
        val ref = words(reference)
        val hyp = words(hypothesis)
        var previous = IntArray(hyp.size + 1) { it }
        for (i in 1..ref.size) {
            val current = IntArray(hyp.size + 1)
            current[0] = i
            for (j in 1..hyp.size) {
                val cost = if (ref[i - 1] == hyp[j - 1]) 0 else 1
                current[j] = minOf(previous[j] + 1, current[j - 1] + 1, previous[j - 1] + cost)
            }
            previous = current
        }
        return previous[hyp.size].toFloat() / ref.size
    }
}
