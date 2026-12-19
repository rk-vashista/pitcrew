package dev.pitcrew.app.ui.permission

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.app.ActivityCompat
import dev.pitcrew.app.system.AppPermission
import dev.pitcrew.app.system.SystemIntents

/**
 * What a "Fix" or "Allow" button does for each permission: a runtime request, the notification
 * access screen, or App info once the system will not show its dialog any more.
 */
@Stable
class PermissionActions internal constructor(
    private val context: Context,
    private val launch: (AppPermission) -> Unit,
    private val blockedNames: () -> Set<String>,
) {
    /** True once the system has refused to ask again, so only App info can help. */
    fun isBlocked(permission: AppPermission): Boolean = permission.name in blockedNames()

    /** The set of permissions that only App info can fix. */
    val blocked: Set<AppPermission>
        get() = blockedNames().mapNotNullTo(mutableSetOf()) { name -> AppPermission.entries.firstOrNull { it.name == name } }

    /** Starts the fix for [permission]. */
    fun request(permission: AppPermission) {
        when {
            permission == AppPermission.NotificationAccess -> SystemIntents.openNotificationAccess(context)
            isBlocked(permission) -> SystemIntents.openAppInfo(context)
            permission.runtimePermissions.isEmpty() -> Unit
            else -> launch(permission)
        }
    }
}

/**
 * Remembers [PermissionActions] and the launcher behind them. [onChanged] runs after every system
 * dialog closes, whatever the answer, so the caller can read permissions again.
 */
@Composable
fun rememberPermissionActions(onChanged: () -> Unit): PermissionActions {
    val context = LocalContext.current
    var blocked by rememberSaveable { mutableStateOf(emptySet<String>()) }
    var pending by remember { mutableStateOf<AppPermission?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        val asked = pending
        pending = null
        val activity = context.findActivity()
        val denied = result.filterValues { granted -> !granted }.keys
        // After a first denial the system still shows a rationale flag; once that is gone, it will not ask again.
        val canAskAgain = activity != null && denied.any { ActivityCompat.shouldShowRequestPermissionRationale(activity, it) }
        if (asked != null && denied.isNotEmpty() && !canAskAgain) blocked = blocked + asked.name
        onChanged()
    }
    return remember(context, launcher) {
        PermissionActions(
            context = context,
            launch = { permission ->
                pending = permission
                launcher.launch(permission.runtimePermissions.toTypedArray())
            },
            blockedNames = { blocked },
        )
    }
}

private fun Context.findActivity(): Activity? = generateSequence(this) { (it as? ContextWrapper)?.baseContext }
    .filterIsInstance<Activity>()
    .firstOrNull()
