package dev.pitcrew.app.testing

import dev.pitcrew.app.system.AppPermission
import dev.pitcrew.app.system.BondedDevices
import dev.pitcrew.app.system.PermissionChecker
import dev.pitcrew.app.system.PermissionsRepository
import dev.pitcrew.core.settings.CarDevice
import dev.pitcrew.core.settings.PitcrewSettings
import dev.pitcrew.core.settings.SettingsStore
import dev.pitcrew.core.tools.Requirement
import dev.pitcrew.core.tools.ToolAvailability
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** A [SettingsStore] that keeps its value in memory. */
class InMemorySettingsStore(initial: PitcrewSettings = PitcrewSettings()) : SettingsStore {
    private val state = MutableStateFlow(initial)
    override val settings: StateFlow<PitcrewSettings> = state.asStateFlow()

    override suspend fun update(transform: (PitcrewSettings) -> PitcrewSettings) {
        state.value = transform(state.value)
    }
}

/** A [PermissionChecker] whose answers a test sets. */
class FakePermissionChecker(initial: Set<AppPermission> = emptySet()) : PermissionChecker {
    var granted: Set<AppPermission> = initial

    override fun isGranted(permission: AppPermission): Boolean = permission in granted
}

class FakeBondedDevices(var devices: List<CarDevice> = emptyList()) : BondedDevices {
    override fun list(): List<CarDevice> = devices
}

fun permissionsRepository(checker: FakePermissionChecker, scope: CoroutineScope) =
    PermissionsRepository(checker, FakeToolAvailability(), scope)

/** A [ToolAvailability] that reports nothing missing unless a test says otherwise. */
class FakeToolAvailability(missing: Set<Requirement> = emptySet()) : ToolAvailability {
    override val missing: StateFlow<Set<Requirement>> = MutableStateFlow(missing)
}
