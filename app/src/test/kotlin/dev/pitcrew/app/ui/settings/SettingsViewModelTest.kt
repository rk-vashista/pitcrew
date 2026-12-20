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
import dev.pitcrew.core.wake.WakePhraseTester
import dev.pitcrew.core.wake.WakeTestResult
import kotlinx.coroutines.CompletableDeferred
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

    private class FakeWakeTester(var result: WakeTestResult = WakeTestResult.NoSpeech, val gate: CompletableDeferred<Unit>? = null) : WakePhraseTester {
        val asked = ArrayList<Pair<String, Float>>()
        override suspend fun test(phrase: String, sensitivity: Float): WakeTestResult {
            asked += phrase to sensitivity
            gate?.await()
            return result
        }
    }

    private fun TestScope.rig(
        granted: Set<AppPermission> = emptySet(),
        paired: List<CarDevice> = emptyList(),
        initial: PitcrewSettings = PitcrewSettings(),
        tester: WakePhraseTester = FakeWakeTester(),
    ): Rig {
        val store = InMemorySettingsStore(initial)
        val checker = FakePermissionChecker(granted)
        val viewModel = SettingsViewModel(store, permissionsRepository(checker, backgroundScope), FakeBondedDevices(paired), Dispatchers.Main, tester)
        backgroundScope.launch { viewModel.uiState.collect {} }
        runCurrent()
        return Rig(viewModel, store, checker)
    }

    private val Rig.settings get() = store.settings.value

    @Test
    fun `a valid wake phrase is saved tidied`() = runTest {
        val rig = rig()

        assertTrue(rig.viewModel.setWakePhrase("  ok   Crew "))
        runCurrent()

        assertEquals("ok Crew", rig.settings.wakePhrase)
    }

    @Test
    fun `an invalid wake phrase is ignored and the stored one stays valid`() = runTest {
        val rig = rig(initial = PitcrewSettings(wakePhrase = "Hey Copilot"))

        listOf("", "Pitcrew", "Hey Pitcrew 2", "one two three four five six", "Hey, Pitcrew").forEach {
            assertFalse(it, rig.viewModel.setWakePhrase(it))
        }
        runCurrent()

        assertEquals("Hey Copilot", rig.settings.wakePhrase)
    }

    @Test
    fun `test it listens with the draft and the stored sensitivity and shows what was heard`() = runTest {
        val tester = FakeWakeTester(WakeTestResult.Heard("Okay, crew.", matched = true, score = 0.9f))
        val rig = rig(initial = PitcrewSettings(wakeWordSensitivity = 0.7f), tester = tester)

        rig.viewModel.testWakePhrase("OK Crew")
        runCurrent()

        assertEquals(listOf("OK Crew" to 0.7f), tester.asked)
        assertEquals("a valid draft is saved before it is tested", "OK Crew", rig.settings.wakePhrase)
        val done = rig.viewModel.uiState.value.wakeTest as WakeTestUi.Done
        assertEquals("OK Crew", done.phrase)
        assertEquals(WakeTestResult.Heard("Okay, crew.", true, 0.9f), done.result)
    }

    @Test
    fun `test it uses the saved phrase when the draft is not valid`() = runTest {
        val tester = FakeWakeTester()
        val rig = rig(initial = PitcrewSettings(wakePhrase = "Hey Copilot"), tester = tester)

        rig.viewModel.testWakePhrase("Hey")
        runCurrent()

        assertEquals("Hey Copilot", tester.asked.single().first)
        assertEquals("Hey Copilot", rig.settings.wakePhrase)
    }

    @Test
    fun `while listening the state says so, and dismissing stops the test`() = runTest {
        val gate = CompletableDeferred<Unit>()
        val rig = rig(tester = FakeWakeTester(gate = gate))

        rig.viewModel.testWakePhrase("Hey Pitcrew")
        runCurrent()
        assertEquals(WakeTestUi.Listening, rig.viewModel.uiState.value.wakeTest)

        rig.viewModel.dismissWakeTest()
        runCurrent()
        assertEquals(WakeTestUi.Idle, rig.viewModel.uiState.value.wakeTest)
        gate.complete(Unit)
        runCurrent()
        assertEquals("a cancelled test does not report back", WakeTestUi.Idle, rig.viewModel.uiState.value.wakeTest)
    }

    @Test
    fun `a model that is not installed is reported, not thrown`() = runTest {
        val rig = rig(tester = FakeWakeTester(WakeTestResult.ModelMissing))

        rig.viewModel.testWakePhrase("Hey Pitcrew")
        runCurrent()

        assertEquals(WakeTestResult.ModelMissing, (rig.viewModel.uiState.value.wakeTest as WakeTestUi.Done).result)
    }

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

    @Test
    fun `another assistant's hotword is refused and the saved phrase is left alone`() = runTest {
        val rig = rig(initial = PitcrewSettings(wakePhrase = "Ok Google"))

        listOf("Ok Google", "okay google", "Hey Siri", "Hey Alexa", "hi bixby", "Hey Meta").forEach {
            assertFalse(it, rig.viewModel.setWakePhrase(it))
        }
        runCurrent()

        // Nothing was replaced, not even the reserved phrase that was already saved: the user decides.
        assertEquals("Ok Google", rig.settings.wakePhrase)
        assertTrue(rig.viewModel.setWakePhrase("Hey Pitcrew"))
        runCurrent()
        assertEquals("Hey Pitcrew", rig.settings.wakePhrase)
    }

    @Test
    fun `testing a reserved draft listens for the saved phrase instead and does not save the draft`() = runTest {
        val tester = FakeWakeTester(WakeTestResult.Heard("hey pit crew", matched = true, score = 0.9f))
        val rig = rig(initial = PitcrewSettings(wakePhrase = "Hey Pitcrew"), tester = tester)

        rig.viewModel.testWakePhrase("Hey Google")
        runCurrent()

        assertEquals("Hey Pitcrew", rig.settings.wakePhrase)
        assertEquals("Hey Pitcrew", tester.asked.single().first)
    }

    @Test
    fun `a car device's microphone is switched by address and leaves the others alone`() = runTest {
        val rig = rig(initial = PitcrewSettings(carDevices = setOf(mazda.copy(useMicrophone = true), buds)))

        rig.viewModel.setCarMicrophone("CC:DD", true)
        rig.viewModel.setCarMicrophone("AA:BB", false)
        runCurrent()

        assertEquals(mapOf("AA:BB" to false, "CC:DD" to true), rig.settings.carDevices.associate { it.address to it.useMicrophone })
        assertEquals(setOf("Mazda", "Buds"), rig.settings.carDevices.map { it.name }.toSet())
    }

    @Test
    fun `a car added from the paired list keeps the microphone choice it was found with`() = runTest {
        val rig = rig()
        rig.viewModel.addCar(CarDevice("EE:FF", "Grand I10 Sportz", useMicrophone = true))
        rig.viewModel.addCar(buds)
        runCurrent()

        assertEquals(true, rig.settings.carDevices.single { it.address == "EE:FF" }.useMicrophone)
        assertEquals(false, rig.settings.carDevices.single { it.address == "CC:DD" }.useMicrophone)
    }
}
