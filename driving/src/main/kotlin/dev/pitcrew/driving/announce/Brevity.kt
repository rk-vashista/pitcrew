package dev.pitcrew.driving.announce

/**
 * How much of a message is worth saying at once, and how to say a long one briefly. All thresholds are here so
 * they are easy to find and to tune.
 */
internal object Brevity {
    /** A message of more than this many words is "long". */
    const val LONG_WORDS = 25

    /** ... or of more than this many characters. */
    const val LONG_CHARS = 160

    /** A one-line summary, or the excerpt that stands in for one, is cut to this many words. */
    const val SUMMARY_WORDS = 15

    /** The most that is read in one go, even when the user asked for all of it. About half a minute of speech. */
    const val MAX_READ_CHARS = 500

    /** The most text sent to the summarizer, so a wall of text cannot stall the 2 s budget. */
    const val MAX_SUMMARY_INPUT_CHARS = 700

    private val SPACE = Regex("""\s+""")
    private val SENTENCE_END = Regex("""(?<=[.!?])\s+""")
    private val SUMMARY_LEAD = Regex(
        """^(?:(?:the|this|that)\s+)?(?:message|text|note|email|chat)\s+(?:is\s+)?(?:about|regarding|says|asks|mentions|discusses)\s+(?:that\s+)?|^(?:about|regarding|summary|topic)\s*[:,-]?\s+""",
        RegexOption.IGNORE_CASE,
    )

    fun wordsOf(text: String): List<String> = text.trim().split(SPACE).filter { it.isNotEmpty() }

    fun isLong(text: String): Boolean = text.length > LONG_CHARS || wordsOf(text).size > LONG_WORDS

    /**
     * The heuristic stand-in for a summary: the first sentence, cut at about [SUMMARY_WORDS] words, without its
     * closing punctuation, so that "…and more." can follow it.
     */
    fun excerpt(text: String): String {
        val flat = SPACE.replace(text.trim(), " ")
        val first = SENTENCE_END.split(flat, limit = 2).first()
        val words = wordsOf(first)
        val cut = if (words.size > SUMMARY_WORDS) words.take(SUMMARY_WORDS).joinToString(" ") else first
        return cut.trimEnd('.', '!', '?', ',', ';', ':', '-', '–', '—', ' ')
    }

    /** Keeps [text] under [max] characters, ending at a sentence or a word, with "…and more." when something was cut. */
    fun cap(text: String, max: Int = MAX_READ_CHARS): String {
        val flat = SPACE.replace(text.trim(), " ")
        if (flat.length <= max) return flat
        val window = flat.substring(0, max)
        val sentence = window.indexOfLast { it == '.' || it == '!' || it == '?' }
        val cut = if (sentence >= max * 6 / 10) window.substring(0, sentence + 1) else window.substringBeforeLast(' ', window)
        return cut.trimEnd(',', ';', ':', '-', ' ') + "…and more."
    }

    /**
     * Turns what a model said into something safe to speak after "about": one line, no markdown, no emoji, no
     * lead-in such as "The message is about", at most [SUMMARY_WORDS] words. Null when nothing usable is left.
     */
    fun sanitizeSummary(raw: String): String? {
        var line = raw.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() } ?: return null
        line = line.replace(Regex("""[*_#`>~"“”]+"""), "").trim()
        line = SpeechText.clean(line).takeUnless { it.sent }?.text ?: return null
        line = SUMMARY_LEAD.replace(line, "").trim()
        val words = wordsOf(line)
        if (words.isEmpty()) return null
        line = words.take(SUMMARY_WORDS).joinToString(" ").trimEnd('.', '!', '?', ',', ';', ':', '-', '–', '—', ' ')
        if (line.length < 3) return null
        // "Plans for Saturday" reads better after "about" as "plans for Saturday". Acronyms and "I" stay as they are.
        if (line.length > 1 && line[0].isUpperCase() && line[1].isLowerCase()) line = line[0].lowercaseChar() + line.substring(1)
        return line
    }
}
