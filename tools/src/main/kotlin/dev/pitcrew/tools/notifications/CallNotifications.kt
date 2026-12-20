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

    /** The phone app's notification for the call in progress; [hangUp] is its Hang up button. */
    class Ongoing(val packageName: String?, val hangUp: PendingIntent?)

    private val lock = Any()
    private var current: Pair<String, Ringing>? = null
    private var inCall: Pair<String, Ongoing>? = null

    fun update(all: List<StatusBarNotification>) {
        all.firstOrNull { it.notification.category == Notification.CATEGORY_CALL && isIncoming(it.notification) }?.let { posted(it) }
        all.firstOrNull { it.notification.category == Notification.CATEGORY_CALL && isOngoing(it.notification) }?.let { posted(it) }
    }

    fun posted(sbn: StatusBarNotification) {
        val n = sbn.notification
        if (isOngoing(n)) {
            if (!CallNotificationActions.isTrustedSource(sbn.packageName, defaultDialer())) return
            var hangUp = n.extras.getParcelable(Notification.EXTRA_HANG_UP_INTENT, PendingIntent::class.java)
            val actions = n.actions.orEmpty()
            if (hangUp == null) hangUp = CallNotificationActions.declineIndex(actions.map { it.title })?.let { actions[it].actionIntent }
            PitcrewLog.i(PitcrewLog.CALLS, "call in progress notification from ${sbn.packageName}: hangUp=${hangUp != null}, actions=${actions.map { it.title.toString() }}")
            synchronized(lock) { inCall = sbn.key to Ongoing(sbn.packageName, hangUp) }
            return
        }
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
        synchronized(lock) {
            if (current?.first == sbn.key) current = null
            if (inCall?.first == sbn.key) inCall = null
        }
    }

    fun ringing(): Ringing? = synchronized(lock) { current?.second }

    /** The notification of the call in progress, if the phone app posted one that Pitcrew may press. */
    fun ongoing(): Ongoing? = synchronized(lock) { inCall?.second }

    private fun isOngoing(n: Notification): Boolean =
        n.extras.getInt(Notification.EXTRA_CALL_TYPE, -1) == Notification.CallStyle.CALL_TYPE_ONGOING

    private fun isIncoming(n: Notification): Boolean {
        val type = n.extras.getInt(Notification.EXTRA_CALL_TYPE, -1)
        return type == Notification.CallStyle.CALL_TYPE_INCOMING || type == -1 // -1: an older dialer without CallStyle
    }
}
