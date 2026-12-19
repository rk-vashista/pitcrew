package dev.pitcrew.tools.notifications

import android.app.Notification
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat

/**
 * Reads a [Notification] into [NotificationFacts], the plain data the announcement rules work on. It decides
 * nothing: whether to announce is [AnnouncePolicy]'s job, and what is new is [ConversationTracker]'s. It reads
 * `MessagingStyle` first and falls back to the notification's title and text.
 *
 * Message text is private: nothing here logs it.
 */
internal class NotificationParser(
    private val context: Context,
    private val appLabel: (String) -> String = { pkg -> labelOf(context, pkg) },
) {
    /** [importance] is the channel importance from the listener's ranking, or null when unknown. */
    fun parse(sbn: StatusBarNotification, importance: Int? = null): ParsedNotification =
        parse(sbn.notification, sbn.key, sbn.packageName, sbn.postTime, importance)

    fun parse(notification: Notification, key: String, packageName: String, postTime: Long, importance: Int? = null): ParsedNotification {
        val style = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(notification)
        val reply = findReplyAction(notification)
        val read = findMarkReadAction(notification)
        val extras = notification.extras
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty().trim()

        val messages: List<RawMessage>
        val groupTitle: String?
        if (style != null && style.messages.isNotEmpty()) {
            val user = style.user
            messages = style.messages.map { m ->
                val person = m.person
                val self = person == null || (person.key != null && person.key == user.key) || (person.key == null && person.name == user.name)
                RawMessage(
                    timestamp = m.timestamp,
                    senderName = person?.name?.toString()?.trim()?.takeIf { it.isNotEmpty() } ?: title,
                    senderKey = person?.key,
                    text = m.text?.toString().orEmpty().trim(),
                    fromSelf = self,
                )
            }
            groupTitle = if (style.isGroupConversation) {
                (style.conversationTitle?.toString() ?: extras.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)?.toString())
                    ?.trim()?.takeIf { it.isNotEmpty() } ?: title.takeIf { it.isNotEmpty() }
            } else {
                null
            }
        } else {
            val text = (extras.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: extras.getCharSequence(Notification.EXTRA_TEXT))?.toString().orEmpty().trim()
            val at = notification.`when`.takeIf { it > 0 } ?: postTime
            messages = listOf(RawMessage(at, title, null, text, fromSelf = false))
            groupTitle = null
        }
        val conversation = notification.shortcutId?.takeIf { it.isNotBlank() }
            ?: groupTitle
            ?: messages.firstOrNull { !it.fromSelf }?.let { it.senderKey ?: it.senderName }
            ?: title
        val facts = NotificationFacts(
            key = key,
            packageName = packageName,
            appLabel = appLabel(packageName),
            category = notification.category,
            channelId = notification.channelId,
            importance = importance,
            isGroupSummary = notification.flags and Notification.FLAG_GROUP_SUMMARY != 0,
            isOngoing = notification.flags and (Notification.FLAG_ONGOING_EVENT or Notification.FLAG_FOREGROUND_SERVICE) != 0,
            hasMessagingStyle = style != null,
            hasReplyAction = reply != null,
            conversationKey = "$packageName|$conversation",
            conversationTitle = groupTitle,
            messages = messages,
        )
        return ParsedNotification(
            facts = facts,
            reply = reply?.let { action -> Replier(context, action) },
            read = read?.let { action -> ReadChannel { send(context, action) } },
        )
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
