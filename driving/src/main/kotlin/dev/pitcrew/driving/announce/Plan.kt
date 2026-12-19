package dev.pitcrew.driving.announce

import dev.pitcrew.core.assistant.ActionSummary
import dev.pitcrew.core.tools.IncomingMessage

/**
 * What to say and what may follow. Plain data: the session speaks [text], remembers [focus] as the message "reply"
 * goes to, and holds [offer] as the open yes-or-no question.
 *
 * @property expectAnswer open the follow-up window after speaking, so a reply or "yes" needs no wake word.
 * @property focus the one message that "reply" answers, or null when the text covered several conversations and
 *   guessing would send a reply to the wrong person.
 * @property ambiguous who was spoken about when [focus] is null, to ask "Who should I reply to?".
 */
internal class Plan(
    val text: String,
    val offer: ReadOffer? = null,
    val expectAnswer: Boolean = true,
    val focus: IncomingMessage? = null,
    val ambiguous: List<String> = emptyList(),
    val action: ActionSummary? = null,
)

/**
 * A question Pitcrew asked about reading: "Read it?", "Want me to read it all?", "Keep going?". A yes runs
 * [accept] and speaks what it returns, which may carry the next question; a no runs [decline], or says "Okay."
 *
 * @property extraYes spoken answers, besides a plain yes, that also mean yes here ("read it all", "keep going").
 * @property echoGuard ignore a follow-up that is only the last words of the question, because the car speaker's
 *   tail can reach the microphone and read as a yes. Off where the question's tail is itself the natural answer.
 */
internal class ReadOffer(
    val extraYes: Set<String> = emptySet(),
    val echoGuard: Boolean = false,
    val decline: (suspend () -> Plan)? = null,
    val accept: suspend () -> Plan,
) {
    /** Whether [text] is one of the extra ways to say yes, ignoring polite filler such as "yes please". */
    fun accepts(text: String): Boolean {
        val words = text.lowercase().replace(Regex("""[^a-z' ]"""), " ").split(' ')
            .filter { it.isNotEmpty() && it !in FILLER }
        return words.isNotEmpty() && words.joinToString(" ") in extraYes
    }

    companion object {
        private val FILLER = setOf("yes", "yeah", "yep", "yup", "sure", "ok", "okay", "please", "go", "ahead", "then", "now")

        val ReadAll = setOf("read it all", "read them all", "read all", "all of it", "all of them", "the whole thing", "read the whole thing", "read it out", "read the lot", "everything", "read everything")
        val KeepGoing = setOf("keep going", "go on", "continue", "carry on", "next", "more", "next ones", "the next ones", "read more", "keep reading", "read the rest", "the rest")
    }
}
