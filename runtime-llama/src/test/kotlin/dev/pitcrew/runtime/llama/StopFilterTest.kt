package dev.pitcrew.runtime.llama

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StopFilterTest {
    private fun run(stops: List<String>, vararg chunks: String): Pair<String, Boolean> {
        val filter = StopFilter(stops)
        val out = StringBuilder()
        var stopped = false
        for (chunk in chunks) {
            val result = filter.push(chunk)
            out.append(result.emit)
            if (result.stopped) {
                stopped = true
                break
            }
        }
        if (!stopped) out.append(filter.flush())
        return out.toString() to stopped
    }

    @Test
    fun noStopsPassesEverythingThrough() {
        assertEquals("abc" to false, run(emptyList(), "a", "b", "c"))
    }

    @Test
    fun cutsAtStopInsideOneChunk() {
        assertEquals("hello " to true, run(listOf("END"), "hello END world"))
    }

    @Test
    fun cutsAtStopSplitAcrossChunks() {
        assertEquals("hi" to true, run(listOf("<end>"), "hi<e", "nd>tail"))
    }

    @Test
    fun heldBackPrefixIsReleasedWhenItIsNotAStop() {
        assertEquals("a<en then" to false, run(listOf("<end>"), "a<en", " then"))
    }

    @Test
    fun partialStopAtEndOfStreamIsFlushed() {
        assertEquals("go <e" to false, run(listOf("<end>"), "go <e"))
    }

    @Test
    fun earliestOfSeveralStopsWins() {
        assertEquals("a" to true, run(listOf("zz", "b"), "abzz"))
    }

    @Test
    fun emitsSafeTextImmediately() {
        val filter = StopFilter(listOf("STOP"))
        assertEquals("hello ", filter.push("hello S").emit)
        assertFalse(filter.push("TO").stopped)
        assertTrue(filter.push("P").stopped)
    }

    @Test
    fun nothingAfterStop() {
        val filter = StopFilter(listOf("x"))
        assertTrue(filter.push("ax").stopped)
        assertEquals("", filter.push("more").emit)
        assertEquals("", filter.flush())
    }
}
