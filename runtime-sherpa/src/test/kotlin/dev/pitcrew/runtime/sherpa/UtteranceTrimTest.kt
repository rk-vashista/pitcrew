package dev.pitcrew.runtime.sherpa

import org.junit.Assert.assertEquals
import org.junit.Test

class UtteranceTrimTest {
    @Test
    fun `adds padding on both sides`() {
        assertEquals(800 until 3200, UtteranceTrim.range(total = 10_000, speechStart = 1600, speechEnd = 2400, padding = 800))
    }

    @Test
    fun `clamps to the start of the recording`() {
        assertEquals(0 until 1000, UtteranceTrim.range(total = 10_000, speechStart = 100, speechEnd = 500, padding = 500))
    }

    @Test
    fun `clamps to the end of the recording`() {
        assertEquals(9_300 until 10_000, UtteranceTrim.range(total = 10_000, speechStart = 9_800, speechEnd = 9_900, padding = 500))
    }

    @Test
    fun `speech past the end gives an empty range`() {
        assertEquals(0, UtteranceTrim.range(total = 100, speechStart = 500, speechEnd = 600, padding = 0).count())
    }
}
