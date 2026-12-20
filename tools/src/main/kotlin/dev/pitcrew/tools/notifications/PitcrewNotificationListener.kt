package dev.pitcrew.tools.notifications

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.provider.Telephony
import android.telecom.TelecomManager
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
        Notifications.configure(applicationContext)
        parser = NotificationParser(applicationContext)
    }

    override fun onListenerConnected() {
        Notifications.connected.value = true
        val active = try {
            activeNotifications.orEmpty()
        } catch (_: SecurityException) {
            emptyArray()
        }
        val ranking = try {
            currentRanking
        } catch (_: Exception) {
            null
        }
        Notifications.store.replaceAll(active.filter { it.notification.category != Notification.CATEGORY_CALL }.map { parser.parse(it, importanceOf(ranking, it.key)) })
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

    override fun onNotificationPosted(sbn: StatusBarNotification, rankingMap: RankingMap?) {
        if (sbn.notification.category == Notification.CATEGORY_CALL) {
            Notifications.calls.posted(sbn)
            return
        }
        Notifications.store.onPosted(parser.parse(sbn, importanceOf(rankingMap, sbn.key)))
    }

    /** The importance of the channel this notification was posted to, as the user has it set, or null if unknown. */
    private fun importanceOf(ranking: RankingMap?, key: String): Int? {
        if (ranking == null) return null
        val r = Ranking()
        return if (ranking.getRanking(key, r)) r.importance else null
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
    @Volatile
    private var ownPackage = ""

    @Volatile
    private var defaultSms: () -> String? = { null }

    @Volatile
    private var defaultDialerPackage: () -> String? = { null }

    val store = MessageStore(AnnouncePolicy(ownPackage = { ownPackage }, defaultSmsPackage = { defaultSms() }))
    val calls = CallNotifications(defaultDialer = { defaultDialerPackage() })
    val connected = MutableStateFlow(false)

    /** Tells the announcement policy which package is Pitcrew's own and how to find the default SMS app. Cheap and idempotent. */
    fun configure(context: Context) {
        val app = context.applicationContext
        ownPackage = app.packageName
        defaultSms = {
            try {
                Telephony.Sms.getDefaultSmsPackage(app)
            } catch (_: Exception) {
                null
            }
        }
        defaultDialerPackage = {
            try {
                app.getSystemService(TelecomManager::class.java)?.defaultDialerPackage
            } catch (_: Exception) {
                null
            }
        }
    }
    val isConnected: StateFlow<Boolean> get() = connected.asStateFlow()
}
