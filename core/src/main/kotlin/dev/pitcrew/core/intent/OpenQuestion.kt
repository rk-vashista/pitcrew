package dev.pitcrew.core.intent

/**
 * Tells a question or request that no command rule covers from speech that simply did not come through. The first is
 * worth "I can't help with that one yet" (or an answer from the optional thinker), the second "Sorry, I didn't catch
 * that". Neither ever runs an action.
 *
 * It is deliberately plain: a sentence that opens like a question or a request, or that the recogniser ended with a
 * question mark, and has at least two words.
 */
public object OpenQuestion {
    private val openers = setOf(
        "what", "what's", "whats", "who", "who's", "whos", "whom", "whose", "where", "where's", "when", "when's", "why", "how", "how's", "which",
        "is", "are", "am", "was", "were", "do", "does", "did", "can", "could", "will", "would", "should", "shall", "may", "might", "have", "has",
        "isn't", "aren't", "don't", "doesn't", "can't",
        "tell", "explain", "describe", "define", "give", "suggest", "recommend", "translate", "calculate", "convert", "spell",
        "find", "search", "show", "write", "make", "remind", "set", "open", "call", "navigate", "take", "book", "order",
    )

    /** True when [text], a command with its wake phrase and fillers already cut off, reads as a question or a request. */
    public fun matches(text: String): Boolean {
        val words = UtteranceText.words(text)
        if (words.size < 2) return false
        return text.trim().endsWith("?") || words.first() in openers
    }
}
