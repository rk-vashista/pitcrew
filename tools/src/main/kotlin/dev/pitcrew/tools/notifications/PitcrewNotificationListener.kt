package dev.pitcrew.tools.notifications

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Feeds the messaging notifications and the phone's incoming-call notification to the tools. The
 * user turns this on in system settings ("Notification access"); until then none of its callbacks run.
 *
 * Notification content is private: this class never logs it.
 */
public class PitcrewNotificationListener : NotificationListenerService() {
    private lateinit var parser: NotificationParser

    override fun onCreate() {
        super.onCreate()
        parser = NotificationParser(applicationContext)
    }

    override fun onListenerConnected() {
        Notifications.connected.value = true
        val active = try {
            activeNotifications.orEmpty()
        } catch (_: SecurityException) {
            emptyArray()
        }
        Notifications.store.replaceAll(active.mapNotNull { parser.parse(it) })
        Notifications.calls.update(active.toList())
    }

    override fun onListenerDisconnected() {
        Notifications.connected.value = false
        Notifications.store.clear()
        // The system may unbind us after a crash or a settings change; ask to be bound again.
        try {
            requestRebind(ComponentName(this, PitcrewNotificationListener::class.java))
        } catch (_: Exception) {
            // Access was revoked: nothing to rebind to.
        }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (sbn.notification.category == Notification.CATEGORY_CALL) {
            Notifications.calls.posted(sbn)
            return
        }
        parser.parse(sbn)?.let { Notifications.store.onPosted(it) }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        if (sbn.notification.category == Notification.CATEGORY_CALL) {
            Notifications.calls.removed(sbn)
            return
        }
        Notifications.store.onRemoved(sbn.key)
    }

    public companion object {
        /** Component name used to authorise `MediaSessionManager.getActiveSessions`. */
        public fun componentName(context: Context): ComponentName =
            ComponentName(context.applicationContext, PitcrewNotificationListener::class.java)
    }
}

/** Process-wide state shared between the listener service (system-bound) and the tools. */
internal object Notifications {
    val store = MessageStore()
    val calls = CallNotifications()
    val connected = MutableStateFlow(false)
    val isConnected: StateFlow<Boolean> get() = connected.asStateFlow()
}
