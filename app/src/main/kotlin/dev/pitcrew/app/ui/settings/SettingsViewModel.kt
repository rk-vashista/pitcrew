package dev.pitcrew.app.ui.settings

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import dev.pitcrew.app.di.AppContainer
import dev.pitcrew.app.system.AppPermission
import dev.pitcrew.app.system.BondedDevices
import dev.pitcrew.app.system.PermissionsRepository
import dev.pitcrew.app.system.PermissionsState
import dev.pitcrew.core.settings.CarDevice
import dev.pitcrew.core.settings.MessageReadMode
import dev.pitcrew.core.settings.PitcrewSettings
import dev.pitcrew.core.settings.SettingsStore
import dev.pitcrew.core.wake.WakePhrase
import dev.pitcrew.core.wake.WakePhraseTester
import dev.pitcrew.core.wake.WakeTestResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Job
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

private const val STOP_TIMEOUT_MILLIS = 5_000L

@Immutable
data class SettingsUiState(
    val settings: PitcrewSettings = PitcrewSettings(),
    val permissions: PermissionsState = PermissionsState.NoneGranted,
    /** Paired devices not yet chosen as the car, for the "add a car" list. Empty without the Bluetooth permission. */
    val pairedCandidates: List<CarDevice> = emptyList(),
    /** What "Test it" for the wake phrase is doing, or found out last. */
    val wakeTest: WakeTestUi = WakeTestUi.Idle,
)

/** The state of the wake phrase test. */
sealed interface WakeTestUi {
    data object Idle : WakeTestUi

    /** The microphone is open for up to four seconds. */
    data object Listening : WakeTestUi

    /** The test finished. [phrase] is what was tested. */
    data class Done(val phrase: String, val result: WakeTestResult) : WakeTestUi
}

/**
 * Edits every [PitcrewSettings] field through the [SettingsStore] and shows the permission checklist. Each
 * function changes one field, so two quick edits cannot overwrite each other, and out-of-range numbers
 * are clamped instead of rejected.
 */
