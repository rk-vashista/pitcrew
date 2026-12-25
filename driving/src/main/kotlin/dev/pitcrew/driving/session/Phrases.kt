package dev.pitcrew.driving.session

import dev.pitcrew.core.tools.IncomingMessage
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Everything Pitcrew says, in one place so the wording stays short and consistent. */
internal object Phrases {
    const val NOT_UNDERSTOOD = "Sorry, I didn't catch that."
    const val NO_MESSAGES = "No new messages."
    const val CANNOT_HELP = "I can't help with that one yet."
    const val NOTHING_TO_REPEAT = "I haven't said anything yet."
    const val ASK_REPLY_TEXT = "What should I say?"
    const val NO_MESSAGE_TO_REPLY = "There's no message to reply to."
    const val CANCELLED = "Okay, cancelled."
    const val NOT_SENT = "Okay, I won't send it."
    const val OKAY = "Okay."
    const val SENT = "Sent."
    const val NO_CALL = "No call is ringing."
    const val CANNOT_ANSWER = "I couldn't pick up. Answer on your phone."
    const val CANNOT_DECLINE = "I couldn't decline it. Use your phone."
    const val CANNOT_END_CALL = "I couldn't end the call. Use your phone."
    const val CANNOT_END_CALL_PERMISSION = "I need call permission to end a call. Turn it on in Pitcrew settings."
    const val ASK_CALL_AGAIN = "Answer or decline?"
    const val STOPPING = "Stopping driving mode."
    const val HELP = "I can read and reply to your messages, control your music, answer calls and tell the time. Say your wake phrase first."
    const val ASK_YES_NO = "Say yes to send it, or no to cancel."
    const val NEED_NOTIFICATION_ACCESS = "I need notification access to do that. Turn it on in Pitcrew settings."
    const val NEED_CALL_PERMISSION = "I need call permission to do that. Turn it on in Pitcrew settings."
    const val MIC_DENIED = "Pitcrew needs the microphone. Allow it in settings."
    const val FAILED = "That didn't work."

    /** "Rahul on WhatsApp", or "Rahul in Family on WhatsApp" for a group. */
    fun who(m: IncomingMessage): String {
        val sender = m.sender.ifBlank { m.conversationTitle ?: "Someone" }
        val group = m.conversationTitle?.takeIf { it.isNotBlank() && !it.equals(sender, ignoreCase = true) }
        val app = m.appLabel.ifBlank { null }
        return buildString {
            append(sender)
            if (group != null) append(" in ").append(group)
            if (app != null) append(" on ").append(app)
        }
    }

    /** What to call the other side of a reply. */
    fun conversation(m: IncomingMessage): String =
        m.conversationTitle?.takeIf { it.isNotBlank() } ?: m.sender.ifBlank { "them" }

    fun senderOnly(m: IncomingMessage): String = "Message from ${who(m)}."

    fun askFirst(m: IncomingMessage): String = "Message from ${who(m)}. Read it?"

    fun confirmReply(conversation: String, text: String): String = "Reply to $conversation: '$text'. Send it?"

    /** The yes-or-no question asked before a command the language model alone suggested. */
    fun confirmAction(intent: dev.pitcrew.core.intent.Intent): String = when (intent) {
        dev.pitcrew.core.intent.Intent.MediaNext -> "Skip to the next track?"
        dev.pitcrew.core.intent.Intent.MediaPrevious -> "Go back to the previous track?"
        dev.pitcrew.core.intent.Intent.Stop -> "Stop driving mode?"
        dev.pitcrew.core.intent.Intent.AnswerCall -> "Answer the call?"
        dev.pitcrew.core.intent.Intent.RejectCall -> "Decline the call?"
        else -> "Do that?"
    }

    fun incomingCall(name: String?, number: String?): String {
        val who = name?.takeIf { it.isNotBlank() } ?: number?.takeIf { it.isNotBlank() }?.let { spellNumber(it) }
        return if (who == null) "Incoming call. Answer?" else "Call from $who. Answer?"
    }

    fun time(wallMillis: Long, zone: ZoneId): String {
        val text = DateTimeFormatter.ofPattern("h:mm a", Locale.US).format(Instant.ofEpochMilli(wallMillis).atZone(zone))
        return "It's $text."
    }

    /** Digits read one by one, so a number is not spoken as "four billion". */
    private fun spellNumber(number: String): String =
        number.filter { it.isDigit() || it == '+' }.map { if (it == '+') "plus" else it.toString() }.joinToString(" ")
}
