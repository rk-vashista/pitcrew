package dev.pitcrew.app

import dev.pitcrew.core.log.PitcrewLog
import java.io.File
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LoggingSetupTest {
    @After
    fun tearDown() {
        PitcrewLog.debug = false
        PitcrewLog.mirror = null
    }

    @Test
    fun `a build that is not debuggable keeps no log file and never asks where one would go`() {
        var asked = false

        configureLogging(debuggable = false) {
            asked = true
            File("unused")
        }

        assertFalse(PitcrewLog.debug)
        assertNull(PitcrewLog.mirror)
        assertFalse(asked)
    }

    @Test
    fun `a debuggable build mirrors the log to a file`() {
        configureLogging(debuggable = true) { File("unused") }

        assertTrue(PitcrewLog.debug)
        assertNotNull(PitcrewLog.mirror)
    }
}
