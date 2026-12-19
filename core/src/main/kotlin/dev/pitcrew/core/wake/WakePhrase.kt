package dev.pitcrew.core.wake

/**
 * The rules for the phrase that wakes Pitcrew. The phrase is free text chosen by the user, so it is
 * checked in one place: [PitcrewSettings][dev.pitcrew.core.settings.PitcrewSettings] refuses an invalid one
 * and the Settings screen commits only a valid draft.
 */
public object WakePhrase {
    /** The phrase a fresh install listens for. */
    public const val DEFAULT: String = "Hey Pitcrew"

    /** Fewest words. One word is too easy to say by accident and too easy to confuse. */
    public const val MIN_WORDS: Int = 2

    /** Most words. A longer phrase is tiring to say and gives the matcher no extra evidence. */
    public const val MAX_WORDS: Int = 5

    /** Longest word, in letters. */
    public const val MAX_WORD_LENGTH: Int = 20

    /** Phrases offered as one-tap suggestions. All are valid. */
    public val Suggestions: List<String> = listOf("Hey Pitcrew", "OK Crew", "Hey Copilot")

    /** Collapses runs of whitespace to one space and trims the ends. Letters are left as typed. */
    public fun normalize(text: String): String = text.trim().split(WHITESPACE).filter { it.isNotEmpty() }.joinToString(" ")

    /** The words of [text], in order, as typed. Empty for blank text. */
    public fun words(text: String): List<String> = normalize(text).split(' ').filter { it.isNotEmpty() }

    /** Why [text] cannot be a wake phrase, or null when it can. The text is meant for the user. */
    public fun problem(text: String): String? {
        val words = words(text)
        return when {
            words.size < MIN_WORDS -> "Use at least $MIN_WORDS words, for example “Hey Pitcrew”."
            words.size > MAX_WORDS -> "Use at most $MAX_WORDS words."
            words.any { w -> w.any { !it.isLetter() } } -> "Use letters only: no digits or punctuation."
            words.any { it.length > MAX_WORD_LENGTH } -> "Each word can have at most $MAX_WORD_LENGTH letters."
            else -> null
        }
    }

    /** True when [text] is 2 to 5 words of letters only, already in [normalize]d form. */
    public fun isValid(text: String): Boolean = problem(text) == null && text == normalize(text)

    private val WHITESPACE = Regex("\\s+")
}
