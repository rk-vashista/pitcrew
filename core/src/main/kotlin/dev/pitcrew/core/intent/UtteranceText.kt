package dev.pitcrew.core.intent

/**
 * Text helpers shared by the rule router and the confirmation parser. Spoken input arrives from a
 * speech recogniser (capitalised, punctuated, sometimes with fillers) or from `submitText`, so every
 * rule works on one of two forms:
 *
 * - [normalise]: lower case, no punctuation, single spaces. Used to recognise commands.
 * - [clean]: the original wording with fillers and the wake phrase cut off the front. Used where the
 *   user's own words are the payload, such as the text of a reply.
 */
internal object UtteranceText {
    /**
     * The openings that are never part of a command: the well-known wake phrases and the "okay, we will" that a speech
     * model sometimes puts in front of the words that were really said. A bare "okay" is not here, it can be an answer.
     */
    val wakeLeadIns: List<Regex> = listOf(
        Regex("""^(?:(?:hey|hi|ok|okay)\W+)?pit\s?crew\b[\s,.!?:;-]*""", RegexOption.IGNORE_CASE),
        Regex("""^(?:hey|hi|ok|okay)\W+google\b[\s,.!?:;-]*""", RegexOption.IGNORE_CASE),
        Regex("""^(?:(?:ok|okay)\W+)?we(?:'ll| will| would|'d)\b[\s,.!?:;-]*""", RegexOption.IGNORE_CASE),
        Regex("""^(?:ok|okay)\W+(?:i(?:'ll| will)|let's|lets)\b[\s,.!?:;-]*""", RegexOption.IGNORE_CASE),
    )

    private val leadingFillers = wakeLeadIns + listOf(
        Regex("""^(?:um+|uh+|er+|erm|hmm+|mm+|so|well|please|hey|hi|ok|okay|alright|all right|oh)\b[\s,.!?:;-]*""", RegexOption.IGNORE_CASE),
        Regex("""^(?:can|could|would|will) you\b[\s,.!?]*""", RegexOption.IGNORE_CASE),
        Regex("""^(?:i|we) (?:need|want|would like|'d like|'ll like) you to\b[\s,.!?]*""", RegexOption.IGNORE_CASE),
        Regex("""^(?:go ahead and|just|kindly|actually|do one thing)\b[\s,.!?]*""", RegexOption.IGNORE_CASE),
    )
    private val trailingFillers = Regex("""(?:\s+|^)(?:please|thanks|thank you|for me)[\s.!?,]*$""", RegexOption.IGNORE_CASE)

    /** Words Indian English often ends a request with. They are only dropped from the form used to recognise commands. */
    private val trailingParticles = Regex("""\s+(?:na|yaar|yar|once)$""")

    /** Straightens curly quotes and collapses whitespace. */
    fun tidy(text: String): String = text
        .replace('\u2019', '\'').replace('\u2018', '\'')
        .replace('\u201C', '"').replace('\u201D', '"')
        .replace(Regex("""\s+"""), " ")
        .trim()

    /** The original wording without leading fillers or the wake phrase. Keeps case and punctuation. */
    fun clean(text: String): String {
        var s = tidy(text)
        var changed = true
        while (changed) {
            changed = false
            for (filler in leadingFillers) {
                val next = filler.replaceFirst(s, "")
                if (next != s) {
                    s = next
                    changed = true
                }
            }
        }
        return s.trim()
    }

    /** Lower case, punctuation removed (apostrophes kept), fillers removed from both ends. */
    fun normalise(text: String): String {
        val lowered = clean(text).lowercase()
            .replace(Regex("""[^a-z0-9']+"""), " ")
            .replace(Regex("""(?<![a-z])'|'(?![a-z])"""), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()
        var s = lowered
        while (true) {
            val next = trailingParticles.replaceFirst(trailingFillers.replaceFirst(s, "").trim(), "")
            if (next == s) return s
            s = next
        }
    }

    /**
     * Lower case words with punctuation removed and only hesitations ("um", "uh") dropped. Unlike
     * [normalise] it keeps "ok", "please" and "so", which are answers when someone confirms something.
     */
    fun words(text: String): List<String> = tidy(text).lowercase()
        .replace(Regex("""[^a-z0-9']+"""), " ")
        .split(' ')
        .map { it.trim('\'') }
        .filter { it.isNotEmpty() && !Regex("""^(?:um+|uh+|er+|erm|hmm+|mm+)$""").matches(it) }

    /** Removes sentence-final punctuation and a matching pair of quotes from dictated text. */
    fun payload(text: String): String {
        var s = text.trim().trimStart(',', ':', ';', '-', ' ')
        if (s.length >= 2 && s.first() == '"' && s.last() == '"') s = s.substring(1, s.length - 1)
        return s.trim().trimEnd('.', ',', ' ', ';').trim().let {
            if (it.length >= 2 && it.first() == '"' && it.last() == '"') it.substring(1, it.length - 1).trim() else it
        }
    }

    /** First letter upper case, unless the user's own capitalisation is already there. */
    fun name(text: String): String =
        text.trim().split(' ').filter { it.isNotEmpty() }.joinToString(" ") { word ->
            if (word.any { it.isUpperCase() }) word else word.replaceFirstChar { it.uppercase() }
        }
}
