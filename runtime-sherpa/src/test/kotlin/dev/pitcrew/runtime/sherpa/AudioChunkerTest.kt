package dev.pitcrew.runtime.sherpa

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioChunkerTest {
    private val rate = AudioChunker.SAMPLE_RATE

    @Test
    fun `short audio is returned as is`() {
        val pcm = FloatArray(rate * 10) { 0.1f }

        val chunks = AudioChunker.split(pcm)

        assertEquals(1, chunks.size)
        assertSame(pcm, chunks.single())
    }

    @Test
    fun `audio exactly at the limit is not split`() {
        assertEquals(1, AudioChunker.split(FloatArray(rate * 28), maxChunkSeconds = 28f).size)
    }

    @Test
    fun `long audio is split into chunks within the limit that rejoin losslessly`() {
        val pcm = FloatArray(rate * 75) { (it % 97) / 100f }

        val chunks = AudioChunker.split(pcm, maxChunkSeconds = 28f)

        assertEquals(3, chunks.size)
        assertTrue(chunks.all { it.size <= rate * 28 })
        assertArrayEquals(pcm, chunks.reduce { a, b -> a + b }, 0f)
    }

    @Test
    fun `cuts at the quietest point near the limit`() {
        // Loud audio with one silent gap 1.5 s before the 10 s limit.
        val pcm = FloatArray(rate * 25) { 0.5f }
        val gapStart = rate * 85 / 10
        for (i in gapStart until gapStart + rate / 10) pcm[i] = 0f

        val chunks = AudioChunker.split(pcm, maxChunkSeconds = 10f, searchSeconds = 4f)

        val cut = chunks.first().size
        assertTrue("cut at $cut", cut in gapStart..gapStart + rate / 10)
    }

    @Test
    fun `always makes progress on silence`() {
        val chunks = AudioChunker.split(FloatArray(rate * 100), maxChunkSeconds = 28f)

        assertEquals(100 * rate, chunks.sumOf { it.size })
        assertTrue(chunks.all { it.isNotEmpty() })
    }

    @Test
    fun `empty audio gives one empty chunk`() {
        assertEquals(0, AudioChunker.split(FloatArray(0)).single().size)
    }
}
