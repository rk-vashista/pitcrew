package dev.pitcrew.core.intent

import dev.pitcrew.core.wake.Phonetic
import dev.pitcrew.core.wake.WakeMatcher

/**
 * What the user said to "Call from Rahul. Answer?" while the phone rings. Unlike [Confirmation], which makes a bare
 * verb count as a yes only with care, here the asking is over a ringing phone and the cost of a wrong guess is small
 * (a call can be hung up on, or the person calls again), so every natural way of saying it works:
 * "yes", "yeah", "okay", "answer", "pick up", "attend", "accept", "take it" answer, and "no", "decline", "reject",
 * "cut the call", "not now", "ignore it", "busy", "hang up" decline.
 *
 * Three things make it forgiving, because a ringtone and a car are hard on a speech model (on a Pixel "decline" came
 * back as "The channel.", "declared." and "Decline foul.", and "answer the call" as "Okay, we will attend call"):
 *
 * - **The lead-in is cut first**: the wake phrase ("okay google", "hey pitcrew", the user's own) and "okay, we will".
 * - **Words are matched by sound**, not only by spelling: a word of five letters or more that is close enough to
 *   "decline" or "answer" counts ("declared", "decide", "answered"), and a short table holds the mishearings that
 *   look nothing alike ("attempt", "client").
 * - **Decline wins** whenever both sides are present: "okay google decline" is a decline, not the "okay" of an answer. Only
 *   two real verbs that disagree ("answer ... decline") are [UNKNOWN].
 * - **A long sentence is not a reply.** The microphone is open while the phone rings, so it also hears the car. The
 *   longer the sentence, the plainer it must be: a sound-alike counts in up to 3 words, a "yes", "no" or "not" in up to
 *   4, and only a plain verb such as "answer" or "decline" in up to 7. Otherwise "take that exit on the left" answers.
 *   This gate can only turn an answer or a decline into [UNKNOWN].
 */
public enum class CallReply {
    ANSWER,
    DECLINE,
    UNKNOWN,
    ;

