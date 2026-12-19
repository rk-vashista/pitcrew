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
private const val EXTRA_TEXTS = "texts"
private const val EXTRA_SENDERS = "senders"
private const val EXTRA_GROUP = "group"
private const val EXTRA_ID = "id"
private const val EXTRA_MODE = "mode"
private const val EXTRA_GAP = "gap"
private const val EXTRA_APPEND = "append"
private const val EXTRA_CLEAR = "clear"

/**
 * Debug-only. Posts messaging notifications from Pitcrew itself, so the whole announce, read and reply path can be
 * tried without real contacts. These are Pitcrew's own test notifications and nothing else: no other app's
 * notification is ever touched. Pitcrew's announcement rules accept the `pitcrew_test_messages` channel for
 * exactly this.
 *
 * ```
 * adb shell 'am broadcast -n dev.pitcrew.app/dev.pitcrew.tools.debug.FakeMessageReceiver -a dev.pitcrew.debug.FAKE_MESSAGE --es sender Rahul --es text "where are you?"'
 * ```
 *
 * Extras (all optional):
 * - `sender`, `text`: one message. Defaults "Test Sender" and "Test message".
 * - `texts`: several messages separated by `|`, oldest first, in place of `text`.
 * - `senders`: who wrote each of `texts`, separated by `|`. Shorter than `texts` is repeated, so a group needs
 *   at least two names. Defaults to `sender`.
 * - `group`: a group chat's name. Without it the chat is one-to-one.
 * - `id`: which conversation (an int, default 0). Another `id` is another chat.
 * - `mode`: `update` (default) posts one notification that grows by one message every `gap` ms, as WhatsApp does;
 *   `batch` posts one notification holding all of them at once; `separate` posts one notification per message,
 *   as some apps do.
 * - `gap`: milliseconds between messages in `update` and `separate`, 0 to 3000. Default 400, so a burst falls
 *   inside the 2.5 s settle window.
 * - `append`: true to add to what the conversation `id` already shows instead of starting it again. Use it to
 *   send a second message later and see that only the new one is announced.
 * - `clear`: true to remove the fake conversation `id` (and its separate notifications) and post nothing.
 *
 * Every notification has a real inline-reply action. Sending a reply updates it with "You: ..." and records the
 * text in [FakeMessageLog]; nothing is sent anywhere. The text is Pitcrew's own test data, so it is logged here,
 * which release builds (without this source set) never do.
 */
public class FakeMessageReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext
        val id = intent.getIntExtra(EXTRA_ID, 0)
        if (intent.getBooleanExtra(EXTRA_CLEAR, false)) {
            clear(app, id)
            return
        }
        val spec = FakeMessageSpec.parse(
            sender = intent.getStringExtra(EXTRA_SENDER),
            text = intent.getStringExtra(EXTRA_TEXT),
            texts = intent.getStringExtra(EXTRA_TEXTS),
            senders = intent.getStringExtra(EXTRA_SENDERS),
            mode = intent.getStringExtra(EXTRA_MODE),
            gap = if (intent.hasExtra(EXTRA_GAP)) intent.getIntExtra(EXTRA_GAP, FakeMessageSpec.DEFAULT_GAP_MILLIS) else null,
        )
        val group = intent.getStringExtra(EXTRA_GROUP)
        val append = intent.getBooleanExtra(EXTRA_APPEND, false)
        Log.d(TAG, "fake messages: id=$id mode=${spec.mode} group=$group append=$append ${spec.messages}")

        if (spec.gapMillis == 0 || spec.messages.size == 1 || spec.mode == FakeMessageSpec.Mode.BATCH) {
            run(app, id, group, spec, append, pause = {})
            return
        }
        // Messages arrive over a second or two: finish the broadcast off the main thread, with the system's leave.
        val pending = goAsync()
        Thread {
            try {
                run(app, id, group, spec, append, pause = { Thread.sleep(spec.gapMillis.toLong()) })
            } finally {
                pending.finish()
            }
        }.start()
    }

    public companion object {
        internal fun run(context: Context, id: Int, group: String?, spec: FakeMessageSpec, append: Boolean, pause: () -> Unit) {
            when (spec.mode) {
                FakeMessageSpec.Mode.BATCH -> {
                    val base = if (append) FakeMessageLog.history[id].orEmpty() else emptyList()
                    val batch = spec.messages.map { (who, said) -> FakeMessage(who, said, 0L) }
                    FakeMessageLog.history[id] = (base + restamp(base, batch)).takeLast(MAX_HISTORY)
                    post(context, id, group)
                }
                FakeMessageSpec.Mode.UPDATE -> {
                    var shown = if (append) FakeMessageLog.history[id].orEmpty() else emptyList()
                    spec.messages.forEachIndexed { i, (who, said) ->
                        if (i > 0) pause()
                        shown = (shown + stamped(shown, who, said)).takeLast(MAX_HISTORY)
                        FakeMessageLog.history[id] = shown
                        post(context, id, group)
                    }
                }
                FakeMessageSpec.Mode.SEPARATE -> spec.messages.forEachIndexed { i, (who, said) ->
                    if (i > 0) pause()
                    FakeMessageLog.history[id + i] = listOf(stamped(emptyList(), who, said))
                    post(context, id + i, group)
                }
            }
        }

        private const val MAX_HISTORY = 12

        /** A new message stamped one millisecond after the newest shown, so timestamps never repeat or go back. */
        private fun stamped(shown: List<FakeMessage>, who: String, said: String): FakeMessage {
            val at = maxOf(System.currentTimeMillis(), (shown.maxOfOrNull { it.at } ?: 0L) + 1)
            return FakeMessage(who, said, at)
        }

        /** Stamps a batch in order, 1 ms apart, so they keep their order and never share an instant. */
        private fun restamp(shown: List<FakeMessage>, batch: List<FakeMessage>): List<FakeMessage> {
            var last = maxOf(System.currentTimeMillis(), (shown.maxOfOrNull { it.at } ?: 0L) + 1) - 1
            return batch.map { m -> FakeMessage(m.who, m.text, ++last) }
        }

        internal fun clear(context: Context, id: Int) {
            val manager = NotificationManagerCompat.from(context)
            for (i in id until id + 16) {
                manager.cancel(TAG, 4200 + i)
                FakeMessageLog.history.remove(i)
            }
        }

        /** Posts (or updates) conversation [id] showing everything in its history. */
        internal fun post(context: Context, id: Int, group: String?) {
            val manager = context.getSystemService(NotificationManager::class.java)
            if (manager.getNotificationChannel(CHANNEL_ID) == null) {
                manager.createNotificationChannel(NotificationChannel(CHANNEL_ID, "Test messages", NotificationManager.IMPORTANCE_DEFAULT))
            }
            val history = FakeMessageLog.history[id].orEmpty()
            val me = Person.Builder().setName("You").setKey("pitcrew-self").build()
            val people = HashMap<String, Person>()
            fun person(name: String) = if (name == "You") me else people.getOrPut(name) { Person.Builder().setName(name).setKey("pitcrew-fake-$name").build() }

            val style = NotificationCompat.MessagingStyle(me)
            if (group != null) style.setConversationTitle(group).setGroupConversation(true)
            history.forEach { style.addMessage(it.text, it.at, person(it.who)) }

            val lastSender = history.lastOrNull { it.who != "You" }?.who ?: "Test Sender"
            val replyIntent = Intent(context, FakeReplyReceiver::class.java)
                .putExtra(EXTRA_SENDER, lastSender)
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
                .setWhen(history.lastOrNull()?.at ?: System.currentTimeMillis())
                .build()
            try {
                NotificationManagerCompat.from(context).notify(TAG, 4200 + id, notification)
            } catch (e: SecurityException) {
                Log.w(TAG, "POST_NOTIFICATIONS is not granted, so the fake message was not shown")
            }
        }
    }
}

