package dev.pitcrew.app.system

import dev.pitcrew.core.tools.ToolAvailability
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted

/** Which permissions are granted. */
data class PermissionsState(val granted: Set<AppPermission>) {
    fun isGranted(permission: AppPermission): Boolean = permission in granted

    /** The required permissions that are not granted, in declaration order. */
    val missingRequired: List<AppPermission>
        get() = AppPermission.entries.filter { it.required && it !in granted }

    companion object {
        val NoneGranted = PermissionsState(emptySet())
    }
}

/**
 * The single answer to "what has the user granted", shared by Drive, Settings and onboarding.
 *
 * The platform has no change callback for most permissions, so screens call [refresh] when they
 * resume, after a system dialog or a trip to system settings. [ToolAvailability] is merged in so
 * that anything the tools report as missing counts as missing here too.
 */
class PermissionsRepository(
    private val checker: PermissionChecker,
    availability: ToolAvailability,
    scope: CoroutineScope,
) {
    private val snapshot = MutableStateFlow(read())

    val state: StateFlow<PermissionsState> =
        combine(snapshot, availability.missing) { granted, missing ->
            PermissionsState(granted - missing.map { it.toAppPermission() }.toSet())
        }.stateIn(scope, SharingStarted.Eagerly, snapshot.value.let(::PermissionsState))

    /** Whether [permission] is granted at this instant. [state] follows a moment after [refresh]; this does not. */
    fun isGrantedNow(permission: AppPermission): Boolean = checker.isGranted(permission)

    /** Reads every permission again. Call from `onResume`. */
    fun refresh() {
        snapshot.value = read()
    }

    private fun read(): Set<AppPermission> = AppPermission.entries.filterTo(mutableSetOf()) { checker.isGranted(it) }
}
