package dev.pitcrew.app.ui.drive

import dev.pitcrew.app.data.FakeModelRepository
import dev.pitcrew.app.data.SampleDevice
import dev.pitcrew.app.data.SampleStarterStates
import dev.pitcrew.app.system.AppPermission
import dev.pitcrew.app.testing.FakePermissionChecker
import dev.pitcrew.app.testing.InMemorySettingsStore
import dev.pitcrew.app.testing.permissionsRepository
import dev.pitcrew.app.ui.models.MainDispatcherRule
import dev.pitcrew.core.assistant.AssistantSession
import dev.pitcrew.core.assistant.AssistantState
import dev.pitcrew.core.assistant.CrewMember
import dev.pitcrew.core.assistant.CrewStatus
import dev.pitcrew.core.assistant.LoadState
import dev.pitcrew.core.assistant.DrivingController
import dev.pitcrew.core.assistant.PendingAction
import dev.pitcrew.core.assistant.Turn
import dev.pitcrew.core.settings.PitcrewSettings
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

private class RecordingSession : AssistantSession {
    val calls = mutableListOf<String>()
    override val state = MutableStateFlow<AssistantState>(AssistantState.Idle)
    override val transcript = MutableStateFlow<List<Turn>>(emptyList())
    override val crewStatus = MutableStateFlow(CrewStatus.Empty)
    override suspend fun start() = Unit
    override fun stop() { calls += "stop" }
    override fun pushToTalkDown() { calls += "down" }
    override fun pushToTalkUp() { calls += "up" }
    override fun cancel() { calls += "cancel" }
    override fun confirm(accepted: Boolean) { calls += "confirm:$accepted" }
    override fun submitText(text: String) { calls += "text:$text" }
}

private class RecordingController(override val session: RecordingSession) : DrivingController {
    val activeState = MutableStateFlow(false)
    override val active: StateFlow<Boolean> = activeState
    val startingState = MutableStateFlow(false)
    override val starting: StateFlow<Boolean> = startingState
    val callState = MutableStateFlow(false)
    override val callInProgress: StateFlow<Boolean> = callState
    var startRequests = 0
    var endCalls = 0

    /** When true a start only begins: [starting] is set and the session goes live later, as the real one does after loading. */
    var slowStart = false

    override fun startDriving() {
        startRequests++
        if (slowStart) startingState.value = true else activeState.value = true
    }

    fun finishStart() {
        startingState.value = false
        activeState.value = true
    }

    override fun stopDriving() { activeState.value = false; startingState.value = false }
    override fun endCall() { endCalls++ }
}

@OptIn(ExperimentalCoroutinesApi::class)
class DriveViewModelTest {
    @get:Rule
    val mainDispatcher = MainDispatcherRule()

    private class Rig(
        val viewModel: DriveViewModel,
        val session: RecordingSession,
        val controller: RecordingController,
        val checker: FakePermissionChecker,
        val store: InMemorySettingsStore,
    )

    private fun TestScope.rig(
        granted: Set<AppPermission> = AppPermission.entries.toSet(),
        mediaPlaying: suspend () -> Boolean = { false },
        initial: PitcrewSettings = PitcrewSettings(),
    ): Rig {
        val session = RecordingSession()
        val controller = RecordingController(session)
        val checker = FakePermissionChecker(granted)
        val store = InMemorySettingsStore(initial)
        val viewModel = DriveViewModel(
            controller = controller,
            models = FakeModelRepository(SampleStarterStates, SampleDevice, scope = backgroundScope),
            settings = store,
            permissions = permissionsRepository(checker, backgroundScope),
            isMediaPlaying = mediaPlaying,
        )
        backgroundScope.launch { viewModel.uiState.collect {} }
        backgroundScope.launch { viewModel.micLevel.collect {} }
        runCurrent()
        return Rig(viewModel, session, controller, checker, store)
    }

    @Test
    fun `starts off and turns the orb on when driving starts`() = runTest {
        val rig = rig()
        assertFalse(rig.viewModel.uiState.value.active)
        assertEquals(OrbPhase.Off, rig.viewModel.uiState.value.visual.orb)

        rig.controller.startDriving()
        runCurrent()

        assertTrue(rig.viewModel.uiState.value.active)
        assertEquals(Caption.ReadyWakeWord, rig.viewModel.uiState.value.visual.caption)
    }

    @Test
    fun `listening level reaches micLevel but not the screen state`() = runTest {
        val rig = rig()
        rig.controller.startDriving()
        rig.session.state.value = AssistantState.Listening(0.2f)
        runCurrent()
        val before = rig.viewModel.uiState.value

        rig.session.state.value = AssistantState.Listening(0.8f)
        runCurrent()

        assertEquals(0.8f, rig.viewModel.micLevel.value)
        assertTrue(before === rig.viewModel.uiState.value)
    }

