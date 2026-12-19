package dev.pitcrew.runtime.sherpa

import android.util.Log

/** Prints timing lines to logcat (tag `PitcrewBench`) so the numbers are easy to collect. */
object Bench {
    private const val TAG = "PitcrewBench"

    fun load(name: String, millis: Long) {
        Log.i(TAG, "BENCH load  | $name | load_ms=$millis")
    }

    /** Real-time factor: processing time divided by audio duration. Below 1 is faster than real time. */
    fun rtf(name: String, run: String, audioSeconds: Float, processingMillis: Long): Float {
        val rtf = processingMillis / 1000f / audioSeconds
        Log.i(TAG, "BENCH rtf   | $name | $run | audio_s=${"%.2f".format(audioSeconds)} proc_ms=$processingMillis RTF=${"%.3f".format(rtf)}")
        return rtf
    }

    /** Runs [block] and returns its result with the elapsed milliseconds. */
    inline fun <T> timed(block: () -> T): Pair<T, Long> {
        val start = System.nanoTime()
        val result = block()
        return result to (System.nanoTime() - start) / 1_000_000
    }
}
