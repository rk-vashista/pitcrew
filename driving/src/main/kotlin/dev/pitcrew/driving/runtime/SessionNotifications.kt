package dev.pitcrew.driving.runtime

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import dev.pitcrew.driving.R
import dev.pitcrew.driving.service.DrivingService
import dev.pitcrew.driving.tile.DrivingTrampolineActivity

/** Builds the two notifications Pitcrew posts: the persistent session one and the "start driving mode" prompt. */
internal class SessionNotifications(context: Context) {
    private val app = context.applicationContext
    private val manager = app.getSystemService(NotificationManager::class.java)

    private fun ensureChannels() {
        if (manager.getNotificationChannel(SESSION_CHANNEL) == null) {
            manager.createNotificationChannel(
                NotificationChannel(SESSION_CHANNEL, app.getString(R.string.driving_channel_session), NotificationManager.IMPORTANCE_LOW).apply {
                    setShowBadge(false)
                },
            )
        }
        if (manager.getNotificationChannel(PROMPT_CHANNEL) == null) {
            manager.createNotificationChannel(
                NotificationChannel(PROMPT_CHANNEL, app.getString(R.string.driving_channel_prompt), NotificationManager.IMPORTANCE_DEFAULT),
            )
        }
    }

    /** True while a call is in progress: the notification then offers End call in place of Talk. Set by the runtime. */
    @Volatile
    var callActive: Boolean = false

    /** The ongoing notification of a running session, with Talk and Stop, or End call and Stop during a call. Tapping it opens the app. */
    fun session(text: String): Notification {
        ensureChannels()
        val open = app.packageManager.getLaunchIntentForPackage(app.packageName)?.let {
            PendingIntent.getActivity(app, 0, it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        }
        val builder = NotificationCompat.Builder(app, SESSION_CHANNEL)
            .setSmallIcon(R.drawable.ic_pitcrew_notification)
            .setContentTitle(app.getString(R.string.driving_notification_title))
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
        sessionActions(callActive).forEach { action ->
            when (action) {
                SessionAction.TALK -> builder.addAction(0, app.getString(R.string.driving_action_talk), serviceAction(DrivingService.ACTION_TALK, 1))
                SessionAction.STOP -> builder.addAction(0, app.getString(R.string.driving_action_stop), serviceAction(DrivingService.ACTION_STOP, 2))
                SessionAction.END_CALL -> builder.addAction(0, app.getString(R.string.driving_action_end_call), serviceAction(DrivingService.ACTION_END_CALL, 4))
            }
        }
        return builder.build()
    }

    fun update(text: String) {
        try {
            manager.notify(DrivingService.NOTIFICATION_ID, session(text))
        } catch (_: SecurityException) {
            // Notifications are not allowed; the service keeps running without a visible update.
        }
    }

    /**
     * "Start driving mode", posted when a saved car connects. Tapping it opens the transparent
     * trampoline activity, which checks the microphone permission and the controller before it starts
     * the service. Starting the service directly from the notification would crash the app when
     * either is missing, because a service started as a foreground service must become one.
     */
    fun postStartPrompt() {
        ensureChannels()
        val start = PendingIntent.getActivity(
            app, 3,
            Intent(app, DrivingTrampolineActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra(DrivingTrampolineActivity.EXTRA_SOURCE, "car_prompt"),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification = NotificationCompat.Builder(app, PROMPT_CHANNEL)
            .setSmallIcon(R.drawable.ic_pitcrew_notification)
            .setContentTitle(app.getString(R.string.driving_prompt_title))
            .setContentText(app.getString(R.string.driving_prompt_text))
            .setContentIntent(start)
            .setAutoCancel(true)
            .addAction(0, app.getString(R.string.driving_action_start), start)
            .setCategory(NotificationCompat.CATEGORY_RECOMMENDATION)
            .build()
        try {
            manager.notify(PROMPT_ID, notification)
        } catch (_: SecurityException) {
            // POST_NOTIFICATIONS not granted.
        }
    }

    fun cancelStartPrompt() = manager.cancel(PROMPT_ID)

    private fun serviceAction(action: String, code: Int): PendingIntent =
        PendingIntent.getForegroundService(
            app, code, Intent(app, DrivingService::class.java).setAction(action),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

    companion object {
        const val SESSION_CHANNEL = "pitcrew_session"
        const val PROMPT_CHANNEL = "pitcrew_car_prompt"
        const val PROMPT_ID = 7101
    }
}
