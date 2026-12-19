package dev.pitcrew.tools.notifications

import android.app.Notification
import android.app.PendingIntent
import android.service.notification.StatusBarNotification

/**
 * The phone app's incoming-call notification. `TelephonyCallback` says a call is ringing but not who
 * is calling (that needs `READ_CALL_LOG`); the notification's title is the contact's name or the
 * number. Its answer and decline intents are a fallback when `TelecomManager` refuses.
 */
internal class CallNotifications {
    class Ringing(val title: String?, val answer: PendingIntent?, val decline: PendingIntent?)

    private val lock = Any()
    private var current: Pair<String, Ringing>? = null

    fun update(all: List<StatusBarNotification>) {
        all.firstOrNull { it.notification.category == Notification.CATEGORY_CALL && isIncoming(it.notification) }?.let { posted(it) }
    }

    fun posted(sbn: StatusBarNotification) {
        val n = sbn.notification
        if (!isIncoming(n)) return
        val extras = n.extras
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.takeIf { it.isNotBlank() }
        val answer = extras.getParcelable(EXTRA_ANSWER_INTENT, PendingIntent::class.java)
        val decline = extras.getParcelable(EXTRA_DECLINE_INTENT, PendingIntent::class.java)
        synchronized(lock) { current = sbn.key to Ringing(title, answer, decline) }
    }

    fun removed(sbn: StatusBarNotification) {
        synchronized(lock) { if (current?.first == sbn.key) current = null }
    }

    fun ringing(): Ringing? = synchronized(lock) { current?.second }

    private fun isIncoming(n: Notification): Boolean {
        val type = n.extras.getInt(Notification.EXTRA_CALL_TYPE, -1)
        return type == Notification.CallStyle.CALL_TYPE_INCOMING || type == -1 // -1: an older dialer without CallStyle
    }

    private companion object {
        const val EXTRA_ANSWER_INTENT = "android.answerIntent"
        const val EXTRA_DECLINE_INTENT = "android.declineIntent"
    }
}
