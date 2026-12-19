package dev.pitcrew.tools.debug

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.Person
import androidx.core.app.RemoteInput
import androidx.core.content.ContextCompat

private const val TAG = "PitcrewFakeMessage"
private const val CHANNEL_ID = "pitcrew_test_messages"
private const val REPLY_KEY = "pitcrew_reply"
private const val EXTRA_SENDER = "sender"
private const val EXTRA_TEXT = "text"
private const val EXTRA_GROUP = "group"
private const val EXTRA_ID = "id"

/**
 * Debug-only. Posts a messaging notification from Pitcrew itself:
 *
 * ```
 * adb shell am broadcast -a dev.pitcrew.debug.FAKE_MESSAGE --es sender Rahul --es text "where are you?"
 * ```
 *
 * Optional extras: `--es group "Family"` for a group chat, `--ei id 7` to post a second conversation.
 * The notification carries a real inline-reply action. Sending a reply updates it with "You: ..." and
 * records the text in [FakeMessageLog]; nothing is sent anywhere. The text is Pitcrew's own test data,
 * so it is logged here, which release builds (without this source set) never do.
 */
public class FakeMessageReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val sender = intent.getStringExtra(EXTRA_SENDER) ?: "Test Sender"
        val text = intent.getStringExtra(EXTRA_TEXT) ?: "Test message"
        val group = intent.getStringExtra(EXTRA_GROUP)
        val id = intent.getIntExtra(EXTRA_ID, 0)
        post(context, id, sender, text, group)
        Log.d(TAG, "posted fake message id=$id sender=$sender text=$text group=$group")
    }

    public companion object {
        internal fun post(context: Context, id: Int, sender: String, text: String, group: String?, previous: List<Pair<String, String>> = emptyList()) {
            val manager = context.getSystemService(NotificationManager::class.java)
            if (manager.getNotificationChannel(CHANNEL_ID) == null) {
                manager.createNotificationChannel(NotificationChannel(CHANNEL_ID, "Test messages", NotificationManager.IMPORTANCE_DEFAULT))
            }
            val me = Person.Builder().setName("You").setKey("pitcrew-self").build()
            val them = Person.Builder().setName(sender).setKey("pitcrew-fake-$sender").build()
            val style = NotificationCompat.MessagingStyle(me)
            if (group != null) {
                style.setConversationTitle(group).setGroupConversation(true)
            }
            val now = System.currentTimeMillis()
            // Strictly increasing timestamps, oldest first, so the newest message is unambiguous.
            previous.forEachIndexed { i, (who, said) ->
                style.addMessage(said, now - (previous.size - i) * 1000L, if (who == "You") me else them)
            }
            if (text.isNotEmpty()) style.addMessage(text, now, them)

            val replyIntent = Intent(context, FakeReplyReceiver::class.java)
                .putExtra(EXTRA_SENDER, sender)
                .putExtra(EXTRA_GROUP, group)
                .putExtra(EXTRA_ID, id)
            // Mutable so RemoteInput can add its results; explicit component, as Android 14 requires of mutable intents.
            val pending = PendingIntent.getBroadcast(
                context, id, replyIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
            )
            val action = NotificationCompat.Action.Builder(android.R.drawable.ic_menu_send, "Reply", pending)
                .addRemoteInput(RemoteInput.Builder(REPLY_KEY).setLabel("Reply").build())
                .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_REPLY)
                .setShowsUserInterface(false)
                .build()
            val notification = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.stat_notify_chat)
                .setStyle(style)
                .setCategory(NotificationCompat.CATEGORY_MESSAGE)
                .addAction(action)
                .setOnlyAlertOnce(true)
                .setAutoCancel(false)
                .setWhen(now)
                .build()
            try {
                NotificationManagerCompat.from(context).notify(TAG, 4200 + id, notification)
            } catch (e: SecurityException) {
                Log.w(TAG, "POST_NOTIFICATIONS is not granted, so the fake message was not shown")
            }
            FakeMessageLog.history[id] = (previous + (sender to text)).takeLast(6)
        }
    }
}

/** Receives the inline reply, records it and shows it as "You: ..." in the same notification. */
public class FakeReplyReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val reply = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(REPLY_KEY)?.toString() ?: return
        val sender = intent.getStringExtra(EXTRA_SENDER) ?: "Test Sender"
        val id = intent.getIntExtra(EXTRA_ID, 0)
        val group = intent.getStringExtra(EXTRA_GROUP)
        FakeMessageLog.replies += reply
        Log.d(TAG, "reply recorded for id=$id: $reply")
        val previous = (FakeMessageLog.history[id] ?: emptyList()) + ("You" to reply)
        FakeMessageReceiver.post(context, id, sender, "", group, previous)
        // Also tell any test that is listening.
        ContextCompat.getMainExecutor(context).execute { FakeMessageLog.listener?.invoke(reply) }
    }
}

/** What the fake conversation received, for device tests. Not persisted. */
public object FakeMessageLog {
    /** Replies sent from the fake notification, oldest first. */
    public val replies: MutableList<String> = java.util.Collections.synchronizedList(mutableListOf())

    internal val history = java.util.concurrent.ConcurrentHashMap<Int, List<Pair<String, String>>>()

    @Volatile
    public var listener: ((String) -> Unit)? = null
}
