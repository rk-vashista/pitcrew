package dev.pitcrew.core.intent

/**
 * Cuts the lead-in off a spoken command before anything reads it. Speech models hand back more than was asked
 * for: the wake phrase when it was said in the same breath ("Okay Google, pause"), a polite opening ("please", "just"),
 * and now and then a stray "Okay, we will" that nobody said (seen on a Pixel in front of "pause" and "attend call").
 *
 * Two depths, because a bare "okay" is a real answer to a question ("Okay" to "Send it?", to "Answer or decline?"):
 *
 * - [stripWake] removes only the wake phrase and the "okay, we will" opening. "Okay" alone survives it.
 * - [strip] removes those and every filler too, for text that is going to the router as a new command.
 */
public object CommandText {
    /** The wake phrase the user chose, as a pattern that also takes "pitcrew" for "pit crew" and an "okay" in front. */
    private fun phrasePattern(wakePhrase: String?): Regex? {
        val words = wakePhrase?.lowercase()?.split(Regex("""[^a-z0-9']+"""))?.filter { it.isNotEmpty() }.orEmpty()
        if (words.isEmpty()) return null
        // A speech model writes "ok" and "okay" for the same sound: "Ok Buddy" is heard as "Okay, buddy".
        val body = words.joinToString("""[\s,.!?-]*""") { if (it == "ok" || it == "okay") "(?:ok|okay)" else Regex.escape(it) }
        return Regex("""^(?:(?:hey|hi|ok|okay)\W+)?$body\b[\s,.!?:;-]*""", RegexOption.IGNORE_CASE)
    }

    /** Removes the leading wake phrase (the user's own, and the well-known ones) and an "okay, we will" opening. */
    public fun stripWake(text: String, wakePhrase: String? = null): String {
        var s = UtteranceText.tidy(text)
        val own = phrasePattern(wakePhrase)
        var changed = true
        while (changed) {
            changed = false
            val patterns = if (own != null) listOf(own) + UtteranceText.wakeLeadIns else UtteranceText.wakeLeadIns
            for (rx in patterns) {
                val next = rx.replaceFirst(s, "")
                if (next != s) {
                    s = next
                    changed = true
                }
            }
        }
        return s.trim()
    }

    /** [stripWake] and then every leading filler ("okay", "please", "just", "can you"). Empty when nothing else was said. */
    public fun strip(text: String, wakePhrase: String? = null): String = UtteranceText.clean(stripWake(text, wakePhrase))
}
