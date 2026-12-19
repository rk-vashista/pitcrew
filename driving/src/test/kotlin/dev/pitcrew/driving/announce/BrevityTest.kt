package dev.pitcrew.driving.announce

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BrevityTest {
    private fun words(n: Int) = (1..n).joinToString(" ") { "w$it" }

    @Test
    fun longMeansMoreThan25WordsOr160Characters() {
        assertFalse(Brevity.isLong(words(25)))
        assertTrue(Brevity.isLong(words(26)))
        assertFalse(Brevity.isLong("a".repeat(160)))
        assertTrue(Brevity.isLong("a".repeat(161)))
        assertFalse(Brevity.isLong("where are you?"))
    }

    @Test
    fun theExcerptIsTheFirstSentence() {
        assertEquals("We should plan the trip", Brevity.excerpt("We should plan the trip. Then book the hotel. After that the cars."))
    }

    @Test
    fun aLongFirstSentenceIsCutAtFifteenWords() {
        val first = "I was thinking that we could all meet up this weekend at the lake house and then drive up to the mountains together"
        assertEquals(15, Brevity.wordsOf(Brevity.excerpt("$first. And more.")).size)
        assertEquals("I was thinking that we could all meet up this weekend at the lake house", Brevity.excerpt("$first. And more."))
    }

    @Test
    fun anExcerptNeverEndsInPunctuation() {
        assertEquals("Are you coming", Brevity.excerpt("Are you coming? Let me know soon because the table is booked."))
    }

    @Test
    fun aDecimalPointDoesNotEndTheFirstSentence() {
        assertEquals("It costs 3.5 dollars each", Brevity.excerpt("It costs 3.5 dollars each. Pay later."))
    }

    @Test
    fun capCutsAtASentenceAndSaysThereIsMore() {
        val text = "First sentence is here. ".repeat(40)
        val capped = Brevity.cap(text, 100)
        assertTrue(capped.endsWith("…and more."))
        assertTrue(capped.length <= 115)
        assertEquals("short text", Brevity.cap("short text", 100))
    }

    @Test
    fun capCutsAtAWordWhenThereIsNoSentence() {
        val capped = Brevity.cap("word ".repeat(100), 50)
        assertTrue(capped.endsWith("word…and more."))
    }

    @Test
    fun aSummaryLosesItsLeadInMarkdownAndEmoji() {
        assertEquals("moving the meeting to friday", Brevity.sanitizeSummary("The message is about moving the meeting to friday."))
        assertEquals("dinner plans for Saturday", Brevity.sanitizeSummary("**Dinner plans for Saturday** 🍕"))
        assertEquals("what time to leave", Brevity.sanitizeSummary("\"what time to leave\"\nThis is extra"))
    }

    @Test
    fun aSummaryIsCutToFifteenWords() {
        val s = Brevity.sanitizeSummary("about " + (1..30).joinToString(" ") { "word$it" })!!
        assertEquals(15, Brevity.wordsOf(s).size)
    }

    @Test
    fun anUnusableSummaryIsNull() {
        assertNull(Brevity.sanitizeSummary(""))
        assertNull(Brevity.sanitizeSummary("   \n  "))
        assertNull(Brevity.sanitizeSummary("🙂"))
        assertNull(Brevity.sanitizeSummary("."))
    }
}
