package dev.pitcrew.core.log

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class PitcrewLogTest {
    private val lines = mutableListOf<Triple<Int, String, String>>()

    @Before
    fun setUp() {
        PitcrewLog.sink = LogSink { p, t, m -> lines += Triple(p, t, m) }
    }

    @After
    fun tearDown() {
        PitcrewLog.debug = false
    }

    @Test
    fun warningsAndErrorsAlwaysLog() {
        PitcrewLog.debug = false
        PitcrewLog.w("PitcrewX", "bad")
        PitcrewLog.e("PitcrewX", "worse", IllegalStateException("boom"))
        assertEquals(2, lines.size)
        assertEquals(5, lines[0].first)
        assertEquals(6, lines[1].first)
        assertTrue(lines[1].third.contains("IllegalStateException"))
    }

    @Test
    fun infoDebugAndUserTextStayOutOfReleaseBuilds() {
        PitcrewLog.debug = false
        var evaluated = false
        PitcrewLog.i("PitcrewX", "state")
        PitcrewLog.d("PitcrewX", "detail")
        PitcrewLog.user("PitcrewX") { evaluated = true; "pause the music" }
        assertTrue(lines.isEmpty())
        assertTrue("the message must not even be built", !evaluated)
    }

    @Test
    fun debugBuildsLogEverything() {
        PitcrewLog.debug = true
        PitcrewLog.i("PitcrewX", "state")
        PitcrewLog.d("PitcrewX", "detail")
        PitcrewLog.user("PitcrewX") { "pause the music" }
        assertEquals(listOf(4, 3, 3), lines.map { it.first })
    }

    @Test
    fun aFailingSinkNeverThrows() {
        PitcrewLog.sink = LogSink { _, _, _ -> error("sink down") }
        PitcrewLog.w("PitcrewX", "still fine")
    }
}
