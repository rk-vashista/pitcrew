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

    /**
     * Phrases offered as one-tap suggestions. All are valid. The order is by how often each was heard on synthetic
     * held-out audio (eval/README.md): 99%, 92%, 65% and 62%; "OK Crew" was not measured. Real voices may differ.
     */
    public val Suggestions: List<String> = listOf("Ok Buddy", "Hey Rocket", "Hey Copilot", "Hey Pitcrew", "OK Crew")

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

    /**
     * The assistant whose own hotword [text] is, or null. Another assistant's hotword cannot be Pitcrew's: the phone
     * (or the speaker next to it) answers it before Pitcrew does, and it fires the other assistant by mistake. It
     * stays a [isValid] phrase on purpose: a phrase saved before this check existed must still load, so it can be
     * explained and changed, never silently replaced. Only choosing one in Settings is refused, see [choiceProblem].
     */
    public fun reservedBy(text: String): String? {
        val spoken = canonicalWords(text)
        if (spoken.isEmpty()) return null
        RESERVED.firstOrNull { it.words == spoken }?.let { return it.owner }
        // "Ok Meta", "Hello Alexa": a greeting plus another assistant's name is that assistant's hotword in spirit.
        if (spoken.size == 2 && spoken[0] in GREETINGS) NAMES[spoken[1]]?.let { return it }
        return null
    }

    /**
     * Why [text] cannot be chosen as the wake phrase in Settings, or null: everything [problem] says, and also that it is
     * another assistant's hotword. The text is meant for the user and says what to try instead.
     */
    public fun choiceProblem(text: String): String? {
        problem(text)?.let { return it }
        val owner = reservedBy(text) ?: return null
        return "“${normalize(text)}” already wakes $owner on this phone, so it would start $owner instead of Pitcrew. " +
            "Try ${Suggestions.joinToString(", ") { "“$it”" }}, or a short phrase of your own."
    }

    /** Lowercase words without punctuation, with every spelling of "ok" folded together: "O.K. Google" is `[ok, google]`. */
    private fun canonicalWords(text: String): List<String> {
        val dotted = text.lowercase().replace(Regex("""\bo\.?\s?k\.?(?=\W|$)"""), "ok")
        val words = dotted.replace(Regex("""[^\p{L}\s]"""), " ").split(WHITESPACE).filter { it.isNotEmpty() }
        return words.map { if (it == "okay" || it == "okey") "ok" else it }
    }

    private class Reserved(val words: List<String>, val owner: String)

    private val RESERVED = listOf(
        Reserved(listOf("ok", "google"), "Google Assistant"),
        Reserved(listOf("hey", "google"), "Google Assistant"),
        Reserved(listOf("hey", "siri"), "Siri"),
        Reserved(listOf("siri"), "Siri"),
        Reserved(listOf("alexa"), "Alexa"),
        Reserved(listOf("hey", "alexa"), "Alexa"),
        Reserved(listOf("hey", "bixby"), "Bixby"),
        Reserved(listOf("hi", "bixby"), "Bixby"),
        Reserved(listOf("hey", "cortana"), "Cortana"),
        Reserved(listOf("hey", "meta"), "Meta AI"),
    )

    private val GREETINGS = setOf("ok", "hey", "hi", "hello")

    private val NAMES = mapOf(
        "google" to "Google Assistant", "siri" to "Siri", "alexa" to "Alexa", "bixby" to "Bixby",
        "cortana" to "Cortana", "meta" to "Meta AI",
    )

    /** True when [text] is 2 to 5 words of letters only, already in [normalize]d form. */
    public fun isValid(text: String): Boolean = problem(text) == null && text == normalize(text)

    private val WHITESPACE = Regex("\\s+")
}
