package dev.pitcrew.app.benchmark

import java.io.ByteArrayInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class WavReaderTest {
    private fun wav(sampleRate: Int = 16_000, channels: Int = 1, vararg samples: Short): ByteArray {
        val data = ByteBuffer.allocate(samples.size * 2).order(ByteOrder.LITTLE_ENDIAN).apply { samples.forEach { putShort(it) } }.array()
        return ByteBuffer.allocate(44 + data.size).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray()); putInt(36 + data.size); put("WAVE".toByteArray())
            put("fmt ".toByteArray()); putInt(16); putShort(1); putShort(channels.toShort()); putInt(sampleRate)
            putInt(sampleRate * channels * 2); putShort((channels * 2).toShort()); putShort(16)
            put("data".toByteArray()); putInt(data.size); put(data)
        }.array()
    }

    @Test
    fun `reads 16-bit samples as floats in -1 to 1`() {
        val samples = readWav16kMono(ByteArrayInputStream(wav(samples = shortArrayOf(0, 16_384, -32_768))))
        assertEquals(listOf(0f, 0.5f, -1f), samples.toList())
    }

    @Test
    fun `refuses other sample rates and stereo`() {
        assertThrows(IllegalArgumentException::class.java) { readWav16kMono(ByteArrayInputStream(wav(sampleRate = 8_000, samples = shortArrayOf(1)))) }
        assertThrows(IllegalArgumentException::class.java) { readWav16kMono(ByteArrayInputStream(wav(channels = 2, samples = shortArrayOf(1, 2)))) }
    }

    @Test
    fun `the bundled benchmark clip is 6-6 seconds of 16 kHz mono`() {
        // Gradle runs unit tests from the module directory.
        val samples = java.io.File("src/main/assets/benchmark/sample.wav").inputStream().use { readWav16kMono(it) }
        assertEquals(6.625, samples.size / 16_000.0, 0.001)
    }
}