/** Receives the inline reply, records it and shows it as "You: ..." in the same notification. */
public class FakeReplyReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val reply = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(REPLY_KEY)?.toString() ?: return
        val id = intent.getIntExtra(EXTRA_ID, 0)
        val group = intent.getStringExtra(EXTRA_GROUP)
        FakeMessageLog.replies += reply
        Log.d(TAG, "reply recorded for id=$id: $reply")
        val shown = FakeMessageLog.history[id].orEmpty()
        val at = maxOf(System.currentTimeMillis(), (shown.maxOfOrNull { it.at } ?: 0L) + 1)
        FakeMessageLog.history[id] = (shown + FakeMessage("You", reply, at)).takeLast(12)
        FakeMessageReceiver.post(context, id, group)
        // Also tell any test that is listening.
        ContextCompat.getMainExecutor(context).execute { FakeMessageLog.listener?.invoke(reply) }
    }
}

/** One message of a fake conversation, with a fixed timestamp so re-posting the notification never makes it look new. */
internal data class FakeMessage(val who: String, val text: String, val at: Long)

/** What the fake conversation received, for device tests. Not persisted. */
public object FakeMessageLog {
    /** Replies sent from the fake notification, oldest first. */
    public val replies: MutableList<String> = java.util.Collections.synchronizedList(mutableListOf())

    internal val history = java.util.concurrent.ConcurrentHashMap<Int, List<FakeMessage>>()

    @Volatile
    public var listener: ((String) -> Unit)? = null
}

/** The extras of a FAKE_MESSAGE broadcast, parsed. Plain Kotlin so it is unit tested without a device. */
internal class FakeMessageSpec(val messages: List<Pair<String, String>>, val mode: Mode, val gapMillis: Int) {
    enum class Mode { UPDATE, BATCH, SEPARATE }

    companion object {
        const val DEFAULT_GAP_MILLIS = 400
        const val MAX_GAP_MILLIS = 3_000
        const val MAX_MESSAGES = 12
        private val SEPARATOR = Regex("""\s*\|\s*""")

        fun parse(sender: String?, text: String?, texts: String?, senders: String?, mode: String?, gap: Int?): FakeMessageSpec {
            val bodies = texts?.takeIf { it.isNotBlank() }?.trim()?.split(SEPARATOR)?.filter { it.isNotEmpty() }
                ?: listOf(text ?: "Test message")
            val names = senders?.takeIf { it.isNotBlank() }?.trim()?.split(SEPARATOR)?.filter { it.isNotEmpty() }
                ?: listOf(sender?.takeIf { it.isNotBlank() } ?: "Test Sender")
            val pairs = bodies.take(MAX_MESSAGES).mapIndexed { i, body -> names[i % names.size] to body }
            val chosen = when (mode?.lowercase()) {
                "batch" -> Mode.BATCH
                "separate" -> Mode.SEPARATE
                else -> Mode.UPDATE
            }
            return FakeMessageSpec(pairs, chosen, (gap ?: DEFAULT_GAP_MILLIS).coerceIn(0, MAX_GAP_MILLIS))
        }
    }
}
