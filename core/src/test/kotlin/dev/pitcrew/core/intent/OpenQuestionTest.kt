package dev.pitcrew.core.intent

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenQuestionTest {
    @Test
    fun `questions and requests the rules do not cover`() {
        listOf(
            "what is the capital of France", "how far is Pune?", "Who won the match yesterday?", "is it going to rain",
            "tell me a joke", "navigate to the office", "remind me to buy milk", "the fuel price today?",
        ).forEach { assertTrue(it, OpenQuestion.matches(it)) }
    }

    @Test
    fun `speech that did not come through`() {
        listOf("", "the channel", "declared", "Decline foul.", "mm hmm", "purple monkey dishwasher", "what", "yeah so the thing is")
            .forEach { assertFalse(it, OpenQuestion.matches(it)) }
    }
}