    @Test
    fun `a pending reply shows its exact text`() = runTest {
        val rig = rig()
        rig.controller.startDriving()
        rig.session.state.value = AssistantState.AwaitingConfirmation("Send?", PendingAction.SendReply("k", "a", "Rahul", "On my way"))
        runCurrent()

        assertEquals(Confirmation("Rahul", "On my way"), rig.viewModel.uiState.value.confirmation)
        rig.viewModel.confirm(true)
        assertEquals(listOf("confirm:true"), rig.session.calls)
    }

    @Test
    fun `a failed start shows its error even though the session is not driving`() = runTest {
        val rig = rig()
        rig.session.state.value = AssistantState.Error("Boom", true)
        runCurrent()

        val state = rig.viewModel.uiState.value
        assertEquals(DriveError("Boom", true), state.error)
        assertEquals(VoiceVisual(OrbPhase.Error, Caption.Error), state.visual)
        assertEquals(false, state.active)
    }

    @Test
    fun `a missing microphone is the top warning until it is granted`() = runTest {
        val rig = rig(granted = emptySet())
        assertEquals(DriveWarning.MicrophoneOff, rig.viewModel.uiState.value.warning)

        rig.checker.granted = setOf(AppPermission.Microphone)
        rig.viewModel.refreshPermissions()
        runCurrent()

        assertEquals(DriveWarning.CrewMissing, rig.viewModel.uiState.value.warning)
    }

    @Test
    fun `controls go to the session`() = runTest {
        val rig = rig()
        rig.viewModel.pushToTalkDown()
        rig.viewModel.pushToTalkUp()
        rig.viewModel.quickAction(QuickAction.Next)
        runCurrent()
        rig.viewModel.dismissError()

        assertEquals(listOf("down", "up", "text:next song", "cancel"), rig.session.calls)
    }

    @Test
    fun `the music action pauses when music is playing`() = runTest {
        val rig = rig(mediaPlaying = { true })
        rig.viewModel.quickAction(QuickAction.Music)
        runCurrent()

        assertEquals(listOf("text:pause music"), rig.session.calls)
    }

    @Test
    fun `the music action plays when nothing is playing`() = runTest {
        val rig = rig(mediaPlaying = { false })
        rig.viewModel.quickAction(QuickAction.Music)
        runCurrent()

        assertEquals(listOf("text:play music"), rig.session.calls)
    }

    @Test
    fun `the music action plays when the phone cannot say what is playing`() = runTest {
        val rig = rig(mediaPlaying = { error("no notification access") })
        rig.viewModel.quickAction(QuickAction.Music)
        runCurrent()

        assertEquals(listOf("text:play music"), rig.session.calls)
    }

    @Test
    fun `read my messages is sent as that phrase`() = runTest {
        val rig = rig()
        rig.viewModel.quickAction(QuickAction.ReadMessages)
        runCurrent()

        assertEquals(listOf("text:read my messages"), rig.session.calls)
    }

    @Test
    fun `a saved wake phrase that is another assistant's hotword shows a banner once, and the phrase is not touched`() = runTest {
        val rig = rig(initial = PitcrewSettings(wakePhrase = "Ok Google"))
        assertEquals("Ok Google", rig.viewModel.uiState.value.reservedPhrase)

        rig.viewModel.dismissReservedNotice()
        runCurrent()

        assertNull(rig.viewModel.uiState.value.reservedPhrase)
        assertEquals("Ok Google", rig.store.settings.value.wakePhrase)
        assertTrue(rig.store.settings.value.reservedPhraseNoticeSeen)
    }

    // ---------------------------------------------------------------- the start control

    @Test
    fun `a tap on start is Starting at once, with the crew loading, until the session is live`() = runTest {
        val rig = rig()
        rig.controller.slowStart = true
        rig.session.crewStatus.value = CrewStatus(
            CrewMember("Parakeet", LoadState.LOADED),
            CrewMember("FunctionGemma", LoadState.LOADING),
            CrewMember("Piper", LoadState.LOADING),
        )

        assertFalse(rig.viewModel.startTapped(permissionBlocked = false))
        runCurrent()

        val starting = rig.viewModel.uiState.value
        assertTrue(starting.starting)
        assertFalse(starting.active)
        assertEquals(VoiceVisual(OrbPhase.Working, Caption.Starting), starting.visual)
        assertEquals(StartProgress(ready = 1, total = 3), starting.startProgress)
        assertEquals("the chips show the real loading", ChipStatus.Loading, starting.crew[1].status)

        rig.controller.finishStart()
        runCurrent()
        val live = rig.viewModel.uiState.value
        assertTrue(live.active)
        assertFalse(live.starting)
        assertNull(live.startProgress)
    }

