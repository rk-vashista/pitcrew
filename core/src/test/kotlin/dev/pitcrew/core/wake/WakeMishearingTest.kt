package dev.pitcrew.core.wake

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What a small speech model really writes for the usual phrases, and what it writes for talk that must not wake
 * the phone. Every row is checked at the default sensitivity (0.5), so a change to the matcher that costs a
 * realistic mishearing, or that wakes on ordinary speech, fails here with the score it got.
 */
class WakeMishearingTest {
    private val default = PitcrewDefaultSensitivity

    private fun failures(phrase: String, rows: List<String>, shouldWake: Boolean, sensitivity: Float = default): List<String> {
        val matcher = WakeMatcher(phrase, sensitivity)
        return rows.mapNotNull { heard ->
            val e = matcher.evaluate(heard)
            if (e.accepted == shouldWake) null
            else "\"$heard\" ${if (shouldWake) "should wake" else "must not wake"} (score ${"%.2f".format(e.bestScore)}, threshold ${"%.2f".format(e.threshold)})"
        }
    }

    private fun check(phrase: String, wakes: List<String>, ignores: List<String>) {
        val problems = failures(phrase, wakes, true) + failures(phrase, ignores, false)
        assertTrue("$phrase:\n" + problems.joinToString("\n"), problems.isEmpty())
    }

    @Test
    fun heyPitcrew() = check(
        "Hey Pitcrew",
        wakes = listOf(
            "Hey Pitcrew", "Hey, Pitcrew.", "hey pit crew", "Hey Pit Crew!", "hey pit-crew", "Hay pit crew", "A pit crew",
            "hey pick crew", "hey pitch crew", "Hey Pete crew", "hey peat crew", "hey, Pitt Crew", "hey pit cru", "hey pitcru",
            "Hey Bit crew", "hey pit crews", "hey petcrew", "hei pitcrew", "he pit crew", "hey pit crew pause the music",
            "Hey pitcrew, what time is it", "uh hey pit crew", "Hey, pitchcrew", "Hey pick crew, next song",
        ),
        ignores = listOf(
            "hey there", "pit stop", "hey crew", "hey everyone", "I need a crew", "okay cool", "pause the music", "what time is it",
            "hey Siri", "hey google", "okay google", "the pitch is crew", "play some music please", "hello", "hey pit stop",
            "pick up the crew", "hey Pete", "hey, it's a crew", "what a crew", "so yesterday I told him to say hey pitcrew and then",
            "he said pit", "hey camera", "hey Priya how are you",
        ),
    )

    @Test
    fun okCrew() = check(
        "ok crew",
        wakes = listOf(
            "OK Crew", "Ok crew.", "okay crew", "Okay, crew", "o.k. crew", "O K crew", "okay cru", "ok kru", "okay Krew", "okey crew",
            "ok grew", "ok crew play music", "okay crew, next song", "kay crew", "oh okay crew", "O.K., Crew!", "okay crue",
        ),
        ignores = listOf(
            "okay, moving music", "okay moving music", "okay let's go", "ok cool", "ok then", "okay good", "okay", "crew", "oh cruel",
            "I broke the screw", "okay thanks", "ok google", "okay google play music", "hey Siri", "okay now", "ok you", "okay so",
            "okay, cruise control", "okay what is that", "okay, play some music",
        ),
    )

    @Test
    fun heyCopilot() = check(
        "Hey Copilot",
        wakes = listOf(
            "Hey Copilot", "hey co-pilot", "hey co pilot", "Hey, copilot.", "hay copilot", "A copilot", "hey Kopilot", "hey cop pilot",
            "hey copilot what's next", "hey co pilots", "hey copilet", "hey cup pilot", "hey co-pilot, read my messages", "hei copilot",
            "he copilot",
        ),
        ignores = listOf(
            "copilot", "hey there", "hey pit crew", "hey copy that", "hey Google", "the copilot said", "hey, what's the plan",
            "hey Cooper", "I copied it", "he is a pilot", "hey coffee", "pilot",
        ),
    )

    @Test
    fun theStoredDefaultIsReasonablyPermissive() {
        // 0.5 is what a fresh install uses; it must take a one-sound slip, and still refuse a phrase that only shares a word.
        assertEquals(0.75f, WakeMatcher.thresholdFor(0.5f), 0.001f)
        assertTrue(WakeMatcher.thresholdFor(0.5f) < 0.8f)
    }

    @Test
    fun aMissReportsHowCloseItCame() {
        val e = WakeMatcher("Hey Pitcrew").evaluate("hey crew")
        assertTrue(!e.accepted)
        assertTrue("a near miss has a score: ${e.bestScore}", e.bestScore in 0.3f..0.75f)
        assertEquals(WakeMatcher.thresholdFor(0.5f), e.threshold, 0f)
        assertEquals(0f, WakeMatcher("Hey Pitcrew").evaluate("").bestScore, 0f)
    }

    @Test
    fun aHitCarriesTheSameEvaluation() {
        val e = WakeMatcher("Hey Pitcrew").evaluate("hey pit crew pause")
        assertTrue(e.accepted)
        assertEquals("pause", e.match!!.command)
        assertEquals(e.match!!.score, e.bestScore, 0f)
    }
}

private const val PitcrewDefaultSensitivity = 0.5f
