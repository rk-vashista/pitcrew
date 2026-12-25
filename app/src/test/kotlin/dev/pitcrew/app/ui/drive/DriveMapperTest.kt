package dev.pitcrew.app.ui.drive

import dev.pitcrew.app.data.SampleStarterStates
import dev.pitcrew.app.system.AppPermission
import dev.pitcrew.app.system.PermissionsState
import dev.pitcrew.core.ModelSlot
import dev.pitcrew.core.assistant.ActionKind
import dev.pitcrew.core.assistant.ActionSummary
import dev.pitcrew.core.assistant.AssistantState
import dev.pitcrew.core.assistant.CrewMember
import dev.pitcrew.core.assistant.CrewStatus
import dev.pitcrew.core.assistant.LoadState
import dev.pitcrew.core.assistant.PendingAction
import dev.pitcrew.core.assistant.Turn
import dev.pitcrew.core.assistant.TurnRole
import dev.pitcrew.models.InstallState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DriveMapperTest {
    private val idle = SessionPhase.Idle

    @Test
    fun `not driving is always the off orb`() {
        assertEquals(VoiceVisual(OrbPhase.Off, Caption.NotDriving), voiceVisualOf(false, SessionPhase.Listening, false, true))
    }

    @Test
    fun `a start in progress shows Starting, and an error still outranks it`() {
        assertEquals(VoiceVisual(OrbPhase.Working, Caption.Starting), voiceVisualOf(false, idle, crewLoading = true, wakeWordEnabled = true, starting = true))
        assertEquals(VoiceVisual(OrbPhase.Error, Caption.Error), voiceVisualOf(false, SessionPhase.Failed(DriveError("No", true)), false, true, starting = true))
        // Once live, starting no longer matters.
        assertEquals(VoiceVisual(OrbPhase.Ready, Caption.ReadyWakeWord), voiceVisualOf(true, idle, false, true, starting = true))
    }

    @Test
    fun `during a call the orb is off and says so, but a failed End call is shown first`() {
        assertEquals(VoiceVisual(OrbPhase.Off, Caption.OnCall), voiceVisualOf(true, idle, false, true, callActive = true))
        assertEquals(VoiceVisual(OrbPhase.Off, Caption.OnCall), voiceVisualOf(true, SessionPhase.Listening, false, true, callActive = true))
        assertEquals(VoiceVisual(OrbPhase.Error, Caption.Error), voiceVisualOf(true, SessionPhase.Failed(DriveError("No", true)), false, true, callActive = true))
        assertEquals(VoiceVisual(OrbPhase.Off, Caption.NotDriving), voiceVisualOf(false, idle, false, true, callActive = true))
    }

    @Test
    fun `start progress counts the installed crew that has loaded`() {
        fun chip(slot: dev.pitcrew.core.ModelSlot, status: ChipStatus) = CrewChip(slot, "x", status)
        val chips = listOf(
            chip(dev.pitcrew.core.ModelSlot.LISTENER, ChipStatus.Loaded),
            chip(dev.pitcrew.core.ModelSlot.THINKER, ChipStatus.Loading),
            CrewChip(dev.pitcrew.core.ModelSlot.VOICE, null, ChipStatus.Missing),
        )
        assertEquals(StartProgress(1, 2), startProgressOf(chips))
        // No thinker installed is nothing to wait for.
        assertEquals(StartProgress(1, 1), startProgressOf(listOf(chips[0], chips[1].copy(status = ChipStatus.Optional))))
        assertEquals(null, startProgressOf(chips.map { it.copy(status = ChipStatus.Missing) }))
    }

    @Test
    fun `a failed start shows as an error even when not driving`() {
        assertEquals(VoiceVisual(OrbPhase.Error, Caption.Error), voiceVisualOf(false, SessionPhase.Failed(DriveError("No mic", false)), false, true))
    }

    @Test
    fun `each session phase has its own orb and caption`() {
        fun visual(phase: SessionPhase) = voiceVisualOf(true, phase, crewLoading = false, wakeWordEnabled = true)
        assertEquals(VoiceVisual(OrbPhase.Ready, Caption.ReadyWakeWord), visual(idle))
        assertEquals(VoiceVisual(OrbPhase.Listening, Caption.Listening), visual(SessionPhase.Listening))
        assertEquals(VoiceVisual(OrbPhase.Working, Caption.Transcribing), visual(SessionPhase.Transcribing))
        assertEquals(VoiceVisual(OrbPhase.Working, Caption.Thinking), visual(SessionPhase.Thinking))
        assertEquals(VoiceVisual(OrbPhase.Speaking, Caption.Speaking), visual(SessionPhase.Speaking))
        assertEquals(VoiceVisual(OrbPhase.Confirming, Caption.Confirming), visual(SessionPhase.Confirming(Confirmation("Rahul", "hi"))))
        assertEquals(VoiceVisual(OrbPhase.Error, Caption.Error), visual(SessionPhase.Failed(DriveError("No", true))))
    }

    @Test
    fun `idle caption follows the wake word setting`() {
        assertEquals(Caption.ReadyPushToTalk, voiceVisualOf(true, idle, false, wakeWordEnabled = false).caption)
    }

    @Test
    fun `loading the crew while idle shows the waking state`() {
        assertEquals(VoiceVisual(OrbPhase.Working, Caption.Loading), voiceVisualOf(true, idle, crewLoading = true, wakeWordEnabled = true))
        // A turn in progress still wins over loading.
        assertEquals(Caption.Listening, voiceVisualOf(true, SessionPhase.Listening, crewLoading = true, wakeWordEnabled = true).caption)
    }

    @Test
    fun `the microphone level never reaches the phase`() {
        assertEquals(AssistantState.Listening(0.1f).toPhase(), AssistantState.Listening(0.9f).toPhase())
    }

    @Test
    fun `a pending reply becomes a confirmation with the exact text`() {
        val state = AssistantState.AwaitingConfirmation("Send?", PendingAction.SendReply("k", "app", "Rahul", "On my way"))
        assertEquals(SessionPhase.Confirming(Confirmation("Rahul", "On my way")), state.toPhase())
    }

    @Test
    fun `an error keeps its message and whether it can be retried`() {
        assertEquals(SessionPhase.Failed(DriveError("Mic busy", true)), AssistantState.Error("Mic busy", true).toPhase())
    }

    @Test
    fun `only the newest two turns show, cut to 120 characters`() {
        val long = "x".repeat(300)
        val turns = listOf(
            Turn(1, TurnRole.USER, "one", 0),
            Turn(2, TurnRole.ASSISTANT, long, 0, ActionSummary("Replied to Rahul", ActionKind.REPLIED)),
            Turn(3, TurnRole.USER, "three", 0),
        )
        val lines = recentTurns(turns)

        assertEquals(listOf(2L, 3L), lines.map { it.id })
        assertEquals(MaxTurnCharacters, lines[0].text.length)
        assertTrue(lines[0].text.endsWith("…"))
        assertEquals("Replied to Rahul", lines[0].action?.description)
        assertNull(lines[1].action)
    }

    @Test
    fun `short text is left alone`() {
        assertEquals("hello", "hello".truncated())
    }

    private val catalogue = SampleStarterStates.map {
        if (it.entry.id in setOf("moonshine-base-en", "piper-en-us-amy-medium")) {
            it.copy(install = InstallState.Installed(1), isDefault = true)
        } else {
            it
        }
    }

    @Test
    fun `chips show installed defaults as ready when not driving`() {
        val chips = crewChips(active = false, session = CrewStatus.Empty, catalogue = catalogue)

        assertEquals(CrewChip(ModelSlot.LISTENER, "Moonshine base (English)", ChipStatus.Ready), chips[0])
        assertEquals(CrewChip(ModelSlot.THINKER, null, ChipStatus.Optional), chips[1])
        assertEquals(ChipStatus.Ready, chips[2].status)
    }

    @Test
    fun `chips follow the session while driving`() {
        val session = CrewStatus(
            listener = CrewMember("Moonshine tiny", LoadState.LOADED),
            thinker = CrewMember("FunctionGemma", LoadState.LOADING),
            voice = CrewMember("Piper", LoadState.FAILED, "oom"),
        )
        val chips = crewChips(active = true, session = session, catalogue = catalogue)

        assertEquals(listOf(ChipStatus.Loaded, ChipStatus.Loading, ChipStatus.Failed), chips.map { it.status })
        assertEquals("Moonshine tiny", chips[0].name)
    }

    private fun chips(vararg status: ChipStatus) =
        listOf(ModelSlot.LISTENER, ModelSlot.THINKER, ModelSlot.VOICE).zip(status).map { (slot, s) -> CrewChip(slot, "m", s) }

    private val allGranted = PermissionsState(AppPermission.entries.toSet())

    @Test
    fun `warnings come in priority order`() {
        val ok = chips(ChipStatus.Ready, ChipStatus.Ready, ChipStatus.Ready)
        assertNull(driveWarning(allGranted, ok))
        assertEquals(DriveWarning.MicrophoneOff, driveWarning(PermissionsState.NoneGranted, chips(ChipStatus.Missing, ChipStatus.Missing, ChipStatus.Missing)))
        assertEquals(DriveWarning.CrewMissing, driveWarning(allGranted, chips(ChipStatus.Missing, ChipStatus.Ready, ChipStatus.Ready)))
        assertEquals(
            DriveWarning.NotificationAccessOff,
            driveWarning(PermissionsState(allGranted.granted - AppPermission.NotificationAccess), ok),
        )
    }

    @Test
    fun `a missing thinker alone is not a warning`() {
        assertNull(driveWarning(allGranted, chips(ChipStatus.Loaded, ChipStatus.Optional, ChipStatus.Loaded)))
    }

    @Test
    fun `a chip drops a trailing parenthetical and parameter count and keeps the rest`() {
        assertEquals("Moonshine tiny", chipDisplayName("Moonshine tiny (English)"))
        assertEquals("Piper Amy", chipDisplayName("Piper Amy (US English)"))
        assertEquals("FunctionGemma", chipDisplayName("FunctionGemma 270M"))
        assertEquals("Gemma 3", chipDisplayName("Gemma 3 1B"))
        assertEquals("Qwen2.5", chipDisplayName("Qwen2.5 1.5B"))
        assertEquals("Llama 3.2", chipDisplayName("Llama 3.2 1B (multilingual)"))
        assertEquals("Whisper tiny", chipDisplayName("Whisper tiny (English)"))
        assertEquals("1B", chipDisplayName("1B"))
        assertEquals("Install", chipDisplayName("Install"))
        assertEquals("(English)", chipDisplayName("(English)"))
    }
}