    @Test
    fun `double taps start once`() = runTest {
        val rig = rig()
        rig.controller.slowStart = true
        rig.viewModel.startTapped(permissionBlocked = false)
        rig.viewModel.startTapped(permissionBlocked = false)
        rig.viewModel.startTapped(permissionBlocked = false)
        runCurrent()
        assertEquals(1, rig.controller.startRequests)

        rig.controller.finishStart()
        rig.viewModel.startTapped(permissionBlocked = false)
        assertEquals("not again once it is running", 1, rig.controller.startRequests)
    }

    @Test
    fun `a failed start leaves the control usable and shows the reason`() = runTest {
        val rig = rig()
        rig.controller.slowStart = true
        rig.viewModel.startTapped(permissionBlocked = false)
        runCurrent()
        assertTrue(rig.viewModel.uiState.value.starting)

        // The lifecycle gave up: starting is cleared and the session reports why.
        rig.controller.startingState.value = false
        rig.session.state.value = AssistantState.Error("Driving mode could not start. Try again.", true)
        runCurrent()

        val state = rig.viewModel.uiState.value
        assertFalse(state.starting)
        assertEquals(DriveError("Driving mode could not start. Try again.", true), state.error)
        assertFalse(rig.viewModel.startTapped(permissionBlocked = false))
        assertEquals("the next tap starts again", 2, rig.controller.startRequests)
    }

    @Test
    fun `without the microphone a tap asks for it and the start continues once it is allowed`() = runTest {
        val rig = rig(granted = emptySet())

        assertTrue("the screen must ask", rig.viewModel.startTapped(permissionBlocked = false))
        assertEquals(0, rig.controller.startRequests)

        rig.checker.granted = setOf(AppPermission.Microphone)
        rig.viewModel.permissionDialogClosed()
        runCurrent()

        assertEquals(1, rig.controller.startRequests)
        assertTrue(rig.viewModel.uiState.value.active)
    }

    @Test
    fun `a refused microphone does not start, and a later grant in settings never starts by itself`() = runTest {
        val rig = rig(granted = emptySet())
        assertTrue(rig.viewModel.startTapped(permissionBlocked = false))

        rig.viewModel.permissionDialogClosed() // the user said no
        runCurrent()
        assertEquals(0, rig.controller.startRequests)

        rig.checker.granted = setOf(AppPermission.Microphone) // granted later, in system settings
        rig.viewModel.permissionDialogClosed()
        rig.viewModel.refreshPermissions()
        runCurrent()
        assertEquals("only the tap that asked can start", 0, rig.controller.startRequests)
    }

    @Test
    fun `a blocked microphone opens App info and nothing waits for an answer`() = runTest {
        val rig = rig(granted = emptySet())
        assertTrue(rig.viewModel.startTapped(permissionBlocked = true))

        rig.checker.granted = setOf(AppPermission.Microphone)
        rig.viewModel.permissionDialogClosed()
        runCurrent()
        assertEquals(0, rig.controller.startRequests)
    }

    // ---------------------------------------------------------------- calls

    @Test
    fun `a call in progress replaces the talk controls with End call and says Pitcrew is not listening`() = runTest {
        val rig = rig()
        rig.viewModel.startTapped(permissionBlocked = false)
        runCurrent()
        assertFalse(rig.viewModel.uiState.value.callActive)

        rig.controller.callState.value = true
        runCurrent()
        val onCall = rig.viewModel.uiState.value
        assertTrue(onCall.callActive)
        assertEquals(VoiceVisual(OrbPhase.Off, Caption.OnCall), onCall.visual)

        rig.viewModel.endCall()
        assertEquals(1, rig.controller.endCalls)

        rig.controller.callState.value = false
        runCurrent()
        assertFalse(rig.viewModel.uiState.value.callActive)
    }

    @Test
    fun `a failed End call shows its error over the call caption and the button stays`() = runTest {
        val rig = rig()
        rig.viewModel.startTapped(permissionBlocked = false)
        rig.controller.callState.value = true
        rig.session.state.value = AssistantState.Error("I couldn't end the call. Use your phone.", true)
        runCurrent()

        val state = rig.viewModel.uiState.value
        assertTrue("End call is still offered", state.callActive)
        assertEquals(VoiceVisual(OrbPhase.Error, Caption.Error), state.visual)
        assertEquals("I couldn't end the call. Use your phone.", state.error?.message)
    }

    @Test
    fun `a call state with no driving session is not shown`() = runTest {
        val rig = rig()
        rig.controller.callState.value = true
        runCurrent()
        assertFalse(rig.viewModel.uiState.value.callActive)
    }

    @Test
    fun `an ordinary wake phrase shows no banner`() = runTest {
        val rig = rig(initial = PitcrewSettings(wakePhrase = "Hey Pitcrew"))
        assertNull(rig.viewModel.uiState.value.reservedPhrase)
    }
}
