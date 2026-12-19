package dev.pitcrew.app.ui.permission

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.core.content.edit

private const val PREFS_NAME = "permission_prompts"
private const val KEY_NOTIFICATIONS_REQUESTED = "notifications_requested"

/**
 * Whether to show the notification permission prompt now. Only Android 13 (API 33) and later
 * have the runtime permission, and the prompt is shown at most once: downloads work without
 * it, so a user who declined is not asked again.
 */
internal fun shouldRequestNotificationPermission(sdkInt: Int, granted: Boolean, alreadyRequested: Boolean): Boolean =
    sdkInt >= Build.VERSION_CODES.TIRAMISU && !granted && !alreadyRequested

/**
 * Returns a function that asks for `POST_NOTIFICATIONS` the first time it is called while the
 * permission is missing, and does nothing afterwards. The answer is ignored: downloads proceed
 * either way and just show no notification when it is denied.
 */
@Composable
fun rememberNotificationPermissionPrompt(): () -> Unit {
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    return remember(context, launcher) {
        {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val shouldRequest = shouldRequestNotificationPermission(
                sdkInt = Build.VERSION.SDK_INT,
                granted = ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                    PackageManager.PERMISSION_GRANTED,
                alreadyRequested = prefs.getBoolean(KEY_NOTIFICATIONS_REQUESTED, false),
            )
            if (shouldRequest) {
                prefs.edit { putBoolean(KEY_NOTIFICATIONS_REQUESTED, true) }
                launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }
}
