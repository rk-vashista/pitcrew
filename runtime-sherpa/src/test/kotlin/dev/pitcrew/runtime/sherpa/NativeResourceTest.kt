package dev.pitcrew.runtime.sherpa

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class NativeResourceTest {
    private var freed = 0

    private fun resource() = NativeResource("handle") { freed++ }

    @Test
    fun `close frees an idle resource once`() {
        val resource = resource()

        resource.close()
        resource.close()

        assertEquals(1, freed)
    }

    @Test
    fun `close during use waits for the user to finish`() {
        val resource = resource()

        resource.use {
            resource.close()
            assertEquals("not freed under a running call", 0, freed)
        }

        assertEquals(1, freed)
    }

    @Test
    fun `use after close is rejected`() {
        val resource = resource()
        resource.close()

        assertThrows(IllegalStateException::class.java) { resource.use { } }
    }

    @Test
    fun `use that throws still leaves`() {
        val resource = resource()

        assertThrows(IllegalArgumentException::class.java) { resource.use { throw IllegalArgumentException() } }
        resource.close()

        assertEquals(1, freed)
    }
}
