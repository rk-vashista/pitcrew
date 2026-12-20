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
import dev.pitcrew.core.assistant.CrewStatus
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
    override fun startDriving() { activeState.value = true }
    override fun stopDriving() { activeState.value = false }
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

        rig.viewModel.startDriving()
        runCurrent()

        assertTrue(rig.viewModel.uiState.value.active)
        assertEquals(Caption.ReadyWakeWord, rig.viewModel.uiState.value.visual.caption)
    }

    @Test
    fun `listening level reaches micLevel but not the screen state`() = runTest {
        val rig = rig()
        rig.viewModel.startDriving()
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
        rig.viewModel.startDriving()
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

    @Test
    fun `an ordinary wake phrase shows no banner`() = runTest {
        val rig = rig(initial = PitcrewSettings(wakePhrase = "Hey Pitcrew"))
        assertNull(rig.viewModel.uiState.value.reservedPhrase)
    }
}
