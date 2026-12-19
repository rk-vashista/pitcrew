package dev.pitcrew.app.system

import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.app.StatusBarManager
import androidx.annotation.StringRes
import androidx.annotation.DrawableRes
import androidx.core.content.ContextCompat
import java.util.function.Consumer

/**
 * Component names that live in the `tools` and `driving` modules. Referenced by name, so the app
 * module needs no code dependency on them for settings screens and tile prompts.
 */
internal object ComponentNames {
    const val NOTIFICATION_LISTENER = "dev.pitcrew.tools.notifications.PitcrewNotificationListener"
    const val DRIVING_TILE = "dev.pitcrew.driving.tile.DrivingTileService"
}

/** Opens system screens that Pitcrew cannot change itself. Every function is safe to call when the screen is missing. */
object SystemIntents {
    /**
     * Notification access for Pitcrew, directly on its own page where the system supports it (API 30+),
     * otherwise or if that page cannot be opened, the list of all apps.
     */
    fun openNotificationAccess(context: Context) {
        val listener = ComponentName(context.packageName, ComponentNames.NOTIFICATION_LISTENER)
        val detail = Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
            .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, listener.flattenToString())
        val openedDetail = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && launch(context, detail)
        if (!openedDetail) launch(context, Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
    }

    /** App info for Pitcrew, which holds "Allow restricted settings" in its overflow menu and the permission list. */
    fun openAppInfo(context: Context) {
        launch(context, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)))
    }

    /** Opens [url] in the browser. */
    fun openUrl(context: Context, url: String) {
        launch(context, Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    }

    /** Whether the system can show its "add tile" prompt (Android 13+). */
    fun canRequestTile(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

    /**
     * Asks the system to add the driving tile to Quick Settings. [onResult] gets true when the tile was
     * added or was already there, and false when the user declined or the system refused.
     */
    fun requestTile(context: Context, @StringRes label: Int, @DrawableRes icon: Int, onResult: (Boolean) -> Unit) {
        if (!canRequestTile()) return onResult(false)
        val manager = context.getSystemService(StatusBarManager::class.java) ?: return onResult(false)
        try {
            manager.requestAddTileService(
                ComponentName(context.packageName, ComponentNames.DRIVING_TILE),
                context.getString(label),
                Icon.createWithResource(context, icon),
                ContextCompat.getMainExecutor(context),
                Consumer { result ->
                    onResult(
                        result == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED ||
                            result == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED,
                    )
                },
            )
        } catch (_: RuntimeException) {
            onResult(false)
        }
    }

    private fun launch(context: Context, intent: Intent): Boolean = try {
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    } catch (_: ActivityNotFoundException) {
        false
    } catch (_: SecurityException) {
        false
    }
}