class SettingsViewModel(
    private val store: SettingsStore,
    private val permissions: PermissionsRepository,
    bonded: BondedDevices,
    ioDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val wakeTester: WakePhraseTester = UnavailableWakeTester,
) : ViewModel() {
    private val refreshes = MutableStateFlow(0)
    private val wakeTest = MutableStateFlow<WakeTestUi>(WakeTestUi.Idle)
    private var testJob: Job? = null

    private val paired = combine(permissions.state, refreshes) { granted, _ ->
        if (granted.isGranted(AppPermission.Bluetooth)) bonded.list() else emptyList()
    }.flowOn(ioDispatcher)

    val uiState: StateFlow<SettingsUiState> = combine(store.settings, permissions.state, paired, wakeTest) { settings, granted, devices, test ->
        SettingsUiState(
            settings = settings,
            permissions = granted,
            pairedCandidates = devices.filter { device -> settings.carDevices.none { it.address == device.address } },
            wakeTest = test,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), SettingsUiState())

    /** Reads permissions and paired devices again. Call on resume. */
    fun refresh() {
        permissions.refresh()
        refreshes.update { it + 1 }
    }

    private fun edit(transform: (PitcrewSettings) -> PitcrewSettings) {
        viewModelScope.launch { store.update(transform) }
    }

    fun setWakeWordEnabled(enabled: Boolean) = edit { it.copy(wakeWordEnabled = enabled) }

    /**
     * Saves [text] as the wake phrase if it is valid (2 to 5 words of letters) and does nothing otherwise, so the
     * text field can hold a half-typed draft without the stored settings ever being invalid. Returns whether it was saved.
     */
    fun setWakePhrase(text: String): Boolean {
        val phrase = WakePhrase.normalize(text)
        // Another assistant's hotword is refused here, and only here: a phrase saved earlier is explained, never replaced.
        if (WakePhrase.choiceProblem(phrase) != null) return false
        edit { it.copy(wakePhrase = phrase) }
        return true
    }

    /**
     * Listens once for up to four seconds and reports what was heard and whether it matches [draft], or the saved
     * phrase when the draft is not valid. A valid draft is saved first, so what is tested is what will be used.
     * The caller makes sure the microphone is allowed.
     */
    fun testWakePhrase(draft: String) {
        setWakePhrase(draft)
        val phrase = WakePhrase.normalize(draft).takeIf { WakePhrase.choiceProblem(it) == null } ?: uiState.value.settings.wakePhrase
        testJob?.cancel()
        testJob = viewModelScope.launch {
            wakeTest.value = WakeTestUi.Listening
            val result = try {
                wakeTester.test(phrase, store.settings.value.wakeWordSensitivity)
            } catch (e: CancellationException) {
                wakeTest.value = WakeTestUi.Idle
                throw e
            } catch (e: Exception) {
                WakeTestResult.Failed("The test could not run.")
            }
            wakeTest.value = WakeTestUi.Done(phrase, result)
        }
    }

    /** Hides the result of the wake phrase test and stops a test that is still listening. */
    fun dismissWakeTest() {
        testJob?.cancel()
        wakeTest.value = WakeTestUi.Idle
    }

    fun setWakeWordSensitivity(value: Float) =
        edit { it.copy(wakeWordSensitivity = value.coerceIn(PitcrewSettings.SensitivityRange)) }

    fun setAnnounceMessages(enabled: Boolean) = edit { it.copy(announceMessages = enabled) }

    fun setReadMessageBody(mode: MessageReadMode) = edit { it.copy(readMessageBody = mode) }

    fun setFollowUpSeconds(seconds: Int) = edit { it.copy(followUpSeconds = seconds.coerceIn(PitcrewSettings.FollowUpRange)) }

    fun setSpeechRate(rate: Float) = edit { it.copy(speechRate = rate.coerceIn(PitcrewSettings.SpeechRateRange)) }

    fun setPreferSystemVoice(enabled: Boolean) = edit { it.copy(preferSystemVoice = enabled) }

    fun setUseThinker(enabled: Boolean) = edit { it.copy(useThinker = enabled) }

    /** Saves [device] as a car, with its microphone on or off as the caller found it (on for a real car kit). */
    fun addCar(device: CarDevice) = edit { settings ->
        if (settings.carDevices.any { it.address == device.address }) settings else settings.copy(carDevices = settings.carDevices + device)
    }

    /** Turns the use of one car device's microphone for commands on or off. Devices are matched by address. */
    fun setCarMicrophone(address: String, enabled: Boolean) = edit { settings ->
        settings.copy(
            carDevices = settings.carDevices.mapTo(mutableSetOf()) { if (it.address == address) it.copy(useMicrophone = enabled) else it },
        )
    }

    fun removeCar(address: String) = edit { settings ->
        settings.copy(carDevices = settings.carDevices.filterNot { it.address == address }.toSet())
    }

    fun setPromptOnCarConnect(enabled: Boolean) = edit { it.copy(promptOnCarConnect = enabled) }

    fun setStopOnCarDisconnect(enabled: Boolean) = edit { it.copy(stopOnCarDisconnect = enabled) }

    /** Shows first-run setup again. Nothing else is reset: models, car devices and preferences stay. */
    fun resetOnboarding() = edit { it.copy(onboardingComplete = false) }

    companion object {
        fun factory(container: AppContainer) = viewModelFactory {
            initializer {
                SettingsViewModel(container.settingsStore, container.permissions, container.bondedDevices, wakeTester = container.wakeTester)
            }
        }
    }
}

/** Used when no tester is wired, for example in previews: the test reports that it cannot run. */
private object UnavailableWakeTester : WakePhraseTester {
    override suspend fun test(phrase: String, sensitivity: Float): WakeTestResult = WakeTestResult.Failed("The test is not available here.")
}
