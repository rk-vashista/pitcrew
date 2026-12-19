package dev.pitcrew.app.system

import android.content.Context
import android.content.pm.PackageManager
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat

/** Reads whether a permission is granted right now. A seam over the platform so ViewModels can be tested. */
interface PermissionChecker {
    fun isGranted(permission: AppPermission): Boolean
}

/** Checks permissions with platform APIs. Notification access is a listener-package check, not a runtime permission. */
class AndroidPermissionChecker(context: Context) : PermissionChecker {
    private val appContext = context.applicationContext

    override fun isGranted(permission: AppPermission): Boolean = when (permission) {
        AppPermission.NotificationAccess ->
            NotificationManagerCompat.getEnabledListenerPackages(appContext).contains(appContext.packageName)
        else -> permission.runtimePermissions.all {
            ContextCompat.checkSelfPermission(appContext, it) == PackageManager.PERMISSION_GRANTED
        }
    }
}
