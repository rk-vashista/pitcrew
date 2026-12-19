package dev.pitcrew.runtime.llama

import dev.pitcrew.core.GenerationOptions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test

class NativeSamplingTest {
    @Test
    fun mapsAllFields() {
        val sampling = GenerationOptions(
            maxTokens = 64, temperature = 0.3f, topP = 0.8f, minP = 0.1f, seed = 42,
        ).toNativeSampling()
        assertEquals(NativeSampling(64, 0.3f, 0.8f, 0.1f, 42, greedy = false), sampling)
    }

    @Test
    fun missingSeedMeansRandom() {
        assertEquals(RANDOM_SEED, GenerationOptions().toNativeSampling().seed)
    }

    @Test
    fun greedyFlagIsKept() {
        assertTrue(GenerationOptions(greedy = true).toNativeSampling().greedy)
        assertFalse(GenerationOptions().toNativeSampling().greedy)
    }

    @Test
    fun zeroTemperatureIsGreedy() {
        assertTrue(GenerationOptions(temperature = 0f).toNativeSampling().greedy)
    }

    @Test
    fun configDefaultsMatchTheDesign() {
        val config = LlamaConfig()
        assertEquals(2048, config.contextSize)
        assertEquals(4, config.threads)
        assertTrue(config.useMmap)
    }

    @Test
    fun configRejectsNonsense() {
        assertThrows(IllegalArgumentException::class.java) { LlamaConfig(threads = 0) }
        assertThrows(IllegalArgumentException::class.java) { LlamaConfig(contextSize = 16) }
        assertThrows(IllegalArgumentException::class.java) { LlamaConfig(batchSize = 0) }
    }
}
