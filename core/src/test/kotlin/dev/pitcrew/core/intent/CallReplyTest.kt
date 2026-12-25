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
        "", "   ", "what", "who is it", "answer it, no decline it", "hmm", "play some music", "the weather",
    )

    @Test
    fun hesitationsAndPunctuationDoNotMatter() {
        assertEquals(CallReply.ANSWER, CallReply.parse("um, yeah..."))
        assertEquals(CallReply.DECLINE, CallReply.parse("Uh, no!"))
    }

    @Test
    fun declineWinsWheneverBothSidesAppear() = assertReply(
        CallReply.DECLINE,
        "okay decline", "ok decline", "okay google decline", "yes decline it", "yeah no", "no, answer it", "okay, reject it", "sure, ignore it",
    )

    @Test
    fun aBareOkayStillAnswers() = assertReply(CallReply.ANSWER, "okay", "Okay.", "ok", "okay then")

    @Test
    fun theWakePhraseAloneSaysNothing() = assertReply(CallReply.UNKNOWN, "okay google", "Hey Google", "okay we will")

    @Test
    fun theWakePhraseAndTheStrayOkayWeWillAreCutFirst() {
        assertEquals(CallReply.DECLINE, CallReply.parse("Okay Google, decline."))
        assertEquals(CallReply.DECLINE, CallReply.parse("Hey Pitcrew, decline the call", wakePhrase = "Hey Pitcrew"))
        assertEquals(CallReply.DECLINE, CallReply.parse("hey jarvis decline", wakePhrase = "Hey Jarvis"))
        assertEquals(CallReply.ANSWER, CallReply.parse("Okay, we will attend call."))
        assertEquals(CallReply.ANSWER, CallReply.parse("okay we'll answer"))
        assertEquals(CallReply.DECLINE, CallReply.parse("just decline it"))
        assertEquals(CallReply.DECLINE, CallReply.parse("please decline"))
    }

    /** Things the speech model really wrote (or could plausibly write) for a word spoken over a ringtone. */
    @Test
    fun realisticMishearingsOfDecline() = assertReply(
        CallReply.DECLINE,
        "Declared.", "Decline foul.", "decide", "The client.", "the client", "The channel.", "declined", "declining", "decline it", "de cline",
        "the cline", "cut", "cut the call", "Cut the call.", "busy", "I'm busy", "not now", "reject", "rejected",
    )

    @Test
    fun realisticMishearingsOfAnswer() = assertReply(
        CallReply.ANSWER,
        "Attend.", "Attend call.", "attempt", "attempted", "answered", "Answered.", "answering", "accept", "accepted", "take it", "pick up",
        "yes", "yeah", "okay",
    )

    @Test
    fun wordsThatMerelyLookSimilarAreNotMistakenForEither() = assertReply(
        CallReply.UNKNOWN,
        "decimal", "decision", "attention", "reaction", "the weather is wrong", "hello", "who's calling", "who is calling", "what time is it",
        "next song", "pause", "volume up", "read my messages", "tell him I'm driving", "I can't hear you", "one second", "wait",
    )

    @Test
    fun twoVerbsThatDisagreeAreAskedAgain() = assertReply(CallReply.UNKNOWN, "answer decline", "decline answer it", "pick up, no reject")

    @Test
    fun talkInTheCarWhileThePhoneRingsDoesNothing() = assertReply(
        CallReply.UNKNOWN,
        "I don't know who that is", "turn the music down please", "yeah so I told him we will see", "no but listen to this",
        "we should stop for fuel soon", "can you slow down please", "I'm not ready for the exam", "I never liked this ringtone",
        "take that exit on the left", "get it from the shop", "I attended the class yesterday", "what did you decide",
        "the client is waiting", "which channel is this",
    )

    @Test
    fun aLongerSentenceWithAPlainVerbStillCounts() {
        assertReply(CallReply.ANSWER, "I think you should answer it", "can you answer that call for me")
        assertReply(CallReply.DECLINE, "I want you to decline it", "no please don't answer that one")
    }
}
