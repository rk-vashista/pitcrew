package dev.pitcrew.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class ModelSlotTest {
    @Test
    fun everySlotHasALabelAndRole() {
        ModelSlot.entries.forEach { slot ->
            assertFalse("$slot has no label", slot.label.isBlank())
            assertFalse("$slot has no role", slot.role.isBlank())
        }
    }

    @Test
    fun listenerIsSpeechToText() {
        assertEquals("The listener", ModelSlot.LISTENER.label)
        assertEquals("Speech to text", ModelSlot.LISTENER.role)
    }

    @Test
    fun wakeWordSlotComesLast() {
        assertEquals("Wake word", ModelSlot.WAKE.label)
        assertEquals("Listens for \u201cHey Pitcrew\u201d", ModelSlot.WAKE.role)
        assertEquals(ModelSlot.WAKE, ModelSlot.entries.last())
    }
}
