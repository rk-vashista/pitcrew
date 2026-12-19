package dev.pitcrew.core.assistant

/**
 * Something the assistant will do if the user answers "yes". It is plain data, not a lambda, so it
 * can be shown, logged, compared in tests and kept across a configuration change.
 *
 * To support a new confirmable action, add a case here and handle it in the session.
 */
public sealed interface PendingAction {
    /**
     * Send [text] as a reply to a message.
     *
     * @property messageKey key of the [dev.pitcrew.core.tools.IncomingMessage] being answered, as
     *   passed to [dev.pitcrew.core.tools.MessagesTool.reply].
     * @property app package name of the messaging app, for example `com.whatsapp`.
     * @property conversation sender or conversation title, as the user would say it.
     * @property text the reply to send.
     */
    public data class SendReply(
        val messageKey: String,
        val app: String,
        val conversation: String,
        val text: String,
    ) : PendingAction
}
