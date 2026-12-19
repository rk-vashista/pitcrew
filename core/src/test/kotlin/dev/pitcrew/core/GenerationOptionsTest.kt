package dev.pitcrew.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class GenerationOptionsTest {
    @Test
    fun defaultsAreSane() {
        val options = GenerationOptions()
        assertEquals(256, options.maxTokens)
        assertNull(options.seed)
        assertEquals(emptyList<String>(), options.stop)
    }

    @Test
    fun rejectsNonPositiveMaxTokens() {
        assertThrows(IllegalArgumentException::class.java) { GenerationOptions(maxTokens = 0) }
    }

    @Test
    fun rejectsOutOfRangeSampling() {
        assertThrows(IllegalArgumentException::class.java) { GenerationOptions(temperature = -0.1f) }
        assertThrows(IllegalArgumentException::class.java) { GenerationOptions(topP = 1.5f) }
        assertThrows(IllegalArgumentException::class.java) { GenerationOptions(minP = -1f) }
    }

    @Test
    fun rejectsEmptyStopString() {
        assertThrows(IllegalArgumentException::class.java) { GenerationOptions(stop = listOf("")) }
    }

    @Test
    fun cachePrefixIsOptionalAndMustNotBeEmpty() {
        assertEquals(null, GenerationOptions().cachePrefix)
        assertEquals("<bos>", GenerationOptions(cachePrefix = "<bos>").cachePrefix)
        assertThrows(IllegalArgumentException::class.java) { GenerationOptions(cachePrefix = "") }
    }

    @Test
    fun chatMessageKeepsRoleAndContent() {
        val message = ChatMessage(Role.USER, "hello")
        assertEquals(Role.USER, message.role)
        assertEquals("hello", message.content)
    }
}
