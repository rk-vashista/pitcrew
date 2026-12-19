package dev.pitcrew.tools.messages

import dev.pitcrew.core.tools.FailureReason
import dev.pitcrew.core.tools.IncomingMessage
import dev.pitcrew.core.tools.MessagesTool
import dev.pitcrew.core.tools.Requirement
import dev.pitcrew.core.tools.ToolResult
import dev.pitcrew.tools.notifications.MessageStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext

/**
 * [MessagesTool] over the notification listener's [MessageStore]. Replies go through the
 * notification's own inline-reply action, so the messaging app sends them exactly as if the user had
 * typed in the shade, and no UI opens.
 *
 * @param hasAccess whether the user has granted notification access; without it every action fails with
 *   [FailureReason.PERMISSION_MISSING] and [unread] is empty.
 */
internal class MessagesToolImpl(
    private val store: MessageStore,
    private val hasAccess: () -> Boolean,
) : MessagesTool {
    override val requires: Set<Requirement> = setOf(Requirement.NOTIFICATION_ACCESS)

    override val incoming: Flow<IncomingMessage> get() = store.incoming

    override suspend fun unread(): List<IncomingMessage> = if (hasAccess()) store.unread() else emptyList()

    override suspend fun isShowing(messageKey: String): Boolean = !hasAccess() || store.isShowing(messageKey)

    override suspend fun reply(messageKey: String, text: String): ToolResult {
        if (!hasAccess()) return ToolResult.Failure(FailureReason.PERMISSION_MISSING, "Notification access is off")
        val channel = store.reply(messageKey)
        if (channel == null) {
            return if (store.has(messageKey)) {
                ToolResult.Failure(FailureReason.NOT_SUPPORTED, "That message has no reply action")
            } else {
                ToolResult.Failure(FailureReason.NOT_FOUND, "The message is gone")
            }
        }
        if (text.isBlank()) return ToolResult.Failure(FailureReason.FAILED, "Empty reply")
        val problem = withContext(Dispatchers.IO) { channel.send(text) }
        return if (problem == null) ToolResult.Success else ToolResult.Failure(FailureReason.FAILED, "Could not send: $problem")
    }

    override suspend fun markRead(messageKey: String): ToolResult {
        if (!hasAccess()) return ToolResult.Failure(FailureReason.PERMISSION_MISSING, "Notification access is off")
        val channel = store.read(messageKey)
            ?: return if (store.has(messageKey)) {
                ToolResult.Failure(FailureReason.NOT_SUPPORTED, "That app has no mark-as-read action")
            } else {
                ToolResult.Failure(FailureReason.NOT_FOUND, "The message is gone")
            }
        val problem = withContext(Dispatchers.IO) { channel.markRead() }
        return if (problem == null) ToolResult.Success else ToolResult.Failure(FailureReason.FAILED, "Could not mark read: $problem")
    }
}
