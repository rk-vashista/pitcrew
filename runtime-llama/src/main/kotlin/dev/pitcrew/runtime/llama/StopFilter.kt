package dev.pitcrew.runtime.llama

/**
 * Cuts a text stream at the first of several stop strings. Text that might be the start of a
 * stop string is held back until the next chunk shows whether it is one.
 */
internal class StopFilter(private val stops: List<String>) {
    /** What to emit now, and whether a stop string was found, which ends the stream. */
    data class Result(val emit: String, val stopped: Boolean)

    private val held = StringBuilder()
    private var finished = false

    fun push(text: String): Result {
        if (finished) return Result("", true)
        if (stops.isEmpty()) return Result(text, false)
        held.append(text)

        var cut = -1
        for (stop in stops) {
            val at = held.indexOf(stop)
            if (at >= 0 && (cut < 0 || at < cut)) cut = at
        }
        if (cut >= 0) {
            finished = true
            val emit = held.substring(0, cut)
            held.setLength(0)
            return Result(emit, true)
        }

        val keep = longestPartialStopSuffix()
        val emit = held.substring(0, held.length - keep)
        held.delete(0, held.length - keep)
        return Result(emit, false)
    }

    /** Text still held back when the stream ended without a stop string. */
    fun flush(): String {
        if (finished) return ""
        val rest = held.toString()
        held.setLength(0)
        return rest
    }

    private fun longestPartialStopSuffix(): Int {
        var longest = 0
        for (stop in stops) {
            val limit = minOf(stop.length - 1, held.length)
            for (length in limit downTo longest + 1) {
                if (held.endsWith(stop, length)) {
                    longest = length
                    break
                }
            }
        }
        return longest
    }

    /** True when the last [length] characters of this builder are the first [length] of [stop]. */
    private fun StringBuilder.endsWith(stop: String, length: Int): Boolean {
        val start = this.length - length
        for (i in 0 until length) {
            if (this[start + i] != stop[i]) return false
        }
        return true
    }
}
