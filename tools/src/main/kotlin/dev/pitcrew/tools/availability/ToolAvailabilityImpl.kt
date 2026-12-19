package dev.pitcrew.tools.availability

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import dev.pitcrew.core.tools.Requirement
import dev.pitcrew.core.tools.ToolAvailability
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.stateIn

/**
 * Reports which grants are still missing. Permissions and notification access are changed by the user
 * outside the app, so the state is re-read every [POLL_MILLIS] while anything collects it, and at once
 * when collection starts.
 */
internal class ToolAvailabilityImpl(context: Context) : ToolAvailability {
    private val app = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override val missing: StateFlow<Set<Requirement>> = flow {
        while (true) {
            emit(compute())
            delay(POLL_MILLIS)
        }
    }.distinctUntilChanged().stateIn(scope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), compute())

    /** Reads the grants now, without waiting for the next poll. */
    fun compute(): Set<Requirement> = buildSet {
        if (!hasNotificationAccess()) add(Requirement.NOTIFICATION_ACCESS)
        if (!granted(Manifest.permission.READ_PHONE_STATE)) add(Requirement.READ_PHONE_STATE)
        if (!granted(Manifest.permission.ANSWER_PHONE_CALLS)) add(Requirement.ANSWER_PHONE_CALLS)
        if (!granted(Manifest.permission.READ_CONTACTS)) add(Requirement.READ_CONTACTS)
    }

    fun hasNotificationAccess(): Boolean = NotificationManagerCompat.getEnabledListenerPackages(app).contains(app.packageName)

    fun granted(permission: String): Boolean = ContextCompat.checkSelfPermission(app, permission) == PackageManager.PERMISSION_GRANTED

    private companion object {
        const val POLL_MILLIS = 2_000L
        const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}
