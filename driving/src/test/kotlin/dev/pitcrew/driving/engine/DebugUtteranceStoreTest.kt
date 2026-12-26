package dev.pitcrew.driving.engine

import dev.pitcrew.core.log.PitcrewLog
import dev.pitcrew.core.wake.JudgedBurst
import dev.pitcrew.core.wake.WakeBurstTap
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
        WakeBurstTap.observer = null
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
    fun byDefaultNothingIsWrittenWhenTheBuildIsNotDebuggable() {
        val before = PitcrewLog.debug
        PitcrewLog.debug = false
        try {
            // The default switch, as the app constructs the store: only PitcrewLog.debug decides.
            val s = DebugUtteranceStore(directory = { dir }, scope = CoroutineScope(Dispatchers.Unconfined + Job()), evalRoot = { evalDir })

            s.record(pcm(1f), "read my messages")
            s.annotate("routed: read")
            assertNull(s.startEval("run1"))
            s.record(pcm(1f), "pause the music")
            s.mark("line 1")

            assertEquals(emptyList<File>(), dir.walkTopDown().filter { it.isFile }.toList())
            assertEquals(emptyList<File>(), evalDir.walkTopDown().filter { it.isFile }.toList())
            assertNull(WakeBurstTap.observer)
        } finally {
            PitcrewLog.debug = before
        }
    }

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

    // ---------------------------------------------------------------- judged wake bursts

    private fun judged(heard: String, accepted: Boolean, score: Float = 0.4f) =
        JudgedBurst(pcm(1.2f), heard, score, threshold = 0.75f, accepted = accepted, kind = "COMPLETE", decodeMillis = 120)

    @Test
    fun everyJudgedBurstIsSavedWithItsPhraseHitsAndMissesAlike() {
        val s = DebugUtteranceStore(
            directory = { dir }, enabled = { true }, scope = CoroutineScope(Dispatchers.Unconfined + Job()), evalRoot = { evalDir },
            wakePhrase = { "Ok Buddy" },
        )
        val folder = s.startEval("wake one")!!
        assertTrue("the listener now has somewhere to report to", WakeBurstTap.observer != null)

        WakeBurstTap.report { judged("Okay, but", accepted = false, score = 0.62f) }
        WakeBurstTap.report { judged("Ok buddy play music", accepted = true, score = 0.97f) }
        WakeBurstTap.report { judged("", accepted = false, score = 0f) }
        s.record(pcm(0.5f), "pause") // a command beside them keeps its own numbering
        val result = s.stopEval()!!

        assertEquals(1, result.count)
        assertEquals(3, result.bursts)
        assertEquals(listOf("burst-001", "burst-002", "burst-003"), folder.listFiles { f -> f.name.startsWith("burst") && f.extension == "wav" }!!.map { it.nameWithoutExtension }.sorted())
        assertEquals(listOf("001"), folder.listFiles { f -> f.name[0].isDigit() && f.extension == "wav" }!!.map { it.nameWithoutExtension })
        val first = File(folder, "burst-001.txt").readLines()
        assertEquals("Okay, but", first[0])
        assertEquals("phrase=Ok Buddy", first[1])
        assertEquals("result=miss score=0.62 threshold=0.75 kind=COMPLETE", first[2])
        assertTrue(File(folder, "burst-002.txt").readText().contains("result=WAKE score=0.97"))
        assertTrue(File(folder, "burst-003.txt").readText().startsWith("(nothing recognized)"))
        val index = File(folder, "bursts.tsv").readLines()
        assertEquals(3, index.size)
        assertEquals(listOf("miss", "WAKE", "miss"), index.map { it.split('\t')[3] })
        assertEquals("Ok Buddy", index[0].split('\t')[7])
        assertEquals("the commands' own index is untouched", 1, File(folder, "index.tsv").readLines().size)
    }

    @Test
    fun nothingIsHandedOutOrKeptOutsideARecordingSession() {
        val s = store()
        assertNull(WakeBurstTap.observer)
        WakeBurstTap.report { error("nobody observes, so the burst must not even be built") }

        s.startEval("x")
        s.stopEval()
        assertNull("the tap is closed again", WakeBurstTap.observer)
        assertTrue(dir.listFiles()!!.isEmpty())
    }

    @Test
    fun aSessionWithBurstsOffNeverOpensTheTap() {
        val s = store()
        val folder = s.startEval("quiet", bursts = false)!!
        assertNull(WakeBurstTap.observer)
        assertNull(s.writeBurst(pcm(1f), judged("x", false), "Ok Buddy", 1))
        s.stopEval()
        assertTrue(folder.listFiles { f -> f.name.startsWith("burst") }!!.isEmpty())
    }

    @Test
    fun burstsStopAtTheCapAndSaySoOnce() {
        val s = store()
        val folder = s.startEval("cap", maxBursts = 3)!!
        repeat(10) { WakeBurstTap.report { judged("burst $it", false) } }
        assertEquals("the count is what was kept", 3, s.stopEval()!!.bursts)
        assertEquals(3, folder.listFiles { f -> f.name.startsWith("burst") && f.extension == "wav" }!!.size)
    }

    @Test
    fun aBurstNeverReceivesTheNotesOfATurnAndNeverReachesTheRollingList() {
        val s = store()
        val folder = s.startEval("notes")!!
        s.record(pcm(0.4f), "pause")
        WakeBurstTap.report { judged("somebody else talking", false) }
        s.annotate("turn 1: routed MediaPause (RULES, 0.95)")
        s.stopEval()

        assertTrue(File(folder, "001.txt").readText().contains("turn 1: routed MediaPause"))
        assertFalse(File(folder, "burst-001.txt").readText().contains("turn 1"))
        assertTrue("TRANSCRIPTS reads the rolling folder only", s.latest().isEmpty())
    }

    @Test
    fun aSessionLabelCanNeverLeaveTheRecordingsFolder() {
        val s = store()
        val outside = File(evalDir.parentFile, "outside-${System.nanoTime()}").also { it.mkdirs() }
        try {
            File(outside, "keep.txt").writeText("keep")
            val dotted = s.startEval("..")!!
            assertEquals(evalDir.canonicalPath, dotted.parentFile!!.canonicalPath)
            s.stopEval()
            val slashed = s.startEval("../${outside.name}")!!
            assertEquals(evalDir.canonicalPath, slashed.parentFile!!.canonicalPath)
            s.stopEval()

            // The same name is made safe the same way, so it finds (and removes) only the folder it made inside the recordings folder.
            assertEquals(DebugUtteranceStore.DeleteResult(1, 0), s.delete("../${outside.name}", all = false))
            assertFalse(slashed.exists())
            assertNull("a bare dot is not a folder name", s.delete(".", all = false))
            assertTrue(File(outside, "keep.txt").exists())
        } finally {
            outside.deleteRecursively()
        }
    }

    @Test
    fun deletingASessionStopsItAndRemovesItsRecordings() {
        val s = store()
        val folder = s.startEval("gone")!!
        s.record(pcm(0.3f), "pause")
        WakeBurstTap.report { judged("x", false) }
        val other = s.run { stopEval(); startEval("stays")!! }
        s.record(pcm(0.3f), "play")

        val result = s.delete("gone", all = false)!!
        assertEquals(1, result.folders)
        assertTrue(result.files > 0)
        assertFalse(folder.exists())
        assertTrue(other.exists())
        assertTrue("the running session was not the one deleted", s.evaluating)

        assertEquals(1, s.delete("stays", all = false)!!.folders)
        assertFalse("the running session was stopped before it was deleted", s.evaluating)
        assertNull(WakeBurstTap.observer)
        assertFalse(other.exists())
    }

    @Test
    fun deletingEverythingClearsTheSessionsAndTheRollingFolder() {
        val s = store()
        s.write(pcm(0.2f), "rolling", 1)
        s.startEval("a")
        s.record(pcm(0.2f), "in a")
        s.stopEval()
        s.startEval("b")
        WakeBurstTap.report { judged("x", false) }

        val result = s.delete(null, all = true)!!

        assertEquals(2, result.folders)
        assertTrue(evalDir.listFiles()!!.isEmpty())
        assertTrue(dir.listFiles()!!.isEmpty())
        assertFalse(s.evaluating)
        assertNull(WakeBurstTap.observer)
    }

    @Test
    fun deletingNeedsToBeToldWhatAndNeedsADebugBuild() {
        val s = store()
        assertNull(s.delete(null, all = false))
        assertNull(store(enabled = false).delete("x", all = true))
    }
}