    public companion object {
        private val declineWords = setOf(
            "no", "nope", "nah", "decline", "declined", "reject", "rejected", "refuse", "refused", "ignore", "ignored", "dismiss", "silence",
            "voicemail", "negative", "busy", "later", "don't", "dont", "not", "never", "cancel", "stop", "cut", "hangup",
        )

        /** Verbs that really mean "decline", as opposed to a bare "no". */
        private val declineVerbs = setOf("decline", "declined", "reject", "rejected", "refuse", "refused", "ignore", "ignored", "dismiss", "cut", "hangup", "voicemail", "busy")
        private val declinePhrases = listOf("hang up", "hung up", "not now", "do not", "send it to voicemail", "cut it", "turn it off", "end the call", "end call", "end it")

        private val answerWords = setOf(
            "yes", "yeah", "yep", "yup", "yea", "ya", "sure", "ok", "okay", "kay", "answer", "answered", "accept", "accepted", "pickup", "affirmative",
            "absolutely", "definitely", "please", "alright", "attend", "attended",
        )
        private val answerVerbs = setOf("answer", "answered", "accept", "accepted", "pickup", "attend", "attended")
        private val answerPhrases = listOf("pick up", "pick it up", "pick that up", "take it", "take the call", "take that", "go ahead", "put them through", "put him through", "put her through", "connect me", "get it", "i'll take it", "ill take it")

        /**
         * Mishearings of the two key words that sound like them but share few letters. Each one was heard (or is a
         * plausible slip of the same kind); anything merely close in spelling is found by [similarity] instead.
         */
        private val declineAliases = setOf("client", "channel", "cline", "declare", "declared", "declaring", "declining", "decide", "decided", "deckline", "diclein")
        private val answerAliases = setOf("attempt", "attempted", "attending", "intend", "pickup", "answering", "answers", "ansa", "anser")

        private val fuzzyDecline = listOf("decline", "declined", "reject", "ignore", "dismiss", "refuse", "voicemail")
        private val fuzzyAnswer = listOf("answer", "attend", "accept")
        private const val FUZZY_MIN_LETTERS = 5
        private const val FUZZY_THRESHOLD = 0.7f

        private enum class Side { ANSWER, DECLINE }

        /**
         * How alike [said] and [want] are: their letters, or (only when it is a close call between consonants, and never
         * for two words run together) how they sound. A looser sound match finds "decimal" in "dismiss".
         */
        private fun sound(said: String, want: String, lettersOnly: Boolean): Float {
            val letters = WakeMatcher.editSimilarity(said, want)
            if (lettersOnly) return letters
            val ks = Phonetic.skeleton(said)
            val kw = Phonetic.skeleton(want)
            val skeleton = if (ks.length < 3 || kw.length < 3) 0f else WakeMatcher.editSimilarity(ks, kw)
            return maxOf(letters, if (skeleton >= SKELETON_MIN) skeleton * 0.95f else 0f)
        }

        private const val SKELETON_MIN = 0.85f

        // The longest reply, in words, in which each kind of match still counts.
        private const val LOOSE_MAX_WORDS = 3
        private const val SHORT_MAX_WORDS = 4
        private const val VERB_MAX_WORDS = 7

        /** Verbs plain enough to count in a longer sentence. Past tenses are left out: "I attended the class". */
        private val plainAnswerVerbs = setOf("answer", "accept", "attend")
        private val plainDeclineVerbs = setOf("decline", "reject", "refuse", "ignore", "dismiss")
        private val negatedAnswer = Regex("""\b(?:don't|dont|do not|never|not) (?:answer|pick|take|attend|accept)""")

        /** Whether [words] are few or plain enough for [reply] to be meant for the phone. */
        private fun plainEnough(reply: CallReply, words: List<String>, n: String): Boolean {
            if (words.size <= LOOSE_MAX_WORDS) return true
            if (words.size > VERB_MAX_WORDS) return false
            val decline = reply == DECLINE
            if (decline && negatedAnswer.containsMatchIn(n)) return true
            if (words.any { it in if (decline) plainDeclineVerbs else plainAnswerVerbs }) return true
            if (words.size > SHORT_MAX_WORDS) return false
            val said = if (decline) declineWords else answerWords
            return words.any { it in said } || (if (decline) declinePhrases else answerPhrases).any { phrase(n, it) }
        }

        /** Which side a single spoken word is on, or null. [strong] is true for a real verb and false for "yes", "no", "okay". */
        private fun classify(word: String, byLettersOnly: Boolean = false): Pair<Side, Boolean>? {
            if (word in declineVerbs) return Side.DECLINE to true
            if (word in answerVerbs) return Side.ANSWER to true
            if (word in declineWords) return Side.DECLINE to false
            if (word in answerWords) return Side.ANSWER to false
            if (word in declineAliases) return Side.DECLINE to true
            if (word in answerAliases) return Side.ANSWER to true
            if (word.length >= FUZZY_MIN_LETTERS) {
                val d = fuzzyDecline.maxOf { sound(word, it, byLettersOnly) }
                val a = fuzzyAnswer.maxOf { sound(word, it, byLettersOnly) }
                if (d >= FUZZY_THRESHOLD && d > a) return Side.DECLINE to true
                if (a >= FUZZY_THRESHOLD && a > d) return Side.ANSWER to true
            }
            return null
        }

        /** True when [phrase] is in [n] as whole words: "end call" is not inside "attend call". */
        private fun phrase(n: String, phrase: String): Boolean = " $phrase ".let { " $n ".contains(it) }

        /**
         * Reads [text] as a reply to the call question. [wakePhrase] is the user's own phrase, cut off the front along
         * with the well-known ones, so "Hey Pitcrew, decline" is a decline.
         */
        public fun parse(text: String, wakePhrase: String? = null): CallReply {
            var words = UtteranceText.words(CommandText.stripWake(text, wakePhrase))
            // "just decline", "please decline": a polite opening is not an answer, unless it is all there is.
            while (words.size > 1 && words.first() in setOf("just", "please", "so", "well", "oh")) words = words.drop(1)
            if (words.isEmpty()) return UNKNOWN
            val n = words.joinToString(" ")
            // "don't answer" and "do not pick up" decline: the negation is part of the same phrase.
            val negated = Regex("""\b(?:don't|dont|do not|never|not)\b""").containsMatchIn(n)
            // Each word on its own, and each neighbouring pair run together ("de cline", "the cline"), which a model splits oddly.
            val hits = words.mapNotNull { classify(it) } + words.zipWithNext { a, b -> classify(a + b, byLettersOnly = true) }.filterNotNull()
            val declinePhrase = declinePhrases.any { phrase(n, it) }
            val answerPhrase = answerPhrases.any { phrase(n, it) }
            val declineHit = hits.any { it.first == Side.DECLINE } || declinePhrase
            val answerHit = hits.any { it.first == Side.ANSWER } || answerPhrase
            val strongDecline = hits.any { it.first == Side.DECLINE && it.second } || declinePhrases.any { it != "do not" && phrase(n, it) }
            val strongAnswer = hits.any { it.first == Side.ANSWER && it.second } || answerPhrase
            val reply = when {
                negated -> DECLINE
                // Two real verbs that disagree ("answer it ... no, decline it") cannot be settled: ask again.
                strongDecline && strongAnswer -> UNKNOWN
                // "I will answer it later", "the answer is yes": talk about answering, not a reply. Asking again costs little.
                answerHit && !strongDecline && words.any { it in setOf("is", "was", "later") } -> UNKNOWN
                declineHit -> DECLINE
                answerHit -> ANSWER
                else -> UNKNOWN
            }
            return if (reply != UNKNOWN && !plainEnough(reply, words, n)) UNKNOWN else reply
        }
    }
}
