package dev.pitcrew.core.intent

import org.junit.Assert.assertEquals
import org.junit.Test

class CallReplyTest {
    private fun assertReply(expected: CallReply, vararg said: String) = said.forEach {
        assertEquals("\"$it\"", expected, CallReply.parse(it))
    }

    @Test
    fun theNaturalWaysToSayYesAnswerTheCall() = assertReply(
        CallReply.ANSWER,
        "yes", "Yeah", "yep", "sure", "okay", "answer", "Answer.", "answer it", "answer the call", "pick up", "pick it up", "Pick up the phone.",
        "accept", "accept the call", "take it", "I'll take it", "go ahead", "yes please", "yeah answer it", "put them through",
    )

    @Test
    fun theNaturalWaysToSayNoDeclineTheCall() = assertReply(
        CallReply.DECLINE,
        "no", "Nope", "nah", "decline", "Decline it.", "reject", "reject the call", "not now", "ignore", "ignore it", "hang up",
        "don't answer", "do not pick up", "no don't answer", "send it to voicemail", "I'm busy", "dismiss it",
    )

    @Test
    fun mixedOrUnclearRepliesAreUnknown() = assertReply(
        CallReply.UNKNOWN,
        "", "   ", "what", "who is it", "no, answer it", "yes decline it", "hmm", "play some music", "the weather",
    )

    @Test
    fun hesitationsAndPunctuationDoNotMatter() {
        assertEquals(CallReply.ANSWER, CallReply.parse("um, yeah..."))
        assertEquals(CallReply.DECLINE, CallReply.parse("Uh, no!"))
    }
}
