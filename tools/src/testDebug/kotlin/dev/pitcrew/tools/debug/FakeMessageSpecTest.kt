package dev.pitcrew.tools.debug

import org.junit.Assert.assertEquals
import org.junit.Test

class FakeMessageSpecTest {
    private fun parse(
        sender: String? = null,
        text: String? = null,
        texts: String? = null,
        senders: String? = null,
        mode: String? = null,
        gap: Int? = null,
    ) = FakeMessageSpec.parse(sender, text, texts, senders, mode, gap)

    @Test
    fun theOldSingleMessageFormStillWorks() {
        val spec = parse(sender = "Rahul", text = "where are you?")
        assertEquals(listOf("Rahul" to "where are you?"), spec.messages)
        assertEquals(FakeMessageSpec.Mode.UPDATE, spec.mode)
        assertEquals(FakeMessageSpec.DEFAULT_GAP_MILLIS, spec.gapMillis)
    }

    @Test
    fun nothingGivenPostsADefaultMessage() {
        assertEquals(listOf("Test Sender" to "Test message"), parse().messages)
    }

    @Test
    fun aBurstIsSeveralTextsFromOneSender() {
        val spec = parse(sender = "Rahul", texts = "hey|where are you?| call me ")
        assertEquals(listOf("Rahul" to "hey", "Rahul" to "where are you?", "Rahul" to "call me"), spec.messages)
    }

    @Test
    fun aGroupChatTakesAListOfSendersThatRepeats() {
        val spec = parse(texts = "dinner at 8?|I'll bring dessert|great|see you", senders = "Mum|Priya")
        assertEquals(listOf("Mum", "Priya", "Mum", "Priya"), spec.messages.map { it.first })
    }

    @Test
    fun modesAndGapAreChosenAndBounded() {
        assertEquals(FakeMessageSpec.Mode.BATCH, parse(mode = "batch").mode)
        assertEquals(FakeMessageSpec.Mode.SEPARATE, parse(mode = "SEPARATE").mode)
        assertEquals(FakeMessageSpec.Mode.UPDATE, parse(mode = "nonsense").mode)
        assertEquals(0, parse(gap = -5).gapMillis)
        assertEquals(FakeMessageSpec.MAX_GAP_MILLIS, parse(gap = 60_000).gapMillis)
    }

    @Test
    fun aHugeBurstIsCapped() {
        val spec = parse(texts = (1..40).joinToString("|") { "m$it" })
        assertEquals(FakeMessageSpec.MAX_MESSAGES, spec.messages.size)
    }
}
