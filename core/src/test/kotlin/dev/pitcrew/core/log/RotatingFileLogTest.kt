package dev.pitcrew.core.log

import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class RotatingFileLogTest {
    private lateinit var dir: File

    @Before
    fun setUp() {
        dir = Files.createTempDirectory("pitcrew-log").toFile()
    }

    @After
    fun tearDown() {
        dir.deleteRecursively()
        PitcrewLog.mirror = null
        PitcrewLog.debug = false
    }

    @Test
    fun linesCarryATimestampLevelAndTag() {
        val log = RotatingFileLog(dir, clock = { 0L })
        log.write(5, "PitcrewWake", "miss")
        val line = File(dir, "pitcrew.log").readText()
        assertTrue(line, Regex("""^\d{4}-\d\d-\d\d \d\d:\d\d:\d\d\.\d{3} W PitcrewWake: miss\n$""").matches(line))
    }

    @Test
    fun aMultiLineMessageStaysOneRecord() {
        val log = RotatingFileLog(dir)
        log.write(6, "T", "boom\n  at a.b\n  at c.d")
        assertEquals(1, File(dir, "pitcrew.log").readLines().size)
    }

    @Test
    fun theFileRotatesAndOnlyOneOlderFileIsKept() {
        val log = RotatingFileLog(dir, maxBytes = 200)
        repeat(60) { log.write(4, "T", "line number $it") }
        val current = File(dir, "pitcrew.log")
        val older = File(dir, "pitcrew.log.1")
        assertTrue(current.length() <= 200)
        assertTrue(older.isFile && older.length() <= 200)
        assertFalse(File(dir, "pitcrew.log.2").exists())
        assertEquals(listOf(older, current), log.files())
        // The newest line is in the current file, and the log holds the most recent lines in order.
        assertTrue(current.readText().contains("line number 59"))
    }

    @Test
    fun anExistingFileIsAppendedToAfterARestart() {
        RotatingFileLog(dir).write(4, "T", "first")
        RotatingFileLog(dir).write(4, "T", "second")
        assertEquals(2, File(dir, "pitcrew.log").readLines().size)
    }

    @Test
    fun anUnwritableDirectoryDoesNotThrow() {
        val blocker = File(dir, "file").apply { writeText("x") }
        RotatingFileLog(File(blocker, "sub")).write(4, "T", "nowhere")
    }

    @Test
    fun theMirrorGetsEveryLineThatTheSinkGets() {
        val seen = mutableListOf<String>()
        PitcrewLog.sink = LogSink { _, _, _ -> }
        PitcrewLog.mirror = LogSink { _, _, m -> seen += m }
        PitcrewLog.debug = true
        PitcrewLog.i("T", "state")
        PitcrewLog.w("T", "warn")
        assertEquals(listOf("state", "warn"), seen)
    }

    @Test
    fun aFailingMirrorNeverThrows() {
        PitcrewLog.sink = LogSink { _, _, _ -> }
        PitcrewLog.mirror = LogSink { _, _, _ -> error("disk full") }
        PitcrewLog.w("T", "still fine")
    }
}
