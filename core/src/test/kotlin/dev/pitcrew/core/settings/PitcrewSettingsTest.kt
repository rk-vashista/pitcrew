package dev.pitcrew.core.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test

class PitcrewSettingsTest {
    @Test
    fun defaultsMatchTheContract() {
        val settings = PitcrewSettings()

        assertTrue(settings.wakeWordEnabled)
        assertEquals(0.5f, settings.wakeWordSensitivity, 0f)
        assertEquals("Hey Pitcrew", settings.wakePhrase)
        assertTrue(settings.announceMessages)
        assertEquals(MessageReadMode.ALWAYS, settings.readMessageBody)
        assertEquals(6, settings.followUpSeconds)
        assertEquals(1.0f, settings.speechRate, 0f)
        assertFalse(settings.preferSystemVoice)
        assertTrue(settings.useThinker)
        assertTrue(settings.carDevices.isEmpty())
        assertTrue(settings.promptOnCarConnect)
        assertTrue(settings.stopOnCarDisconnect)
        assertFalse(settings.onboardingComplete)
    }

    @Test
    fun acceptsTheEdgesOfEveryRange() {
        PitcrewSettings(wakeWordSensitivity = 0f, speechRate = 0.7f, followUpSeconds = 0)
        PitcrewSettings(wakeWordSensitivity = 1f, speechRate = 1.5f, followUpSeconds = 30)
    }

    @Test
    fun rejectsOutOfRangeValues() {
        listOf(-0.01f, 1.01f, Float.NaN).forEach { value ->
            assertThrows(IllegalArgumentException::class.java) { PitcrewSettings(wakeWordSensitivity = value) }
        }
        listOf(0.69f, 1.51f, Float.NaN).forEach { value ->
            assertThrows(IllegalArgumentException::class.java) { PitcrewSettings(speechRate = value) }
        }
        listOf(-1, 31).forEach { value ->
            assertThrows(IllegalArgumentException::class.java) { PitcrewSettings(followUpSeconds = value) }
        }
    }

    @Test
    fun acceptsTwoToFiveWordsOfLetters() {
        listOf("Hey Pitcrew", "OK Crew", "hey co pilot", "Okay there my trusty crew").forEach {
            assertEquals(it, PitcrewSettings(wakePhrase = it).wakePhrase)
        }
    }

    @Test
    fun rejectsPhrasesThatAreTooShortTooLongOrNotLetters() {
        listOf("", "Pitcrew", "one two three four five six", "Hey Pitcrew 2", "Hey, Pitcrew", "Hey  Pitcrew", " Hey Pitcrew", "a ${"b".repeat(21)}").forEach {
            assertThrows(it, IllegalArgumentException::class.java) { PitcrewSettings(wakePhrase = it) }
        }
    }

    @Test
    fun copyIsValidatedToo() {
        assertThrows(IllegalArgumentException::class.java) { PitcrewSettings().copy(speechRate = 2f) }
    }
}
