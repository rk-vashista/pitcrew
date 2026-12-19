package dev.pitcrew.app.ui.onboarding

import androidx.lifecycle.SavedStateHandle
import dev.pitcrew.app.data.FakeModelRepository
import dev.pitcrew.app.data.SampleDevice
import dev.pitcrew.app.data.SampleStarterStates
import dev.pitcrew.app.system.AppPermission
import dev.pitcrew.app.testing.FakeBondedDevices
import dev.pitcrew.app.testing.FakePermissionChecker
import dev.pitcrew.app.testing.InMemorySettingsStore
import dev.pitcrew.app.testing.permissionsRepository
import dev.pitcrew.app.ui.models.MainDispatcherRule
import dev.pitcrew.core.settings.CarDevice
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class OnboardingViewModelTest {
    @get:Rule
    val mainDispatcher = MainDispatcherRule()

    private class Rig(
        val viewModel: OnboardingViewModel,
        val checker: FakePermissionChecker,
        val settings: InMemorySettingsStore,
    )

    private fun TestScope.rig(
        granted: Set<AppPermission> = emptySet(),
        paired: List<CarDevice> = emptyList(),
        saved: SavedStateHandle = SavedStateHandle(),
    ): Rig {
        val checker = FakePermissionChecker(granted)
        val settings = InMemorySettingsStore()
        val models = FakeModelRepository(SampleStarterStates, SampleDevice, scope = backgroundScope, stepDelayMillis = 1_000)
        val viewModel = OnboardingViewModel(
            models = models,
            settings = settings,
            permissions = permissionsRepository(checker, backgroundScope),
            bonded = FakeBondedDevices(paired),
            saved = saved,
            ioDispatcher = Dispatchers.Main,
        )
        backgroundScope.launch { viewModel.uiState.collect {} }
        runCurrent()
        return Rig(viewModel, checker, settings)
    }

    @Test
    fun `starts on the welcome step and walks forward and back`() = runTest {
        val rig = rig()
        assertEquals(OnboardingStep.Welcome, rig.viewModel.uiState.value.step)

        rig.viewModel.next()
        rig.viewModel.next()
        assertEquals(OnboardingStep.Microphone, rig.viewModel.uiState.value.step)

        rig.viewModel.back()
        assertEquals(OnboardingStep.Crew, rig.viewModel.uiState.value.step)
    }

    @Test
    fun `the step survives process death through the saved state`() = runTest {
        val saved = SavedStateHandle()
        rig(saved = saved).viewModel.apply { next(); next(); next() }

        val restored = rig(saved = saved)
        assertEquals(OnboardingStep.Notifications, restored.viewModel.uiState.value.step)
    }

    @Test
    fun `refresh picks up a permission granted in system settings`() = runTest {
        val rig = rig()
        assertFalse(rig.viewModel.uiState.value.permissions.isGranted(AppPermission.NotificationAccess))

        rig.checker.granted = setOf(AppPermission.NotificationAccess)
        rig.viewModel.refresh()
        runCurrent()

        assertTrue(rig.viewModel.uiState.value.permissions.isGranted(AppPermission.NotificationAccess))
    }

    @Test
    fun `download crew requests exactly the selected models`() = runTest {
        val rig = rig()
        rig.viewModel.setSmarterThinker(true)
        runCurrent()

        rig.viewModel.downloadCrew()
        runCurrent()

        val queued = rig.viewModel.uiState.value.crew.download
        assertTrue(queued is StarterDownload.InProgress)
        assertEquals(6, (queued as StarterDownload.InProgress).total)
        assertEquals(emptyList<String>(), rig.viewModel.uiState.value.crew.toRequest)
    }

    @Test
    fun `paired devices appear only once bluetooth is granted`() = runTest {
        val phone = CarDevice("AA:BB", "Mazda")
        val rig = rig(paired = listOf(phone))
        rig.viewModel.refresh()
        runCurrent()
        assertTrue(rig.viewModel.uiState.value.pairedDevices.isEmpty())

        rig.checker.granted = setOf(AppPermission.Bluetooth)
        rig.viewModel.refresh()
        runCurrent()
        assertEquals(listOf(phone), rig.viewModel.uiState.value.pairedDevices)
    }

    @Test
    fun `toggling a car saves it to settings and toggling again removes it`() = runTest {
        val car = CarDevice("AA:BB", "Mazda")
        val rig = rig()

        rig.viewModel.toggleCar(car)
        runCurrent()
        assertEquals(setOf(car), rig.settings.settings.value.carDevices)
        assertEquals(setOf(car), rig.viewModel.uiState.value.selectedCars)

        rig.viewModel.toggleCar(car)
        runCurrent()
        assertTrue(rig.settings.settings.value.carDevices.isEmpty())
    }

    @Test
    fun `finishing marks onboarding complete`() = runTest {
        val rig = rig()
        assertFalse(rig.settings.settings.value.onboardingComplete)

        rig.viewModel.finish()
        runCurrent()

        assertTrue(rig.settings.settings.value.onboardingComplete)
    }

    @Test
    fun `finishing returns to the first step for a later rerun`() = runTest {
        val rig = rig()
        rig.viewModel.next()
        rig.viewModel.next()
        rig.viewModel.finish()
        runCurrent()

        assertEquals(OnboardingStep.Welcome, rig.viewModel.uiState.value.step)
    }

    @Test
    fun `finished downloads read as done`() = runTest {
        val rig = rig()
        rig.viewModel.downloadCrew()
        runCurrent()
        testScheduler.advanceTimeBy(60_000)
        runCurrent()

        assertEquals(StarterDownload.Done, rig.viewModel.uiState.value.crew.download)
    }
}
