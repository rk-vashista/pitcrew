package dev.pitcrew.tools.notifications

/** Something that can send a reply or mark a message read. A seam so the store is testable on the JVM. */
internal interface ReplyChannel {
    /** Sends [text] and returns null on success or a short failure description. */
    fun send(text: String): String?
}

internal fun interface ReadChannel {
    fun markRead(): String?
}

/**
 * One message of a notification, as plain data. [timestamp] is 0 or less when the app gave none.
 *
 * @property senderKey the sender's stable id when the app gave one, else null.
 * @property fromSelf true for the user's own messages (a reply sent from here or from another device).
 */
internal data class RawMessage(
    val timestamp: Long,
    val senderName: String,
    val senderKey: String?,
    val text: String,
    val fromSelf: Boolean,
)

/**
 * Everything the announcement rules need to know about one notification, with no Android types, so the
 * policy, the new-message tracker and the store run as plain JVM tests. [NotificationParser] builds it.
 *
 * @property importance the channel importance for this notification (`NotificationManager.IMPORTANCE_*`), or null
 *   when the system did not say. It comes from the listener's ranking, not from the notification itself.
 * @property isOngoing an ongoing event or a foreground-service notification.
 * @property hasMessagingStyle the app used `MessagingStyle`, even if it listed no messages.
 * @property hasReplyAction there is an inline reply action that takes free text.
 * @property conversationKey identifies the chat across updates and across notifications of one app: the
 *   package plus the shortcut id, the group title or the one-to-one sender.
 * @property conversationTitle the group's name, or null for a one-to-one chat.
 * @property messages oldest first as the app listed them. At least one entry for a notification worth parsing.
 */
internal data class NotificationFacts(
    val key: String,
    val packageName: String,
    val appLabel: String,
    val category: String?,
    val channelId: String?,
    val importance: Int?,
    val isGroupSummary: Boolean,
    val isOngoing: Boolean,
    val hasMessagingStyle: Boolean,
    val hasReplyAction: Boolean,
    val conversationKey: String,
    val conversationTitle: String?,
    val messages: List<RawMessage>,
)

/** A notification's [facts] plus the means to reply to it and mark it read. */
internal class ParsedNotification(
    val facts: NotificationFacts,
    val reply: ReplyChannel?,
    val read: ReadChannel?,
)
