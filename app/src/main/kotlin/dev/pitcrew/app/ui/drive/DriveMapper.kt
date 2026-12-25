package dev.pitcrew.app.ui.drive

import dev.pitcrew.app.system.AppPermission
import dev.pitcrew.app.system.PermissionsState
import dev.pitcrew.core.ModelSlot
import dev.pitcrew.core.assistant.AssistantState
import dev.pitcrew.core.assistant.CrewMember
import dev.pitcrew.core.assistant.CrewStatus
import dev.pitcrew.core.assistant.LoadState
import dev.pitcrew.core.assistant.PendingAction
import dev.pitcrew.core.assistant.Turn
import dev.pitcrew.models.InstallState
import dev.pitcrew.models.ModelState

/** The longest text the Drive screen shows for a turn: three lines at 24 sp. */
internal const val MaxTurnCharacters = 120
private const val Ellipsis = "…"

/**
 * The part of [AssistantState] that changes the screen. It drops the microphone level, so the
 * screen state does not change 20 times a second while listening.
 */
sealed interface SessionPhase {
    data object Idle : SessionPhase
    data object Listening : SessionPhase
    data object Transcribing : SessionPhase
    data object Thinking : SessionPhase
    data object Speaking : SessionPhase
    data class Confirming(val confirmation: Confirmation) : SessionPhase
    data class Failed(val error: DriveError) : SessionPhase
}

fun AssistantState.toPhase(): SessionPhase = when (this) {
    AssistantState.Idle -> SessionPhase.Idle
    is AssistantState.Listening -> SessionPhase.Listening
    AssistantState.Transcribing -> SessionPhase.Transcribing
    AssistantState.Thinking -> SessionPhase.Thinking
    is AssistantState.Speaking -> SessionPhase.Speaking
    is AssistantState.AwaitingConfirmation -> SessionPhase.Confirming(action.toConfirmation())
    is AssistantState.Error -> SessionPhase.Failed(DriveError(message, recoverable))
}

private fun PendingAction.toConfirmation(): Confirmation = when (this) {
    is PendingAction.SendReply -> Confirmation(conversation = conversation, text = text)
}

/**
 * Chooses the orb and caption.
 *
 * @param active a driving session is running. Otherwise the orb is "off", unless the session reports an error:
 *   a start that failed leaves the session off, and the reason must show.
 * @param crewLoading some crew member is still being read into memory.
 * @param wakeWordEnabled whether "Hey Pitcrew" is how the user talks, which decides the idle caption.
 * @param starting a start was accepted and is not live yet: the orb works and the caption says so, unless an error came first.
 * @param callActive a phone call is in progress: Pitcrew is not listening, and the caption says that.
 */
fun voiceVisualOf(
    active: Boolean,
    phase: SessionPhase,
    crewLoading: Boolean,
    wakeWordEnabled: Boolean,
    starting: Boolean = false,
    callActive: Boolean = false,
): VoiceVisual = when {
    phase is SessionPhase.Failed -> VoiceVisual(OrbPhase.Error, Caption.Error)
    starting && !active -> VoiceVisual(OrbPhase.Working, Caption.Starting)
    !active -> VoiceVisual(OrbPhase.Off, Caption.NotDriving)
    callActive -> VoiceVisual(OrbPhase.Off, Caption.OnCall)
    crewLoading && phase == SessionPhase.Idle -> VoiceVisual(OrbPhase.Working, Caption.Loading)
    else -> when (phase) {
        SessionPhase.Idle -> VoiceVisual(OrbPhase.Ready, if (wakeWordEnabled) Caption.ReadyWakeWord else Caption.ReadyPushToTalk)
        SessionPhase.Listening -> VoiceVisual(OrbPhase.Listening, Caption.Listening)
        SessionPhase.Transcribing -> VoiceVisual(OrbPhase.Working, Caption.Transcribing)
        SessionPhase.Thinking -> VoiceVisual(OrbPhase.Working, Caption.Thinking)
        SessionPhase.Speaking -> VoiceVisual(OrbPhase.Speaking, Caption.Speaking)
        is SessionPhase.Confirming -> VoiceVisual(OrbPhase.Confirming, Caption.Confirming)
        is SessionPhase.Failed -> VoiceVisual(OrbPhase.Error, Caption.Error)
    }
}

