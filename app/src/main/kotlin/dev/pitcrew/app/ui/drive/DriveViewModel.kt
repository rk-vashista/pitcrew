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
import dev.pitcrew.core.log.PitcrewLog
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
        combine(controller.active, controller.starting, controller.callInProgress, ::DriveFlags),
        phase,
        session.transcript,
        session.crewStatus,
        combine(models.models, settings.settings.map { WakeInfo(it.wakeWordEnabled, it.wakePhrase, it.reservedPhraseNoticeSeen) }.distinctUntilChanged(), permissions.state, ::Triple),
    ) { flags, phase, transcript, crewStatus, (catalogue, wake, granted) ->
        val active = flags.active
        // While a start is in progress the chips show the session's own loading, not the catalogue's "ready".
        val starting = flags.starting && !active
        val chips = crewChips(active || starting, crewStatus, catalogue)
        val crewLoading = (active || starting) && listOf(crewStatus.listener, crewStatus.thinker, crewStatus.voice).any { it.state == LoadState.LOADING }
        val callActive = active && flags.callInProgress
        val confirming = (phase as? SessionPhase.Confirming)?.confirmation
        DriveUiState(
            active = active,
            starting = starting,
            startProgress = if (starting) startProgressOf(chips) else null,
            callActive = callActive,
            visual = voiceVisualOf(active, phase, crewLoading, wake.enabled, starting, callActive),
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

    /** The Start control was tapped. Returns true when the screen must now ask for the microphone: the start continues by itself once it is granted. */
    fun startTapped(permissionBlocked: Boolean): Boolean {
        if (controller.starting.value || controller.active.value) {
            PitcrewLog.i(PitcrewLog.UI, "start tapped (button): ignored, starting=${controller.starting.value} active=${controller.active.value}")
            return false
        }
        if (microphoneGranted()) {
            PitcrewLog.i(PitcrewLog.UI, "start tapped (button): starting")
            startAfterPermission = false
            controller.startDriving()
            return false
        }
        // A blocked permission opens App info instead of a dialog, so there is no answer to wait for.
        startAfterPermission = !permissionBlocked
        PitcrewLog.i(PitcrewLog.UI, "start tapped (button): the microphone is not allowed, asking (blocked=$permissionBlocked)")
        return true
    }

    // The tap that asked for the microphone. Only that tap continues into a start, and only if the dialog ended in "allow".
    private var startAfterPermission = false

    /** A system permission dialog closed, whatever the answer. */
    fun permissionDialogClosed() {
        permissions.refresh()
        if (!startAfterPermission) return
        startAfterPermission = false
        if (microphoneGranted()) {
            PitcrewLog.i(PitcrewLog.UI, "start continues: the microphone was allowed")
            controller.startDriving()
        } else {
            PitcrewLog.i(PitcrewLog.UI, "start dropped: the microphone was not allowed")
        }
    }

    fun stopDriving() = controller.stopDriving()

    /** The End call control. The session ends a call in progress only, and shows a failure on its own state. */
    fun endCall() {
        PitcrewLog.i(PitcrewLog.UI, "end call tapped")
        controller.endCall()
    }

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

/** What the controller says about the session, together. */
private data class DriveFlags(val active: Boolean, val starting: Boolean, val callInProgress: Boolean)

/** The parts of the settings the Drive screen reacts to. */
private data class WakeInfo(val enabled: Boolean, val phrase: String, val noticeSeen: Boolean)
