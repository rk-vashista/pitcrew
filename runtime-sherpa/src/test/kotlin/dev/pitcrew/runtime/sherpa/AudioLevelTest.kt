package dev.pitcrew.runtime.sherpa

import org.junit.Assert.assertEquals
import org.junit.Test

class AudioLevelTest {
    @Test
    fun `silence is zero`() {
        assertEquals(0f, AudioLevel.rms(FloatArray(100)), 0f)
    }

    @Test
    fun `empty input is zero`() {
        assertEquals(0f, AudioLevel.rms(FloatArray(0)), 0f)
    }

    @Test
    fun `constant signal has that amplitude`() {
        assertEquals(0.5f, AudioLevel.rms(FloatArray(100) { -0.5f }), 1e-6f)
    }

    @Test
    fun `full scale square wave is one`() {
        assertEquals(1f, AudioLevel.rms(FloatArray(64) { if (it % 2 == 0) 1f else -1f }), 1e-6f)
    }

    @Test
    fun `sine wave is amplitude over root two`() {
        val sine = FloatArray(16_000) { kotlin.math.sin(2 * Math.PI * 440 * it / 16_000).toFloat() }

        assertEquals(0.70710678f, AudioLevel.rms(sine), 1e-3f)
    }

    @Test
    fun `only reads the given length`() {
        assertEquals(0.5f, AudioLevel.rms(floatArrayOf(0.5f, 0.5f, 9f, 9f), length = 2), 1e-6f)
    }

    @Test
    fun `clips out of range input to one`() {
        assertEquals(1f, AudioLevel.rms(FloatArray(10) { 3f }), 0f)
    }
}
