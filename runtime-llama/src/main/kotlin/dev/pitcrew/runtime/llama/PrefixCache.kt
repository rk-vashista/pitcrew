package dev.pitcrew.runtime.llama

/** Number of leading elements that [a] and [b] have in common. */
internal fun commonPrefixLength(a: IntArray, b: IntArray): Int {
    val limit = minOf(a.size, b.size)
    var i = 0
    while (i < limit && a[i] == b[i]) i++
    return i
}

/**
 * Bookkeeping for the native KV cache, which holds the tokens of the last prompt's cached prefix.
 * It mirrors those token ids so that the diff against the next prompt is plain Kotlin: no JNI, no
 * model, testable on the JVM.
 *
 * The native side does not trust this blindly. It checks [Plan.keep] against what is really in the
 * cache and falls back to evaluating the whole prompt, and it reports what stayed resident, which
 * [record] stores. Not thread-safe: the caller serialises calls, as the reasoner does.
 */
internal class PrefixCache {
    /** What to ask of the native call. */
    data class Plan(
        /** Leading prompt tokens already in the KV cache, which need no evaluation. */
        val keep: Int,
        /** Leading prompt tokens to leave in the cache afterwards. 0 empties it. */
        val retain: Int,
    )

    private var resident: IntArray = IntArray(0)

    /** How many tokens the cache is believed to hold. */
    val residentCount: Int get() = resident.size

    /**
     * Works out what can be reused for [prompt]. [prefix] is the tokenised `cachePrefix`, or null to
     * cache nothing. The diff is on token ids, so a changed prefix, or a changed token anywhere in it,
     * keeps only the part before the change, and an unrelated prompt keeps nothing.
     *
     * At least one token is always left to evaluate, because the reply is sampled from its logits.
     * Only the part of [prefix] that really is the start of [prompt] is retained, so a prefix that
     * tokenises differently at the seam with what follows it is cut back to where they agree.
     */
    fun plan(prompt: IntArray, prefix: IntArray?): Plan {
        val keep = commonPrefixLength(resident, prompt).coerceAtMost(prompt.size - 1).coerceAtLeast(0)
        val retain = if (prefix == null) 0 else commonPrefixLength(prefix, prompt)
        return Plan(keep, retain)
    }

    /** Whether the cache already holds all of [prompt], so that evaluating it would change nothing. */
    fun covers(prompt: IntArray): Boolean = commonPrefixLength(resident, prompt) == prompt.size

    /** Stores what the native call left resident: the first [residentTokens] tokens of [prompt]. */
    fun record(prompt: IntArray, residentTokens: Int) {
        resident = prompt.copyOf(residentTokens.coerceIn(0, prompt.size))
    }

    /** Forgets everything, for a new model or after an error left the cache in an unknown state. */
    fun reset() {
        resident = IntArray(0)
    }
}
