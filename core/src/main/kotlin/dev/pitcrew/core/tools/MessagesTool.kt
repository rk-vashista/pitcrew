package dev.pitcrew.core.tools

import kotlinx.coroutines.flow.Flow

/** Reads and answers messages that arrive as notifications. Needs [Requirement.NOTIFICATION_ACCESS]. */
public interface MessagesTool : Tool {
    /** Messages as they arrive, for announcing them. Hot: collecting does not replay old messages. */
    public val incoming: Flow<IncomingMessage>

    /** Unread messages that are still on the notification shade, oldest first. Empty if access is off. */
    public suspend fun unread(): List<IncomingMessage>

    /**
     * Sends [text] as a reply to the message with key [messageKey], without opening the app.
     * Fails with [FailureReason.NOT_SUPPORTED] if the message has `canReply` false and with
     * [FailureReason.NOT_FOUND] if the notification is gone.
     */
    public suspend fun reply(messageKey: String, text: String): ToolResult

    /** Marks the message with key [messageKey] as read in its app, where the app allows it. */
    public suspend fun markRead(messageKey: String): ToolResult
}

/**
 * A message notification.
 *
 * @property key stable identifier, valid while the notification exists. Pass it back to
 *   [MessagesTool.reply] and [MessagesTool.markRead].
 * @property app package name of the messaging app.
 * @property appLabel the app's name as the user knows it, for example "WhatsApp".
 * @property sender who sent it.
 * @property conversationTitle the group or chat name, or null for a one-to-one chat.
 * @property text the message body. Empty if the app redacted it, for example a one-time code.
 * @property timestampMillis when it was posted, in epoch milliseconds.
 * @property canReply whether the notification has an inline reply action.
 */
public data class IncomingMessage(
    val key: String,
    val app: String,
    val appLabel: String,
    val sender: String,
    val conversationTitle: String?,
    val text: String,
    val timestampMillis: Long,
    val canReply: Boolean,
)
