package dev.pitcrew.app.ui.settings

import dev.pitcrew.app.system.AppPermission
import dev.pitcrew.app.testing.FakeBondedDevices
import dev.pitcrew.app.testing.FakePermissionChecker
import dev.pitcrew.app.testing.InMemorySettingsStore
import dev.pitcrew.app.testing.permissionsRepository
import dev.pitcrew.app.ui.models.MainDispatcherRule
import dev.pitcrew.core.settings.CarDevice
import dev.pitcrew.core.settings.MessageReadMode
import dev.pitcrew.core.settings.PitcrewSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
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
class SettingsViewModelTest {
    @get:Rule
    val mainDispatcher = MainDispatcherRule()

    private val mazda = CarDevice("AA:BB", "Mazda")
    private val buds = CarDevice("CC:DD", "Buds")

    private class Rig(val viewModel: SettingsViewModel, val store: InMemorySettingsStore, val checker: FakePermissionChecker)

    private fun TestScope.rig(granted: Set<AppPermission> = emptySet(), paired: List<CarDevice> = emptyList(), initial: PitcrewSettings = PitcrewSettings()): Rig {
        val store = InMemorySettingsStore(initial)
        val checker = FakePermissionChecker(granted)
        val viewModel = SettingsViewModel(store, permissionsRepository(checker, backgroundScope), FakeBondedDevices(paired), Dispatchers.Main)
        backgroundScope.launch { viewModel.uiState.collect {} }
        runCurrent()
        return Rig(viewModel, store, checker)
    }

    private val Rig.settings get() = store.settings.value

    @Test
    fun `shows the stored settings`() = runTest {
        val rig = rig(initial = PitcrewSettings(speechRate = 1.2f))
        assertEquals(1.2f, rig.viewModel.uiState.value.settings.speechRate)
    }

    @Test
    fun `each switch changes only its own field`() = runTest {
        val rig = rig()
        val before = rig.settings

        rig.viewModel.setWakeWordEnabled(false)
        rig.viewModel.setAnnounceMessages(false)
        rig.viewModel.setPreferSystemVoice(true)
        rig.viewModel.setUseThinker(false)
        rig.viewModel.setPromptOnCarConnect(false)
        rig.viewModel.setStopOnCarDisconnect(false)
        runCurrent()

        assertEquals(
            before.copy(
                wakeWordEnabled = false, announceMessages = false, preferSystemVoice = true, useThinker = false,
                promptOnCarConnect = false, stopOnCarDisconnect = false,
            ),
            rig.settings,
        )
    }

    @Test
    fun `read mode, follow-up and speech rate are stored`() = runTest {
        val rig = rig()
        rig.viewModel.setReadMessageBody(MessageReadMode.ASK_FIRST)
        rig.viewModel.setFollowUpSeconds(10)
        rig.viewModel.setSpeechRate(1.25f)
        rig.viewModel.setWakeWordSensitivity(0.8f)
        runCurrent()

        assertEquals(MessageReadMode.ASK_FIRST, rig.settings.readMessageBody)
        assertEquals(10, rig.settings.followUpSeconds)
        assertEquals(1.25f, rig.settings.speechRate)
        assertEquals(0.8f, rig.settings.wakeWordSensitivity)
    }

    @Test
    fun `out-of-range values are clamped, not rejected`() = runTest {
        val rig = rig()
        rig.viewModel.setFollowUpSeconds(99)
        rig.viewModel.setSpeechRate(3f)
        rig.viewModel.setWakeWordSensitivity(-1f)
        runCurrent()

        assertEquals(30, rig.settings.followUpSeconds)
        assertEquals(1.5f, rig.settings.speechRate)
        assertEquals(0f, rig.settings.wakeWordSensitivity)
    }

    @Test
    fun `cars are added once and removed by address`() = runTest {
        val rig = rig()
        rig.viewModel.addCar(mazda)
        rig.viewModel.addCar(mazda.copy(name = "Renamed"))
        rig.viewModel.addCar(buds)
        runCurrent()
        assertEquals(setOf(mazda, buds), rig.settings.carDevices)

        rig.viewModel.removeCar("AA:BB")
        runCurrent()
        assertEquals(setOf(buds), rig.settings.carDevices)
    }

    @Test
    fun `candidates are paired devices that are not already cars, and need bluetooth`() = runTest {
        val rig = rig(paired = listOf(mazda, buds), initial = PitcrewSettings(carDevices = setOf(mazda)))
        assertTrue(rig.viewModel.uiState.value.pairedCandidates.isEmpty())

        rig.checker.granted = setOf(AppPermission.Bluetooth)
        rig.viewModel.refresh()
        runCurrent()

        assertEquals(listOf(buds), rig.viewModel.uiState.value.pairedCandidates)
    }

    @Test
    fun `permissions follow refresh`() = runTest {
        val rig = rig()
        assertFalse(rig.viewModel.uiState.value.permissions.isGranted(AppPermission.Microphone))

        rig.checker.granted = setOf(AppPermission.Microphone)
        rig.viewModel.refresh()
        runCurrent()

        assertTrue(rig.viewModel.uiState.value.permissions.isGranted(AppPermission.Microphone))
    }

    @Test
    fun `reset onboarding keeps everything else`() = runTest {
        val rig = rig(initial = PitcrewSettings(onboardingComplete = true, speechRate = 1.3f, carDevices = setOf(mazda)))
        rig.viewModel.resetOnboarding()
        runCurrent()

        assertFalse(rig.settings.onboardingComplete)
        assertEquals(1.3f, rig.settings.speechRate)
        assertEquals(setOf(mazda), rig.settings.carDevices)
    }
}
