package dev.pitcrew.tools.notifications

import android.app.Notification
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat
import dev.pitcrew.core.tools.IncomingMessage

/**
 * Turns a [Notification] into a [ParsedMessage], or null when it is not a message Pitcrew should
 * announce. It reads `MessagingStyle` first and falls back to the notification's title and text.
 *
 * Message text is private: nothing here logs it.
 */
internal class NotificationParser(
    private val context: Context,
    private val ownPackage: String = context.packageName,
    private val appLabel: (String) -> String = { pkg -> labelOf(context, pkg) },
) {
    fun parse(sbn: StatusBarNotification): ParsedMessage? =
        parse(sbn.notification, sbn.key, sbn.packageName, sbn.postTime)

    fun parse(notification: Notification, key: String, packageName: String, postTime: Long): ParsedMessage? {
        if (notification.flags and Notification.FLAG_GROUP_SUMMARY != 0) return null
        if (packageName == ownPackage && notification.channelId != TEST_CHANNEL_ID) return null // our own session notification
        val style = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(notification)
        val isMessage = notification.category == Notification.CATEGORY_MESSAGE || style != null
        if (!isMessage) return null

        val reply = findReplyAction(notification)
        val read = findMarkReadAction(notification)
        val label = appLabel(packageName)
        val extras = notification.extras

        val (sender, conversation, texts, newestAt, fromSelf) = if (style != null && style.messages.isNotEmpty()) {
            fromStyle(style, extras, postTime)
        } else {
            fromExtras(extras, postTime)
        }
        val cleanTexts = texts.map { redactionFree(it) }
        val newest = cleanTexts.lastOrNull().orEmpty()
        val recent = cleanTexts.takeLast(RECENT).filter { it.isNotBlank() }.joinToString(". ")
        val canReply = reply != null
        val base = IncomingMessage(
            key = key,
            app = packageName,
            appLabel = label,
            sender = sender,
            conversationTitle = conversation,
            text = recent,
            timestampMillis = newestAt,
            canReply = canReply,
        )
        return ParsedMessage(
            message = base,
            latest = base.copy(text = newest),
            signature = "$newestAt:${newest.hashCode()}:${cleanTexts.size}",
            fromSelf = fromSelf,
            reply = reply?.let { action -> Replier(context, action) },
            read = read?.let { action -> ReadChannel { send(context, action) } },
        )
    }

    private data class Extracted(
        val sender: String,
        val conversation: String?,
        val texts: List<String>,
        val newestAt: Long,
        val fromSelf: Boolean,
    )

    private fun fromStyle(style: NotificationCompat.MessagingStyle, extras: Bundle, postTime: Long): Extracted {
        val messages = style.messages
        // Equal timestamps happen (an app stamps a batch alike), so the later position wins a tie.
        val last = messages.withIndex().maxWithOrNull(compareBy({ it.value.timestamp }, { it.index }))!!.value
        val user = style.user
        val fromSelf = last.person?.let { person ->
            person.key != null && person.key == user.key || person.key == null && person.name == user.name
        } ?: false
        // Texts of the newest run from one sender, oldest first: what is new since the user last looked.
        val run = ArrayList<NotificationCompat.MessagingStyle.Message>()
        for (message in messages.sortedBy { it.timestamp }.asReversed()) {
            if (message.person?.key == last.person?.key && message.person?.name == last.person?.name) run.add(0, message) else break
        }
        val group = style.isGroupConversation
        val title = style.conversationTitle?.toString()?.takeIf { it.isNotBlank() }
        val sender = last.person?.name?.toString()?.takeIf { it.isNotBlank() }
            ?: extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        return Extracted(
            sender = sender,
            conversation = if (group) title ?: extras.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)?.toString() else null,
            texts = run.map { it.text?.toString().orEmpty() },
            newestAt = last.timestamp.takeIf { it > 0 } ?: postTime,
            fromSelf = fromSelf,
        )
    }

    private fun fromExtras(extras: Bundle, postTime: Long): Extracted {
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = (extras.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: extras.getCharSequence(Notification.EXTRA_TEXT))?.toString().orEmpty()
        return Extracted(title, null, listOf(text), postTime, false)
    }

    /** Android replaces a one-time code with a fixed phrase for listeners it does not trust. Say "can't read", never fake it. */
    private fun redactionFree(text: String): String {
        val t = text.trim()
        return if (REDACTION_MARKERS.any { t.equals(it, ignoreCase = true) }) "" else t
    }

    private fun findReplyAction(n: Notification): Notification.Action? {
        val actions = n.actions ?: return null
        fun Notification.Action.freeForm() = remoteInputs?.any { it.allowFreeFormInput } == true
        return actions.firstOrNull { it.semanticAction == Notification.Action.SEMANTIC_ACTION_REPLY && it.freeForm() }
            ?: actions.firstOrNull { it.freeForm() && it.actionIntent != null }
    }

    private fun findMarkReadAction(n: Notification): Notification.Action? =
        n.actions?.firstOrNull { it.semanticAction == Notification.Action.SEMANTIC_ACTION_MARK_AS_READ && it.actionIntent != null }

    companion object {
        const val RECENT = 3

        /** Channel of the debug build's fake messages (see `FakeMessageReceiver`). The only own-package channel we accept. */
        const val TEST_CHANNEL_ID = "pitcrew_test_messages"

        private val REDACTION_MARKERS = listOf(
            "Sensitive notification content hidden",
            "Sensitive content hidden",
            "Content hidden",
        )

        fun labelOf(context: Context, packageName: String): String = try {
            val pm = context.packageManager
            pm.getApplicationLabel(pm.getApplicationInfo(packageName, 0)).toString()
        } catch (_: Exception) {
            packageName
        }

        /** Sends the reply. The only code path that puts text into another app. */
        fun send(context: Context, action: Notification.Action): String? = try {
            action.actionIntent.send(context, 0, null, null, null, null, activityOptions())
            null
        } catch (e: android.app.PendingIntent.CanceledException) {
            "cancelled"
        } catch (e: SecurityException) {
            "denied"
        }

        fun activityOptions(): Bundle? {
            val options = android.app.ActivityOptions.makeBasic()
            // Reply actions are normally broadcasts or services. For the rare one that opens an activity, allow it:
            // the session runs in a foreground service, so the sender is not visible (ALLOW_IF_VISIBLE would refuse).
            if (Build.VERSION.SDK_INT >= 34) {
                @Suppress("DEPRECATION")
                options.setPendingIntentBackgroundActivityStartMode(android.app.ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
            }
            return options.toBundle()
        }
    }

    /** Fills the reply's [RemoteInput] and fires its PendingIntent. */
    private class Replier(private val context: Context, private val action: Notification.Action) : ReplyChannel {
        override fun send(text: String): String? {
            val input = action.remoteInputs?.firstOrNull { it.allowFreeFormInput } ?: return "no input"
            val fill = Intent()
            val results = Bundle().apply { putCharSequence(input.resultKey, text) }
            RemoteInput.addResultsToIntent(arrayOf(input), fill, results)
            RemoteInput.setResultsSource(fill, RemoteInput.SOURCE_FREE_FORM_INPUT)
            return try {
                action.actionIntent.send(context, 0, fill, null, null, null, activityOptions())
                null
            } catch (e: android.app.PendingIntent.CanceledException) {
                "cancelled"
            } catch (e: SecurityException) {
                "denied"
            }
        }
    }
}
