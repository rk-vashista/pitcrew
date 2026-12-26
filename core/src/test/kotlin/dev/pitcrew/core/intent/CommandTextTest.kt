package dev.pitcrew.core.intent

import org.junit.Assert.assertEquals
import org.junit.Test

class CommandTextTest {
    @Test
    fun theWakePhraseAndFillersAreCutOffTheFront() {
        val cases = listOf(
            "Okay Google, pause." to "pause.",
            "ok google next song" to "next song",
            "Hey Google, read my messages" to "read my messages",
            "Okay, we will pause." to "pause.",
            "Okay, we will attend call" to "attend call",
            "we'll skip" to "skip",
            "please pause" to "pause",
            "just skip this" to "skip this",
            "okay please play music" to "play music",
            "Hey Pitcrew, what time is it" to "what time is it",
            "okay can you pause" to "pause",
            "pause" to "pause",
        )
        cases.forEach { (said, expected) -> assertEquals("\"$said\"", expected, CommandText.strip(said)) }
    }

    @Test
    fun theUsersOwnPhraseIsCutToo() {
        assertEquals("pause", CommandText.strip("Hey Jarvis, pause", "Hey Jarvis"))
        assertEquals("pause", CommandText.strip("okay hey jarvis pause", "hey jarvis"))
        // A phrase of two words is cut only when both are there.
        assertEquals("computer pause", CommandText.strip("computer pause", "computer please"))
    }

    @Test
    fun aBareOkayIsKeptByTheLightStripSoItCanStillBeAnAnswer() {
        assertEquals("okay", CommandText.stripWake("okay"))
        assertEquals("Okay, send it", CommandText.stripWake("Okay, send it"))
        assertEquals("attend call", CommandText.stripWake("Okay, we will attend call"))
        assertEquals("decline", CommandText.stripWake("okay google decline"))
    }

    @Test
    fun nothingElseSaidMeansNothingIsLeft() {
        assertEquals("", CommandText.strip("Okay Google"))
        assertEquals("", CommandText.strip("okay"))
    }

    @Test
    fun theWordsOfTheCommandItselfAreNeverCut() {
        assertEquals("tell him we will be late", CommandText.strip("tell him we will be late"))
        assertEquals("play okay google by someone", CommandText.strip("play okay google by someone"))
    }

    @Test
    fun `ok and okay in the wake phrase are the same word`() {
        assertEquals("pause", CommandText.strip("Okay, buddy, pause", "Ok Buddy"))
        assertEquals("pause", CommandText.strip("OK buddy pause", "Okay Buddy"))
    }
}
