package dev.pitcrew.app.fake

import dev.pitcrew.core.tools.Requirement
import dev.pitcrew.core.tools.ToolAvailability
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Stand-in for the real `ToolAvailability` until the `tools` module is wired in. It reports that nothing
 * is missing, so the permission state the UI shows comes from the platform checks alone.
 */
class FakeToolAvailability(missing: Set<Requirement> = emptySet()) : ToolAvailability {
    override val missing: StateFlow<Set<Requirement>> = MutableStateFlow(missing)
}
