package dev.pitcrew.core.wake

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WakePhraseTest {
    @Test
    fun theSuggestionsAreAllValid() {
        WakePhrase.Suggestions.forEach { assertTrue(it, WakePhrase.isValid(it)) }
        assertTrue(WakePhrase.isValid(WakePhrase.DEFAULT))
    }

    @Test
    fun normalizeCollapsesWhitespace() {
        assertEquals("Hey Pitcrew", WakePhrase.normalize("  Hey \t Pitcrew\n"))
        assertEquals(listOf("Hey", "Pitcrew"), WakePhrase.words(" Hey   Pitcrew "))
    }

    @Test
    fun problemsAreExplained() {
        assertNull(WakePhrase.problem("Hey Pitcrew"))
        assertNotNull(WakePhrase.problem("Pitcrew"))
        assertNotNull(WakePhrase.problem("a b c d e f"))
        assertNotNull(WakePhrase.problem("Hey Pitcrew!"))
        assertNotNull(WakePhrase.problem("Hey 2crew"))
    }

    @Test
    fun aPhraseMustAlreadyBeNormalised() {
        assertFalse(WakePhrase.isValid(" Hey Pitcrew"))
        assertFalse(WakePhrase.isValid("Hey  Pitcrew"))
    }

    @Test
    fun acceptsLettersOfOtherAlphabets() {
        assertTrue(WakePhrase.isValid("Hé Équipe"))
    }
}
