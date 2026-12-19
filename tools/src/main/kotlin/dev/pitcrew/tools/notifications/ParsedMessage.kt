package dev.pitcrew.tools.notifications

import dev.pitcrew.core.tools.IncomingMessage

/** Something that can send a reply or mark a message read. A seam so the store is testable on the JVM. */
internal interface ReplyChannel {
    /** Sends [text] and returns null on success or a short failure description. */
    fun send(text: String): String?
}

internal fun interface ReadChannel {
    fun markRead(): String?
}

/**
 * One messaging notification, reduced to what Pitcrew needs. [latest] is the newest message alone,
 * which is what an announcement says. [message] carries the recent messages joined, for "read my messages".
 *
 * @property signature identifies the newest message, so a notification that is re-posted with the same
 *   content is not announced twice.
 * @property fromSelf true when the newest message was written by the user (a reply sent from here or elsewhere).
 */
internal class ParsedMessage(
    val message: IncomingMessage,
    val latest: IncomingMessage,
    val signature: String,
    val fromSelf: Boolean,
    val reply: ReplyChannel?,
    val read: ReadChannel?,
)
