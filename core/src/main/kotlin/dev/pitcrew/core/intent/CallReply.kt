package dev.pitcrew.core.intent

/**
 * What the user said to "Call from Rahul. Answer?" while the phone rings. Unlike [Confirmation], which makes a bare
 * verb count as a yes only with care, here the asking is over a ringing phone and the cost of a wrong guess is small
 * (a call can be hung up on, or the person calls again), so every natural way of saying it works:
 * "yes", "yeah", "answer", "pick up", "accept", "take it" answer, and "no", "decline", "reject", "not now",
 * "ignore it" decline. A reply that is both ("no, answer it") or neither is [UNKNOWN].
 */
public enum class CallReply {
    ANSWER,
    DECLINE,
    UNKNOWN,
    ;

    public companion object {
        private val declineWords = setOf(
            "no", "nope", "nah", "decline", "declined", "reject", "rejected", "refuse", "ignore", "dismiss", "silence", "voicemail",
            "negative", "busy", "later", "don't", "dont", "not", "never", "cancel", "stop",
        )
        private val declinePhrases = listOf("hang up", "not now", "do not", "send it to voicemail", "cut it", "turn it off")

        private val answerWords = setOf(
            "yes", "yeah", "yep", "yup", "yea", "sure", "ok", "okay", "answer", "answered", "accept", "pickup", "affirmative",
            "absolutely", "definitely", "please", "alright",
        )
        private val answerPhrases = listOf("pick up", "pick it up", "pick that up", "take it", "take the call", "take that", "go ahead", "put them through", "put him through", "put her through", "connect me", "get it", "i'll take it", "ill take it")

        /** Reads [text] as a reply to the call question. */
        public fun parse(text: String): CallReply {
            val words = UtteranceText.words(text)
            if (words.isEmpty()) return UNKNOWN
            val n = words.joinToString(" ")
            // "don't answer" and "do not pick up" decline: the negation is part of the same phrase.
            val negated = Regex("""\b(?:don't|dont|do not|never|not)\b""").containsMatchIn(n)
            val decline = words.any { it in declineWords } || declinePhrases.any { it in n }
            val answer = words.any { it in answerWords } || answerPhrases.any { it in n }
            return when {
                negated -> DECLINE
                decline && answer -> UNKNOWN
                decline -> DECLINE
                answer -> ANSWER
                else -> UNKNOWN
            }
        }
    }
}
