package dev.pitcrew.app.ui.onboarding

import dev.pitcrew.app.data.SampleStarterStates
import dev.pitcrew.app.system.AppPermission
import dev.pitcrew.app.system.PermissionsState
import dev.pitcrew.models.InstallState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OnboardingLogicTest {
    private fun state(
        step: OnboardingStep,
        granted: Set<AppPermission> = emptySet(),
        installs: Map<String, InstallState> = emptyMap(),
    ): OnboardingUiState {
        val models = SampleStarterStates.map { it.copy(install = installs[it.entry.id] ?: it.install) }
        return OnboardingUiState(
            step = step,
            permissions = PermissionsState(granted),
            crew = buildStarterCrew(models),
        )
    }

    @Test
    fun `steps run in the agreed order and stop at both ends`() {
        assertEquals(
            listOf("Welcome", "Crew", "Microphone", "Notifications", "NotificationAccess", "Calls", "Car", "Done"),
            OnboardingStep.entries.map { it.name },
        )
        assertEquals(OnboardingStep.Welcome, OnboardingStep.Welcome.previous())
        assertEquals(OnboardingStep.Done, OnboardingStep.Done.next())
        assertEquals(OnboardingStep.Crew, OnboardingStep.Welcome.next())
    }

    @Test
    fun `a saved position out of range falls back to the first step`() {
        assertEquals(OnboardingStep.Welcome, OnboardingStep.fromOrdinal(99))
        assertEquals(OnboardingStep.Car, OnboardingStep.fromOrdinal(OnboardingStep.Car.ordinal))
    }

    @Test
    fun `a permission step is satisfied only by its own permission`() {
        val granted = PermissionsState(setOf(AppPermission.Microphone))
        assertTrue(OnboardingStep.Microphone.isSatisfied(granted))
        assertFalse(OnboardingStep.NotificationAccess.isSatisfied(granted))
        assertFalse(OnboardingStep.Welcome.isSatisfied(granted))
    }

    @Test
    fun `a missing permission asks for it and a granted one continues`() {
        assertEquals(PrimaryAction.AllowPermission, primaryActionFor(state(OnboardingStep.Microphone), emptySet()))
        assertEquals(PrimaryAction.Continue, primaryActionFor(state(OnboardingStep.Microphone, setOf(AppPermission.Microphone)), emptySet()))
    }

    @Test
    fun `a permission the system will not ask for again opens app info`() {
        val blocked = setOf(AppPermission.Microphone)
        assertEquals(PrimaryAction.OpenAppSettings, primaryActionFor(state(OnboardingStep.Microphone), blocked))
    }

    @Test
    fun `notification access goes to its settings page even when blocked is empty`() {
        assertEquals(PrimaryAction.OpenNotificationAccess, primaryActionFor(state(OnboardingStep.NotificationAccess), emptySet()))
    }

    @Test
    fun `every step the user has not completed can be skipped`() {
        assertFalse(canSkip(state(OnboardingStep.Welcome)))
        assertFalse(canSkip(state(OnboardingStep.Done)))
        assertTrue(canSkip(state(OnboardingStep.Crew)))
        assertTrue(canSkip(state(OnboardingStep.Calls)))
        assertFalse(canSkip(state(OnboardingStep.Calls, setOf(AppPermission.Calls))))
    }

    @Test
    fun `the crew step downloads, then continues while downloads run`() {
        assertEquals(PrimaryAction.DownloadCrew, primaryActionFor(state(OnboardingStep.Crew), emptySet()))
        val running = state(OnboardingStep.Crew, installs = mapOf(dev.pitcrew.models.CrewModels.DEFAULT_LISTENER to InstallState.Queued))
        assertEquals(PrimaryAction.Continue, primaryActionFor(running, emptySet()))
        assertFalse(canSkip(running))
        val failed = state(OnboardingStep.Crew, installs = mapOf(dev.pitcrew.models.CrewModels.DEFAULT_LISTENER to InstallState.Failed("No network")))
        assertEquals(PrimaryAction.RetryDownload, primaryActionFor(failed, emptySet()))
        assertTrue(canSkip(failed))
    }
}
