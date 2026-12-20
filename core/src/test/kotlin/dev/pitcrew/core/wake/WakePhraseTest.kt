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

    @Test
    fun otherAssistantsHotwordsAreReserved() {
        listOf(
            "ok google", "Okay Google", "OK, Google!", "o.k. google", "Hey Google", "hey siri", "Siri", "alexa", "Hey Alexa",
            "hey bixby", "Hi Bixby", "hey cortana", "Hey Meta", "ok meta", "hello alexa",
        ).forEach { assertNotNull("$it should be reserved", WakePhrase.reservedBy(it)) }
        assertEquals("Google Assistant", WakePhrase.reservedBy("Ok Google"))
    }

    @Test
    fun ordinaryPhrasesAreNotReserved() {
        listOf("Hey Pitcrew", "OK Crew", "Hey Copilot", "Hey Google Maps", "okay moving music", "Hey Alexander", "Hey Metal", "Computer wake up")
            .forEach { assertNull("$it should be free", WakePhrase.reservedBy(it)) }
    }

    @Test
    fun aReservedPhraseStaysValidSoAnOldSettingCanLoadAndBeExplained() {
        assertTrue(WakePhrase.isValid("Ok Google"))
        assertNull(WakePhrase.problem("Ok Google"))
        assertNotNull(WakePhrase.choiceProblem("Ok Google"))
    }

    @Test
    fun theChoiceProblemExplainsWhyAndSuggestsAlternatives() {
        val text = WakePhrase.choiceProblem("ok google")!!
        assertTrue(text, text.contains("Google Assistant"))
        WakePhrase.Suggestions.forEach { assertTrue(text, text.contains(it)) }
        assertNull(WakePhrase.choiceProblem("Hey Pitcrew"))
        // The ordinary problems still come first.
        assertEquals(WakePhrase.problem("hey"), WakePhrase.choiceProblem("hey"))
    }

    @Test
    fun theSuggestionsAreAllUsable() {
        WakePhrase.Suggestions.forEach {
            assertTrue(it, WakePhrase.isValid(it))
            assertNull(it, WakePhrase.reservedBy(it))
        }
    }
}
