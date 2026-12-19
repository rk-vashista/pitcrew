package dev.pitcrew.core.intent

import dev.pitcrew.core.intent.Confirmation.NO
import dev.pitcrew.core.intent.Confirmation.UNKNOWN
import dev.pitcrew.core.intent.Confirmation.YES
import org.junit.Assert.assertEquals
import org.junit.Test

class ConfirmationTest {
    private fun check(expected: Confirmation, vararg phrases: String, verb: String = "send") {
        for (p in phrases) assertEquals("'$p'", expected, Confirmation.parse(p, verb))
    }

    @Test
    fun yes() = check(
        YES,
        "yes", "Yes.", "yeah", "yep", "yup", "sure", "Sure!", "ok", "okay", "OK, send it", "send it", "Send it.", "send", "yes send it",
        "yes please", "yes please send it", "go ahead", "go ahead and send it", "do it", "confirm", "absolutely", "definitely", "affirmative",
        "that's right", "sounds good", "yes that's correct", "of course", "yeah sure", "sure, go ahead", "perfect", "please do",
    )

    @Test
    fun no() = check(
        NO,
        "no", "No.", "nope", "nah", "cancel", "Cancel that", "don't send", "don't send it", "do not send it", "dont send it", "never mind",
        "nevermind", "stop", "abort", "negative", "wait", "not yet", "hold on", "discard it", "forget it", "no don't send it", "no thanks",
        "not now", "no cancel", "please don't", "not sure",
    )

    @Test
    fun notSendingIsNotSending() {
        // The negation wins over the "send it" inside it.
        check(NO, "don't send it", "do not send that", "never send it", "please don't send it")
    }

    @Test
    fun unknownMeansAskAgain() = check(
        UNKNOWN,
        "", "   ", "um", "what", "maybe", "I don't know", "tell him I'll be late", "yes tell him I'll be late", "send it to Rahul instead",
        "read my messages", "what time is it", "banana", "no send it", "yes no", "okay cancel", "yeah no wait yes",
    ).also { }

    @Test
    fun aLongSentenceNeverCountsAsYes() {
        check(UNKNOWN, "yes I would like you to send it as soon as possible to everyone in the group chat")
    }

    @Test
    fun readOffer() {
        check(YES, "yes", "yes read it", "read it", "read", "sure read it", "go ahead", verb = "read")
        check(NO, "no", "don't read it", "not now", "skip", verb = "read").also { }
    }

    @Test
    fun readItIsNotASendConfirmation() {
        // "read it" must not send a reply by accident.
        check(UNKNOWN, "read it", "read it to me")
    }
}
