package dev.pitcrew.runtime.llama

import org.junit.Assert.assertEquals
import org.junit.Test

class LlamaStatsTest {
    private fun stats(prompt: Int = 100, generated: Int = 41, prefillMs: Double = 500.0, decodeMs: Double = 2000.0) =
        LlamaStats(prompt, generated, prefillMs, decodeMs, loadMs = 10, finishReason = FinishReason.LENGTH)

    @Test
    fun ratesAreTokensOverSeconds() {
        assertEquals(200.0, stats().prefillTokensPerSecond, 1e-9)
        // 40 tokens follow the first one, over two seconds
        assertEquals(20.0, stats().decodeTokensPerSecond, 1e-9)
    }

    @Test
    fun ratesAreZeroWhenNothingWasMeasured() {
        assertEquals(0.0, stats(prefillMs = 0.0).prefillTokensPerSecond, 0.0)
        assertEquals(0.0, stats(generated = 1).decodeTokensPerSecond, 0.0)
        assertEquals(0.0, stats(decodeMs = 0.0).decodeTokensPerSecond, 0.0)
    }

    @Test
    fun cachedTokensAreNotCountedInThePrefillRate() {
        val warm = LlamaStats(600, 5, 50.0, 100.0, loadMs = 10, finishReason = FinishReason.STOP_STRING, reusedTokens = 580)
        assertEquals(20, warm.evaluatedTokens)
        // 20 tokens in 50 ms, not 600.
        assertEquals(400.0, warm.prefillTokensPerSecond, 1e-9)
    }
}
