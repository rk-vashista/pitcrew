package dev.pitcrew.core.intent

/** How the user answered a yes/no question. */
public enum class Confirmation {
    YES,
    NO,

    /** Neither, or both. Callers must treat it as "no, and ask again" so nothing is done by accident. */
    UNKNOWN,
    ;

    public companion object {
        private val yesWords = setOf(
            "yes", "yeah", "yep", "yup", "yea", "sure", "ok", "okay", "confirm", "confirmed", "go", "ahead", "do", "it",
            "that", "please", "absolutely", "definitely", "affirmative", "correct", "right", "sounds", "good", "fine",
            "of", "course", "and", "thanks", "thank", "you", "now", "so", "is", "thats", "that's", "perfect", "great",
            "i", "think", "indeed", "totally", "alright",
        )

        /** Words that make a bare utterance an answer to the question, rather than merely allowed in one. */
        private val yesKeys = setOf(
            "yes", "yeah", "yep", "yup", "yea", "sure", "ok", "okay", "confirm", "confirmed", "absolutely",
            "definitely", "affirmative", "correct", "right", "perfect", "indeed", "totally", "alright", "fine", "good", "course",
        )

        private val noWords = setOf(
            "no", "nope", "nah", "cancel", "cancelled", "stop", "abort", "negative", "wait", "discard", "scrap",
            "never", "nevermind", "dont", "don't", "not", "forget", "hold", "neither", "nay", "skip",
        )

        private val negatedAction = Regex("""\b(?:don'?t|do not|never|not|dont)\b\s*\w*""")

        /**
         * Reads [text] as an answer to "[verb] it?". The rules are strict on purpose: a [YES] needs a
         * clear affirmative and nothing else but a few polite words, because it makes the assistant act.
         * "Don't send it" is [NO] although it contains "send it".
         *
         * @param verb the action being confirmed ("send", "read"). Saying it counts as a yes.
         */
        public fun parse(text: String, verb: String = "send"): Confirmation {
            val words = UtteranceText.words(text)
            if (words.isEmpty()) return UNKNOWN
            val n = words.joinToString(" ")
            if (n.contains("don't know") || n.contains("dont know") || n.contains("do not know")) return UNKNOWN
            val v = verb.lowercase()
            val negative = words.any { it in noWords } || n.contains("hang on") || n.contains("not yet") || n.contains("hold on")
            if (negative) {
                // "no, send it" mixes both answers: ask again rather than guess.
                val rest = negatedAction.replace(n, " ").split(' ').filter { it.isNotEmpty() }
                val affirmed = rest.any { it in yesKeys || it == v }
                return if (affirmed) UNKNOWN else NO
            }
            val allowed = words.all { it in yesWords || it == v || it == "them" }
            val keyed = words.any { it in yesKeys || it == v } || n in setOf("go ahead", "do it", "please do", "do so", "go for it", "yes do it", "please go ahead")
            return if (allowed && keyed && words.size <= 6) YES else UNKNOWN
        }
    }
}
