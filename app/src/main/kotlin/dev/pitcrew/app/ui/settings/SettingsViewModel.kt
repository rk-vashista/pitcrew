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
import kotlinx.coroutines.CoroutineDispatcher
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
)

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
) : ViewModel() {
    private val refreshes = MutableStateFlow(0)

    private val paired = combine(permissions.state, refreshes) { granted, _ ->
        if (granted.isGranted(AppPermission.Bluetooth)) bonded.list() else emptyList()
    }.flowOn(ioDispatcher)

    val uiState: StateFlow<SettingsUiState> = combine(store.settings, permissions.state, paired) { settings, granted, devices ->
        SettingsUiState(
            settings = settings,
            permissions = granted,
            pairedCandidates = devices.filter { device -> settings.carDevices.none { it.address == device.address } },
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

    fun setWakeWordSensitivity(value: Float) =
        edit { it.copy(wakeWordSensitivity = value.coerceIn(PitcrewSettings.SensitivityRange)) }

    fun setAnnounceMessages(enabled: Boolean) = edit { it.copy(announceMessages = enabled) }

    fun setReadMessageBody(mode: MessageReadMode) = edit { it.copy(readMessageBody = mode) }

    fun setFollowUpSeconds(seconds: Int) = edit { it.copy(followUpSeconds = seconds.coerceIn(PitcrewSettings.FollowUpRange)) }

    fun setSpeechRate(rate: Float) = edit { it.copy(speechRate = rate.coerceIn(PitcrewSettings.SpeechRateRange)) }

    fun setPreferSystemVoice(enabled: Boolean) = edit { it.copy(preferSystemVoice = enabled) }

    fun setUseThinker(enabled: Boolean) = edit { it.copy(useThinker = enabled) }

    fun addCar(device: CarDevice) = edit { settings ->
        if (settings.carDevices.any { it.address == device.address }) settings else settings.copy(carDevices = settings.carDevices + device)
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
            initializer { SettingsViewModel(container.settingsStore, container.permissions, container.bondedDevices) }
        }
    }
}
