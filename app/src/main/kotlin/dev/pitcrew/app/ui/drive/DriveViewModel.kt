package dev.pitcrew.app.ui.drive

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import dev.pitcrew.app.di.AppContainer
import dev.pitcrew.app.system.AppPermission
import dev.pitcrew.app.system.PermissionsRepository
import dev.pitcrew.core.assistant.AssistantState
import dev.pitcrew.core.assistant.DrivingController
import dev.pitcrew.core.assistant.LoadState
import dev.pitcrew.core.settings.SettingsStore
import dev.pitcrew.core.wake.WakePhrase
import dev.pitcrew.models.ModelRepository
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

private const val STOP_TIMEOUT_MILLIS = 5_000L

/**
 * Presents the driving session on the Drive screen and forwards the user's taps to it. The
 * microphone level is a separate flow ([micLevel]) so the screen state itself stays calm.
 */
class DriveViewModel(
    private val controller: DrivingController,
    models: ModelRepository,
    private val settings: SettingsStore,
    private val permissions: PermissionsRepository,
    /** Whether music is playing right now, so the Music quick action can say "pause" or "play". */
    private val isMediaPlaying: suspend () -> Boolean = { false },
) : ViewModel() {
    private val session = controller.session

    private val phase = session.state.map(AssistantState::toPhase).distinctUntilChanged()

    val uiState: StateFlow<DriveUiState> = combine(
        controller.active,
        phase,
        session.transcript,
        session.crewStatus,
        combine(models.models, settings.settings.map { WakeInfo(it.wakeWordEnabled, it.wakePhrase, it.reservedPhraseNoticeSeen) }.distinctUntilChanged(), permissions.state, ::Triple),
    ) { active, phase, transcript, crewStatus, (catalogue, wake, granted) ->
        val chips = crewChips(active, crewStatus, catalogue)
        val crewLoading = active && listOf(crewStatus.listener, crewStatus.thinker, crewStatus.voice).any { it.state == LoadState.LOADING }
        val confirming = (phase as? SessionPhase.Confirming)?.confirmation
        DriveUiState(
            active = active,
            visual = voiceVisualOf(active, phase, crewLoading, wake.enabled),
            turns = if (active) recentTurns(transcript) else emptyList(),
            confirmation = confirming.takeIf { active },
            // Shown even when not driving: a start that failed leaves the session off, and the reason is the point.
            error = (phase as? SessionPhase.Failed)?.error,
            crew = chips,
            warning = driveWarning(granted, chips),
            wakePhrase = wake.phrase,
            reservedPhrase = wake.phrase.takeIf { !wake.noticeSeen && WakePhrase.reservedBy(it) != null },
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), DriveUiState())

    /** Microphone level while listening, 0 otherwise. Updates about 20 times a second; read it only when drawing. */
    val micLevel: StateFlow<Float> = session.state
        .map { (it as? AssistantState.Listening)?.level ?: 0f }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), 0f)

    /** Hides the "your wake phrase is another assistant's" banner for good. The phrase itself is left as it is. */
    fun dismissReservedNotice() {
        viewModelScope.launch { settings.update { it.copy(reservedPhraseNoticeSeen = true) } }
    }

    fun refreshPermissions() = permissions.refresh()

    /** Reads the microphone permission right now, bypassing the cached state that updates a moment later. */
    fun microphoneGranted(): Boolean = permissions.isGrantedNow(AppPermission.Microphone)

    fun startDriving() = controller.startDriving()

    fun stopDriving() = controller.stopDriving()

    fun pushToTalkDown() = session.pushToTalkDown()

    fun pushToTalkUp() = session.pushToTalkUp()

    fun confirm(accepted: Boolean) = session.confirm(accepted)

    /** Leaves an error state and returns to listening for the next request. */
    fun dismissError() = session.cancel()

    /** Sends the action's phrase. Music asks the phone whether something is playing first, so it never says an ambiguous "play pause". */
    fun quickAction(action: QuickAction) {
        viewModelScope.launch {
            val playing = action == QuickAction.Music && runCatching { isMediaPlaying() }.getOrDefault(false)
            session.submitText(action.utterance(playing))
        }
    }

    companion object {
        fun factory(container: AppContainer) = viewModelFactory {
            initializer {
                DriveViewModel(container.drivingController, container.modelRepository, container.settingsStore, container.permissions, container.mediaPlaying)
            }
        }
    }
}

/** The parts of the settings the Drive screen reacts to. */
private data class WakeInfo(val enabled: Boolean, val phrase: String, val noticeSeen: Boolean)
