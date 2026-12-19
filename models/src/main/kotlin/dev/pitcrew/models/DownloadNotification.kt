package dev.pitcrew.models

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.pm.ServiceInfo
import androidx.work.ForegroundInfo

private const val CHANNEL_ID = "model_downloads"
private const val PERCENT = 100

/** The ongoing notification shown while a model installs in the background. */
internal class DownloadNotification(private val context: Context) {
    /** Foreground info for installing the model called [modelName], currently in [state]. */
    fun foregroundInfo(modelId: String, modelName: String, state: InstallState): ForegroundInfo {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Model downloads", NotificationManager.IMPORTANCE_LOW),
        )
        val builder = Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(modelName)
            .setCategory(Notification.CATEGORY_PROGRESS)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
        context.packageManager.getLaunchIntentForPackage(context.packageName)?.let { launch ->
            builder.setContentIntent(
                PendingIntent.getActivity(context, 0, launch, PendingIntent.FLAG_IMMUTABLE),
            )
        }
        when (state) {
            is InstallState.Downloading -> {
                val percent = if (state.totalBytes > 0) (state.downloadedBytes * PERCENT / state.totalBytes).toInt() else 0
                builder.setContentText("Downloading $percent%").setProgress(PERCENT, percent, false)
            }
            InstallState.Verifying -> builder.setContentText("Verifying").setProgress(0, 0, true)
            InstallState.Extracting -> builder.setContentText("Unpacking").setProgress(0, 0, true)
            else -> builder.setContentText("Waiting to start").setProgress(0, 0, true)
        }
        return ForegroundInfo(modelId.hashCode(), builder.build(), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
    }
}