/** The newest [count] turns, oldest first, each cut to [MaxTurnCharacters]. */
fun recentTurns(turns: List<Turn>, count: Int = 2): List<TurnLine> = turns.takeLast(count).map {
    TurnLine(
        id = it.id,
        role = it.role,
        text = it.text.truncated(),
        action = it.action?.let { action -> ActionLine(action.description, action.kind) },
    )
}

internal fun String.truncated(limit: Int = MaxTurnCharacters): String =
    if (length <= limit) this else take(limit - Ellipsis.length).trimEnd() + Ellipsis

/**
 * One chip per spoken slot (listener, thinker, voice). While driving, a member the session reports
 * as anything but missing shows the session's view; otherwise the chip shows the installed default
 * from the model catalogue, "ready" but not yet loaded.
 */
fun crewChips(active: Boolean, session: CrewStatus, catalogue: List<ModelState>): List<CrewChip> {
    // Commands never need the thinker, so having none is a choice, not a fault.
    fun missing(slot: ModelSlot) =
        CrewChip(slot, null, if (slot == ModelSlot.THINKER) ChipStatus.Optional else ChipStatus.Missing)

    fun chip(slot: ModelSlot, member: CrewMember): CrewChip {
        if (active && member.state != LoadState.MISSING) {
            val status = when (member.state) {
                LoadState.LOADING -> ChipStatus.Loading
                LoadState.LOADED -> ChipStatus.Loaded
                LoadState.FAILED -> ChipStatus.Failed
                LoadState.MISSING -> ChipStatus.Missing
            }
            return CrewChip(slot, member.name, status)
        }
        val installed = catalogue.firstOrNull { it.entry.slot == slot && it.isDefault && it.install is InstallState.Installed }
        return if (installed != null) CrewChip(slot, installed.entry.name, ChipStatus.Ready) else missing(slot)
    }
    return listOf(
        chip(ModelSlot.LISTENER, session.listener),
        chip(ModelSlot.THINKER, session.thinker),
        chip(ModelSlot.VOICE, session.voice),
    )
}

/**
 * How many of the crew members that are installed have finished loading, for the line under the Start button. Null when none is
 * installed (nothing to load). The chips must be the session's own view, which [crewChips] gives while a start is in progress.
 */
fun startProgressOf(chips: List<CrewChip>): StartProgress? {
    val installed = chips.filter { it.status != ChipStatus.Missing && it.status != ChipStatus.Optional }
    if (installed.isEmpty()) return null
    return StartProgress(ready = installed.count { it.status == ChipStatus.Loaded }, total = installed.size)
}

/**
 * The most important thing to fix before driving, or null. The microphone comes first, then the
 * listener and voice (the thinker is optional because rules handle common commands without it),
 * then notification access.
 */
fun driveWarning(permissions: PermissionsState, crew: List<CrewChip>): DriveWarning? = when {
    !permissions.isGranted(AppPermission.Microphone) -> DriveWarning.MicrophoneOff
    crew.any { it.slot != ModelSlot.THINKER && (it.status == ChipStatus.Missing || it.status == ChipStatus.Failed) } -> DriveWarning.CrewMissing
    !permissions.isGranted(AppPermission.NotificationAccess) -> DriveWarning.NotificationAccessOff
    else -> null
}

/**
 * The model name as a chip shows it: without a trailing parenthetical such as "(English)" or a parameter count
 * such as "270M" or "1B", which the Crew screen keeps, so the name fits on one line in a third of the screen.
 * A name that is nothing but those parts is returned unchanged, so it is never empty.
 */
fun chipDisplayName(name: String): String {
    val short = name
        .replace(Regex("""\s*\([^)]*\)\s*$"""), "")
        .replace(Regex("""\s+\d+(?:\.\d+)?[MB]$"""), "")
        .trim()
    return short.ifEmpty { name }
}
