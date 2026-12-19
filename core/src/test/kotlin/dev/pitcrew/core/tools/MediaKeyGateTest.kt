package dev.pitcrew.core.tools

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

class MediaKeyGateTest {
    @After
    fun tearDown() {
        MediaKeyGate.owner = null
    }

    @Test
    fun theOwnerStandsDownAroundTheBlockAndResumesAfterwards() {
        val events = mutableListOf<String>()
        MediaKeyGate.owner = object : MediaKeyGate.Owner {
            override fun standDown() { events += "down" }
            override fun resume() { events += "up" }
        }

        val result = MediaKeyGate.withoutOwner { events += "key"; 42 }

        assertEquals(42, result)
        assertEquals(listOf("down", "key", "up"), events)
    }

    @Test
    fun theOwnerResumesEvenWhenTheBlockThrows() {
        val events = mutableListOf<String>()
        MediaKeyGate.owner = object : MediaKeyGate.Owner {
            override fun standDown() { events += "down" }
            override fun resume() { events += "up" }
        }

        runCatching { MediaKeyGate.withoutOwner { error("refused") } }

        assertEquals(listOf("down", "up"), events)
    }

    @Test
    fun withNoOwnerTheBlockJustRuns() {
        assertEquals("ok", MediaKeyGate.withoutOwner { "ok" })
    }
}
