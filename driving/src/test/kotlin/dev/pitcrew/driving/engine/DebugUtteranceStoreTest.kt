package dev.pitcrew.driving.engine

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DebugUtteranceStoreTest {
    private val dir = File.createTempFile("utterances", "").also { it.delete(); it.mkdirs() }

    @After
    fun tearDown() {
        dir.deleteRecursively()
    }

    private fun store(enabled: Boolean = true, keep: Int = 5, directory: File? = dir) = DebugUtteranceStore(
        directory = { directory },
        enabled = { enabled },
        scope = CoroutineScope(Dispatchers.Unconfined + Job()),
        keep = keep,
    )

    private fun pcm(seconds: Float) = FloatArray((seconds * 16_000).toInt()) { 0.25f }

    @Test
    fun theWavIsA16KilohertzMonoFileOfTheSameLength() {
        val bytes = Wav.encode(floatArrayOf(0f, 0.5f, -0.5f, 1f))
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals("RIFF", String(bytes, 0, 4))
        assertEquals("WAVE", String(bytes, 8, 4))
        assertEquals(1, buffer.getShort(22).toInt())
        assertEquals(16_000, buffer.getInt(24))
        assertEquals(16, buffer.getShort(34).toInt())
        assertEquals(8, buffer.getInt(40))
        assertEquals(44 + 8, bytes.size)
        assertEquals((0.5f * Short.MAX_VALUE).toInt().toShort(), buffer.getShort(46))
        assertEquals(Short.MAX_VALUE, buffer.getShort(50))
    }

    @Test
    fun anUtteranceIsSavedAsAWavWithItsTranscriptBeside() {
        val s = store()

        val wav = s.write(pcm(1.5f), "pause the music", timestamp = 1_000)

        assertTrue(wav!!.exists())
        assertEquals(44 + 24_000 * 2, wav.length().toInt())
        val text = File(dir, wav.nameWithoutExtension + ".txt").readText()
        assertTrue(text.startsWith("pause the music\n"))
        assertTrue(text.contains("duration=1.50s"))
    }

    @Test
    fun onlyTheLastFiveAreKept() {
        val s = store()

        repeat(8) { s.write(pcm(0.2f), "command $it", timestamp = 1_000L * it) }

        val saved = s.latest()
        assertEquals(5, saved.size)
        assertEquals("newest first", listOf("command 7", "command 6", "command 5", "command 4", "command 3"), saved.map { it.second })
        assertEquals("the transcripts of pruned ones are gone too", 5, dir.listFiles { f -> f.extension == "txt" }!!.size)
    }

    @Test
    fun nothingIsWrittenOutsideADebugBuild() {
        val s = store(enabled = false)

        s.record(pcm(1f), "private words")

        assertEquals(0, dir.listFiles()!!.size)
        assertTrue(s.latest().isEmpty())
    }

    @Test
    fun recordingWritesTheFilesInADebugBuild() {
        val s = store(enabled = true)

        s.record(pcm(1f), "read my messages")

        assertEquals(listOf("read my messages"), s.latest().map { it.second })
    }

    @Test
    fun anUtteranceWithNothingRecognizedSaysSo() {
        val s = store()
        s.write(pcm(1f), "", timestamp = 5)
        assertTrue(File(dir, s.latest().single().first.nameWithoutExtension + ".txt").readText().startsWith("(nothing recognized)"))
    }

    @Test
    fun withoutExternalStorageItDoesNothing() {
        val s = store(directory = null)
        assertNull(s.write(pcm(1f), "x", 1))
        assertFalse(s.latest().isNotEmpty())
    }
}
