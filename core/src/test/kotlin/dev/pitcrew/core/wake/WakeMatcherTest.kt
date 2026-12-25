package dev.pitcrew.core.wake

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WakeMatcherTest {
    private val pitcrew = WakeMatcher("Hey Pitcrew")

    private fun hits(matcher: WakeMatcher, vararg heard: String) = heard.forEach {
        assertNotNull("should wake on: \"$it\"", matcher.match(it))
    }

    private fun misses(matcher: WakeMatcher, vararg heard: String) = heard.forEach {
        val m = matcher.match(it)
        assertNull("should NOT wake on: \"$it\" (score ${m?.score})", m)
    }

    @Test
    fun matchesTheExactPhraseWithOrWithoutPunctuationAndCase() {
        hits(pitcrew, "Hey Pitcrew", "hey pitcrew", "HEY PITCREW", "Hey, Pitcrew.", "Hey Pitcrew!")
    }

    @Test
    fun matchesTheCommonRecogniserSplitsAndSpellings() {
        hits(pitcrew, "Hey pit crew", "hey Pit-crew", "Hey pit-crew.", "hey pick crew", "Hey pitch crew", "hey pit cru", "hey pitcru")
    }

    @Test
    fun matchesNearbySoundsAnAccentedSpeakerProduces() {
        hits(pitcrew, "Hi pit crew", "hay pitcrew", "hey peat crew", "hey Pete crew", "Hey, pitch crew", "he pitcrew")
    }

    @Test
    fun rejectsSpeechThatIsNotThePhrase() {
        misses(
            pitcrew,
            "hey there", "pit stop", "hey crew", "hey everyone", "I need a crew", "okay cool", "pause the music",
            "what time is it", "hey Siri", "hey google", "the pitch is crew", "play some music please", "hello",
        )
    }

    @Test
    fun theCommandInTheSameBreathIsReturned() {
        val m = pitcrew.match("Hey Pitcrew, pause the music.")!!
        assertEquals("pause the music.", m.command)
        assertEquals(0, m.leadingWords)

        assertEquals("pause the music", pitcrew.match("hey pit crew pause the music")!!.command)
        assertEquals("", pitcrew.match("Hey Pitcrew.")!!.command)
    }

    @Test
    fun aPhraseMentionedLaterInASentenceIsNotAWake() {
        misses(pitcrew, "so yesterday I told him to say hey pitcrew and then it just listened")
        assertEquals(1, pitcrew.match("uh hey pitcrew next song")!!.leadingWords)
    }

    @Test
    fun shortPhrasesAreStrictEnoughToNotFireOnEveryWord() {
        val okCrew = WakeMatcher("OK Crew")
        hits(okCrew, "OK Crew", "okay crew", "ok crew play music", "okay, crew")
        misses(okCrew, "okay cool", "ok then", "crew", "okay", "okay good", "I broke the screw", "oh cruel")
    }

    @Test
    fun anyUserPhraseWorks() {
        val copilot = WakeMatcher("Hey Copilot")
        hits(copilot, "hey copilot", "hey co-pilot", "hey co pilot", "Hey, Copilot!")
        misses(copilot, "copilot", "hey there", "hey pit crew")
        hits(WakeMatcher("Computer wake up"), "computer wake up", "computer, wake up now")
        hits(WakeMatcher("Hey Pit Crew"), "hey pitcrew", "Hey Pit Crew", "hey pit-crew")
    }

    @Test
    fun higherSensitivityAcceptsLooserMatches() {
        val tight = WakeMatcher("Hey Pitcrew", sensitivity = 0f)
        val loose = WakeMatcher("Hey Pitcrew", sensitivity = 1f)
        // Looser matching also fires on more of what was heard.
        val borderline = listOf("hey pit group", "hay peat cruise", "hey bit crew", "hey pretzel")
        val tightHits = borderline.count { tight.match(it) != null }
        val looseHits = borderline.count { loose.match(it) != null }
        assertTrue("loose=$looseHits tight=$tightHits", looseHits >= tightHits)
        assertTrue(WakeMatcher.thresholdFor(1f) < WakeMatcher.thresholdFor(0f))
        assertEquals(WakeMatcher.thresholdFor(0.5f), WakeMatcher.thresholdFor(Float.NaN), 0f)
    }

    @Test
    fun emptyAndSymbolTextNeverMatches() {
        misses(pitcrew, "", "   ", "...", "123")
    }

    @Test
    fun scoreIsOneForAnExactMatch() {
        assertEquals(1f, pitcrew.match("hey pitcrew")!!.score, 0.001f)
    }

    @Test
    fun phoneticSkeletonIgnoresVowelsAndSpellingVariants() {
        assertEquals(Phonetic.skeleton("crew"), Phonetic.skeleton("cru"))
        assertEquals(Phonetic.skeleton("phone"), Phonetic.skeleton("fone"))
        assertEquals(Phonetic.skeleton("hey"), Phonetic.skeleton("hay"))
        assertEquals(Phonetic.skeleton("ok"), Phonetic.skeleton("okay"))
    }

    @Test
    fun editSimilarityKnownValues() {
        assertEquals(0.5f, WakeMatcher.editSimilarity("abcd", "abxy"), 0f)
        assertEquals(0f, WakeMatcher.editSimilarity("abc", "xyz"), 0f)
        assertEquals(1f, WakeMatcher.editSimilarity("same", "same"), 0f)
        assertEquals(3, WakeMatcher.levenshtein("kitten", "sitting"))
    }

    @Test
    fun `a word with fewer syllables is not the phrase just because its consonants agree`() {
        val matcher = WakeMatcher("Ok Buddy")
        assertNull(matcher.match("Okay, but I told you already."))
        assertNotNull(matcher.match("Okay, buddy."))
        // What a speech model wrote for synthetic "Okay buddy".
        assertNotNull(matcher.match("K body."))
        assertNotNull(matcher.match("K buddy, pause."))
    }
}
