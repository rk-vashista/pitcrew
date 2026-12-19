package dev.pitcrew.app.ui.onboarding

import androidx.compose.runtime.Immutable
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import dev.pitcrew.app.di.AppContainer
import dev.pitcrew.app.system.AppPermission
import dev.pitcrew.app.system.BondedDevices
import dev.pitcrew.app.system.PermissionsRepository
import dev.pitcrew.app.system.PermissionsState
import dev.pitcrew.core.settings.CarDevice
import dev.pitcrew.core.settings.SettingsStore
import dev.pitcrew.models.ModelRepository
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
private const val KEY_STEP = "step"
private const val KEY_LISTENER = "listener"
private const val KEY_SMARTER = "smarter"

/** Everything the onboarding screens show. */
@Immutable
data class OnboardingUiState(
    val step: OnboardingStep = OnboardingStep.Welcome,
    val permissions: PermissionsState = PermissionsState.NoneGranted,
    val crew: StarterCrew = StarterCrew.Empty,
    /** Paired Bluetooth devices, empty until the Bluetooth permission is granted. */
    val pairedDevices: List<CarDevice> = emptyList(),
    val selectedCars: Set<CarDevice> = emptySet(),
)

/**
 * Walks the user through first-run setup. The current step and the crew choices live in
 * [SavedStateHandle], so they survive process death. Permission state is read from
 * [PermissionsRepository], which screens refresh whenever they resume.
 */
class OnboardingViewModel(
    private val models: ModelRepository,
    private val settings: SettingsStore,
    private val permissions: PermissionsRepository,
    private val bonded: BondedDevices,
    private val saved: SavedStateHandle,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.Default,
) : ViewModel() {
    private val refreshes = MutableStateFlow(0)

    private val step = saved.getStateFlow(KEY_STEP, OnboardingStep.Welcome.ordinal)
    private val selection = combine(
        saved.getStateFlow(KEY_LISTENER, StarterIds.MOONSHINE),
        saved.getStateFlow(KEY_SMARTER, false),
    ) { listener, smarter -> StarterSelection(listener, smarter) }

    // Paired devices are readable only with the Bluetooth permission, and change while the user is away pairing.
    private val pairedDevices = combine(permissions.state, refreshes) { granted, _ ->
        if (granted.isGranted(AppPermission.Bluetooth)) bonded.list() else emptyList()
    }.flowOn(ioDispatcher)

    val uiState: StateFlow<OnboardingUiState> = combine(
        step,
        permissions.state,
        combine(models.models, selection, ::buildStarterCrew),
        pairedDevices,
        settings.settings,
    ) { stepOrdinal, granted, crew, paired, current ->
        OnboardingUiState(
            step = OnboardingStep.fromOrdinal(stepOrdinal),
            permissions = granted,
            crew = crew,
            pairedDevices = paired,
            selectedCars = current.carDevices,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), OnboardingUiState())

    /** Re-reads permissions and paired devices. Call on resume: the user may have changed them in system settings. */
    fun refresh() {
        permissions.refresh()
        refreshes.update { it + 1 }
    }

    fun next() = goTo(OnboardingStep.fromOrdinal(saved.get<Int>(KEY_STEP) ?: 0).next())

    fun back() = goTo(OnboardingStep.fromOrdinal(saved.get<Int>(KEY_STEP) ?: 0).previous())

    private fun goTo(target: OnboardingStep) {
        saved[KEY_STEP] = target.ordinal
        refresh()
    }

    fun selectListener(id: String) {
        saved[KEY_LISTENER] = id
    }

    fun setSmarterThinker(enabled: Boolean) {
        saved[KEY_SMARTER] = enabled
    }

    /** Requests every model of the starter set that is not installed or already running. */
    fun downloadCrew() {
        val ids = uiState.value.crew.toRequest
        viewModelScope.launch { ids.forEach { models.download(it) } }
    }

    fun toggleCar(device: CarDevice) {
        viewModelScope.launch {
            settings.update { current ->
                val cars = current.carDevices
                current.copy(carDevices = if (cars.any { it.address == device.address }) cars.filterNot { it.address == device.address }.toSet() else cars + device)
            }
        }
    }

    fun finish() {
        // Back to the first step, so "Run setup again" from Settings starts at the beginning.
        saved[KEY_STEP] = OnboardingStep.Welcome.ordinal
        viewModelScope.launch { settings.update { it.copy(onboardingComplete = true) } }
    }

    companion object {
        fun factory(container: AppContainer) = viewModelFactory {
            initializer {
                OnboardingViewModel(
                    models = container.modelRepository,
                    settings = container.settingsStore,
                    permissions = container.permissions,
                    bonded = container.bondedDevices,
                    saved = createSavedStateHandle(),
                )
            }
        }
    }
}
