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
        evalDir.deleteRecursively()
    }

    private val evalDir = File.createTempFile("eval", "").also { it.delete(); it.mkdirs() }

    private fun store(enabled: Boolean = true, keep: Int = 5, directory: File? = dir) = DebugUtteranceStore(
        directory = { directory },
        enabled = { enabled },
        scope = CoroutineScope(Dispatchers.Unconfined + Job()),
        keep = keep,
        evalRoot = { evalDir },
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
    fun notesOfATurnWithoutAudioDoNotLandBesideAnEarlierUtterance() {
        val s = store()
        val wav = s.write(pcm(0.5f), "pause", timestamp = 1_000)!!
        s.annotate("turn 1: routed Pause")

        s.nextTurn()
        s.annotate("turn 2: a typed command, no audio")

        val text = File(dir, wav.nameWithoutExtension + ".txt").readText()
        assertTrue(text.contains("turn 1: routed Pause"))
        assertFalse("the next turn's note went elsewhere: $text", text.contains("turn 2"))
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

    @Test
    fun theRollingFolderKeepsSixtyByDefaultAndIsConfigurable() {
        assertEquals(60, DebugUtteranceStore.KEEP)
        val s = DebugUtteranceStore(directory = { dir }, enabled = { true }, scope = CoroutineScope(Dispatchers.Unconfined + Job()))
        repeat(65) { s.write(pcm(0.1f), "command $it", timestamp = 1_000L * it) }
        assertEquals(60, s.latest().size)
        assertEquals("command 64", s.latest().first().second)

        s.keep = 10
        s.write(pcm(0.1f), "command 65", timestamp = 66_000)
        assertEquals(10, s.latest().size)
    }

    @Test
    fun aNoteIsAddedBesideTheLastUtterance() {
        val s = store()
        s.record(pcm(1f), "pause")
        s.annotate("turn 1: routed MediaPause (RULES, 0.95)")
        s.annotate("turn 1: say \"Paused.\"")

        val txt = File(dir, s.latest().single().first.nameWithoutExtension + ".txt").readLines()
        assertEquals("pause", txt.first())
        assertEquals(listOf("turn 1: routed MediaPause (RULES, 0.95)", "turn 1: say \"Paused.\""), txt.takeLast(2))
    }

    @Test
    fun aRecordingSessionNumbersEveryUtteranceAndNeverPrunes() {
        val s = store(keep = 2)
        val folder = s.startEval("script one")!!
        assertEquals("script_one", folder.name)
        assertTrue(s.evaluating)

        repeat(7) { s.record(pcm(0.3f), "line $it") }
        s.annotate("turn 7: routed MediaNext (RULES, 0.95)")
        s.mark("script line 8: say decline")
        s.record(pcm(0.3f), "")

        val result = s.stopEval()!!
        assertEquals(8, result.count)
        assertFalse(s.evaluating)
        assertEquals((1..8).map { "%03d".format(it) }, folder.listFiles { f -> f.extension == "wav" }!!.map { it.nameWithoutExtension }.sorted())
        assertEquals("line 0", File(folder, "001.txt").readLines().first())
        assertTrue(File(folder, "007.txt").readText().contains("turn 7: routed MediaNext"))
        assertTrue(File(folder, "008.txt").readText().startsWith("(nothing recognized)"))
        val index = File(folder, "index.tsv").readLines()
        assertEquals(9, index.size)
        assertTrue(index[0].startsWith("1\t") && index[0].endsWith("\tline 0"))
        assertTrue("the mark sits between the utterances: ${index[7]}", index[7].startsWith("MARK\t") && index[7].endsWith("script line 8: say decline"))
        assertTrue("the rolling folder was left alone", dir.listFiles()!!.isEmpty())
    }

    @Test
    fun afterTheSessionTheRollingFolderIsUsedAgain() {
        val s = store()
        s.startEval(null)
        s.record(pcm(0.2f), "in the session")
        s.stopEval()
        s.record(pcm(0.2f), "after it")
        assertEquals(listOf("after it"), s.latest().map { it.second })
        assertNull(s.stopEval())
    }

    @Test
    fun aSessionNeedsADebugBuild() {
        assertNull(store(enabled = false).startEval("x"))
        assertTrue(evalDir.listFiles()!!.isEmpty())
    }
}
