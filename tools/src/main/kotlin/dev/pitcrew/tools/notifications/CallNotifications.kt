package dev.pitcrew.tools.notifications

import android.app.Notification
import android.app.PendingIntent
import android.service.notification.StatusBarNotification
import dev.pitcrew.core.log.PitcrewLog

/**
 * The phone app's incoming-call notification. `TelephonyCallback` says a call is ringing but not who
 * is calling (that needs `READ_CALL_LOG`); the notification's title is the contact's name or the
 * number. Its Answer and Decline buttons are the way to answer when `TelecomManager` refuses.
 *
 * Only a notification of `CATEGORY_CALL` from the default dialer or the system's phone components counts
 * ([CallNotificationActions.isTrustedSource]). The buttons are found two ways: the `CallStyle` intents of Android 12 and
 * later, and otherwise the notification's plain actions, by their titles.
 *
 * @param defaultDialer the package of the default phone app, read each time, or null when unknown.
 */
internal class CallNotifications(private val defaultDialer: () -> String? = { null }) {
    class Ringing(val title: String?, val packageName: String?, val answer: PendingIntent?, val decline: PendingIntent?)

    private val lock = Any()
    private var current: Pair<String, Ringing>? = null

    fun update(all: List<StatusBarNotification>) {
        all.firstOrNull { it.notification.category == Notification.CATEGORY_CALL && isIncoming(it.notification) }?.let { posted(it) }
    }

    fun posted(sbn: StatusBarNotification) {
        val n = sbn.notification
        if (!isIncoming(n)) return
        if (!CallNotificationActions.isTrustedSource(sbn.packageName, defaultDialer())) {
            PitcrewLog.w(PitcrewLog.CALLS, "ignored a call notification from ${sbn.packageName}: not the phone app")
            return
        }
        val extras = n.extras
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.takeIf { it.isNotBlank() }
        var answer = extras.getParcelable(Notification.EXTRA_ANSWER_INTENT, PendingIntent::class.java)
        var decline = extras.getParcelable(Notification.EXTRA_DECLINE_INTENT, PendingIntent::class.java)
        val actions = n.actions.orEmpty()
        val titles = actions.map { it.title }
        val fromStyle = answer != null || decline != null
        if (answer == null) answer = CallNotificationActions.answerIndex(titles)?.let { actions[it].actionIntent }
        if (decline == null) decline = CallNotificationActions.declineIndex(titles)?.let { actions[it].actionIntent }
        // The button labels are the phone app's own words ("Answer", "Decline"), not the caller's: safe to log.
        PitcrewLog.i(
            PitcrewLog.CALLS,
            "call notification from ${sbn.packageName}: callStyle=$fromStyle, answer=${answer != null}, decline=${decline != null}, " +
                "actions=${titles.map { it.toString() }}",
        )
        synchronized(lock) { current = sbn.key to Ringing(title, sbn.packageName, answer, decline) }
    }

    fun removed(sbn: StatusBarNotification) {
        synchronized(lock) { if (current?.first == sbn.key) current = null }
    }

    fun ringing(): Ringing? = synchronized(lock) { current?.second }

    private fun isIncoming(n: Notification): Boolean {
        val type = n.extras.getInt(Notification.EXTRA_CALL_TYPE, -1)
        return type == Notification.CallStyle.CALL_TYPE_INCOMING || type == -1 // -1: an older dialer without CallStyle
    }
}
