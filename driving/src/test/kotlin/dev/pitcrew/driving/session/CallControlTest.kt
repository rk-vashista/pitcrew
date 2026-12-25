package dev.pitcrew.driving.session

import dev.pitcrew.core.assistant.AssistantState
import dev.pitcrew.core.assistant.TurnRole
import dev.pitcrew.core.intent.CompositeIntentRouter
import dev.pitcrew.core.intent.RulesIntentRouter
import dev.pitcrew.core.settings.PitcrewSettings
import dev.pitcrew.core.tools.CallPhase
import dev.pitcrew.core.tools.FailureReason
import dev.pitcrew.core.tools.IncomingCall
import dev.pitcrew.core.tools.ToolResult
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What the session does about a call, beyond the question itself (see [RingingCallTest]): answers and declines that fail are
 * said, nothing else is spoken or heard once the call is up, a ringing phone holds back messages, and End call.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class CallControlTest {
    private class Harness(val test: TestScope) {
        val settings = MutableStateFlow(PitcrewSettings())
        val capturer = FakeCapturer()
        val speaker = FakeSpeaker()
        val messages = FakeMessages()
        val media = FakeMedia()
        val calls = FakeCalls()
        val session = DrivingAssistantSession(
            scope = test.backgroundScope,
            settings = settings,
            tools = toolbox(messages, media, calls),
            engines = SessionEngines(
                transcriber = FakeTranscriber(capturer),
                speaker = speaker,
                router = CompositeIntentRouter(RulesIntentRouter(), FakeModelRouter()),
                fastRouter = RulesIntentRouter(),
                chatter = FakeChatter(),
                capturer = capturer,
                loader = FakeModelLoader(),
            ),
            clock = FakeClock(test.testScheduler),
            zone = java.time.ZoneOffset.UTC,
        )

        suspend fun begin() {
            session.start()
            session.setDrivingMode(true)
            test.runCurrent()
        }

        fun elapse(millis: Long) {
            test.advanceTimeBy(millis)
            test.runCurrent()
        }

        val rahul = IncomingCall("+4915112345", "Rahul")

        suspend fun ring(call: IncomingCall = rahul) {
            calls.ringing = call
            calls.phaseChanges.emit(CallPhase.RINGING)
            calls.changes.emit(call)
        }

        suspend fun stopRinging() {
            calls.ringing = null
            calls.phaseChanges.emit(CallPhase.IDLE)
            calls.changes.emit(null)
        }

        suspend fun goOffHook() {
            calls.ringing = null
            calls.phaseChanges.emit(CallPhase.OFFHOOK)
            calls.changes.emit(null)
        }

        suspend fun hangUpEnded() = stopRinging()
    }

    // ---------------------------------------------------------------- answering and declining

    @Test
    fun anAnswerThatDidNotTakeTheCallIsSaidAndNoCallIsRecorded() = runTest {
        val h = Harness(this)
        h.begin()
        h.calls.answerResult = ToolResult.Failure(FailureReason.NOT_SUPPORTED, "Could not pick up: no method took the call")
        h.capturer.hear("answer")
        h.ring()
        h.elapse(10_000)

        assertEquals(listOf("answer"), h.calls.actions)
        assertEquals(Phrases.CANNOT_ANSWER, h.speaker.spoken.last())
        assertTrue("it was not logged as answered", h.session.transcript.value.none { it.text == "Answered call" })
    }

    @Test
    fun aDeclineThatFailedIsSaidAndTheCallCanStillBeDeclined() = runTest {
        val h = Harness(this)
        h.begin()
        h.calls.rejectResult = ToolResult.Failure(FailureReason.NOT_SUPPORTED, "Could not decline: no method ended the ringing")
        h.capturer.hear("decline")
        h.ring()
        h.elapse(10_000)

        assertEquals(listOf("reject"), h.calls.actions)
        assertEquals(Phrases.CANNOT_DECLINE, h.speaker.spoken.last())
        assertTrue("Call declined. was not claimed", h.speaker.spoken.none { it == "Call declined." })

        // The phone still rings and the user may try again by voice.
        h.calls.rejectResult = ToolResult.Success
        h.session.submitText("decline")
        h.elapse(3_000)
        assertEquals(listOf("reject", "reject"), h.calls.actions)
        assertEquals("Call declined.", h.speaker.spoken.last())
    }

    @Test
    fun aDeclineWithoutCallPermissionSaysSo() = runTest {
        val h = Harness(this)
        h.begin()
        h.calls.rejectResult = ToolResult.Failure(FailureReason.PERMISSION_MISSING, "Call permission is off")
        h.capturer.hear("decline")
        h.ring()
        h.elapse(10_000)
        assertEquals(Phrases.NEED_CALL_PERMISSION, h.speaker.spoken.last())
    }

    @Test
    fun onceTheCallIsAnsweredNothingIsSaidAndNothingIsHeard() = runTest {
        val h = Harness(this)
        h.begin()
        h.capturer.hear("answer")
        h.ring()
        h.elapse(5_000)
        assertEquals(listOf("answer"), h.calls.actions)
        h.goOffHook()
        h.elapse(1_000)

        val spoken = h.speaker.spoken.toList()
        val windows = h.capturer.begins
        h.session.onWake()
        h.session.onTalk()
        h.session.pushToTalkDown()
        h.elapse(30_000)
        h.session.pushToTalkUp()
        h.session.submitText("what time is it")
        h.elapse(3_000)

        assertEquals("not a word over the call", spoken, h.speaker.spoken)
        assertEquals("the microphone stays the call's", windows, h.capturer.begins)
        assertFalse(h.session.acceptsWake)
        assertEquals(AssistantState.Idle, h.session.state.value)
    }

    // ---------------------------------------------------------------- a ringing phone holds everything back

    @Test
    fun aMessageWaitsForTheRingingToEndEvenAfterTheCallQuestionHasLapsed() = runTest {
        val h = Harness(this)
        h.begin()
        h.ring()
        h.elapse(DrivingAssistantSession.MAX_CALL_QUESTION_MILLIS + 20_000)
        assertEquals(AssistantState.Idle, h.session.state.value)
        val spokenBefore = h.speaker.spoken.toList()

        h.messages.unreadList += message()
        h.messages.incomingFlow.emit(message())
        h.elapse(10_000)
        assertEquals("nothing is read out over a ringing phone", spokenBefore, h.speaker.spoken)

        h.stopRinging()
        h.elapse(10_000)
        assertEquals("Rahul on WhatsApp says: where are you?", h.speaker.spoken.last())
    }

    @Test
    fun aMessageWaitsWhileTheCallIsUpAndIsReadAfterIt() = runTest {
        val h = Harness(this)
        h.begin()
        h.goOffHook()
        h.elapse(500)
        h.messages.unreadList += message()
        h.messages.incomingFlow.emit(message())
        h.elapse(10_000)
        assertTrue(h.speaker.spoken.isEmpty())

        h.hangUpEnded()
        h.elapse(10_000)
        assertEquals(listOf("Rahul on WhatsApp says: where are you?"), h.speaker.spoken)
    }

    // ---------------------------------------------------------------- End call

    @Test
    fun endCallHangsUpTheCallInProgressAndSaysNothingOverIt() = runTest {
        val h = Harness(this)
        h.begin()
        h.goOffHook()
        h.elapse(500)

        h.session.endCall()
        h.elapse(500)

        assertEquals(listOf("hangup"), h.calls.actions)
        assertTrue(h.speaker.spoken.isEmpty())
        assertEquals("Ended call", h.session.transcript.value.last().text)
        assertEquals(TurnRole.SYSTEM_EVENT, h.session.transcript.value.last().role)
        assertFalse(h.session.state.value is AssistantState.Error)
    }

    @Test
    fun endCallDoesNothingWhenNoCallIsInProgress() = runTest {
        val h = Harness(this)
        h.begin()
        h.session.endCall()
        h.elapse(500)
        assertTrue("no call: nothing pressed", h.calls.actions.isEmpty())

        // A ringing call is the question's business: End call must not decline it.
        h.ring()
        h.elapse(500)
        h.session.endCall()
        h.elapse(500)
        assertTrue("ringing: still nothing pressed by End call", h.calls.actions.isEmpty())
    }

    @Test
    fun aHangUpThatFailedIsShownNotHidden() = runTest {
        val h = Harness(this)
        h.begin()
        h.goOffHook()
        h.elapse(500)
        h.calls.hangUpResult = ToolResult.Failure(FailureReason.NOT_SUPPORTED, "Could not end the call: no method ended it")

        h.session.endCall()
        h.elapse(500)

        assertEquals(AssistantState.Error(Phrases.CANNOT_END_CALL, recoverable = true), h.session.state.value)
        assertEquals("Could not end the call", h.session.transcript.value.last().text)
        assertTrue("never said over the call", h.speaker.spoken.isEmpty())

        // The user may try again, and the failure goes away when the call does.
        h.calls.hangUpResult = ToolResult.Success
        h.session.endCall()
        h.elapse(500)
        assertEquals(listOf("hangup", "hangup"), h.calls.actions)
        h.hangUpEnded()
        h.elapse(500)
        assertFalse(h.session.state.value is AssistantState.Error)
    }

    @Test
    fun aHangUpWithoutCallPermissionSaysSo() = runTest {
        val h = Harness(this)
        h.begin()
        h.goOffHook()
        h.elapse(500)
        h.calls.hangUpResult = ToolResult.Failure(FailureReason.PERMISSION_MISSING, "Call permission is off")
        h.session.endCall()
        h.elapse(500)
        assertEquals(AssistantState.Error(Phrases.CANNOT_END_CALL_PERMISSION, recoverable = true), h.session.state.value)
    }

    @Test
    fun aSecondTapWhileTheFirstIsStillWorkingIsIgnored() = runTest {
        val h = Harness(this)
        h.begin()
        h.goOffHook()
        h.elapse(500)
        h.calls.hangUpMillis = 1_500

        h.session.endCall()
        h.elapse(300)
        h.session.endCall()
        h.session.endCall()
        h.elapse(3_000)

        assertEquals(listOf("hangup"), h.calls.actions)
    }

    @Test
    fun endCallAfterTheSessionStoppedDoesNothing() = runTest {
        val h = Harness(this)
        h.begin()
        h.goOffHook()
        h.elapse(500)
        h.session.shutDown()
        h.elapse(500)
        h.session.endCall()
        h.elapse(500)
        assertTrue(h.calls.actions.isEmpty())
    }

    // ---------------------------------------------------------------- call waiting

    private suspend fun Harness.secondCallWaits() {
        goOffHook()
        elapse(500)
        ring(IncomingCall("+4915199999", "Asha"))
        elapse(5_000)
    }

    @Test
    fun aSecondCallDuringACallIsNotAskedAboutAndTheMicrophoneStaysClosed() = runTest {
        val h = Harness(this)
        h.begin()
        h.capturer.hear("answer")

        h.secondCallWaits()

        assertTrue("not a word over the call: ${h.speaker.spoken}", h.speaker.spoken.isEmpty())
        assertEquals(0, h.capturer.begins)
        assertTrue(h.calls.actions.isEmpty())
        assertEquals("End call stays and the microphone stays released", CallPhase.OFFHOOK, h.session.callPhase.value)
        h.session.onTalk()
        h.elapse(3_000)
        assertEquals(0, h.capturer.begins)
        assertFalse(h.session.acceptsWake)
    }

    @Test
    fun endCallStillWorksWhileASecondCallWaits() = runTest {
        val h = Harness(this)
        h.begin()
        h.secondCallWaits()

        h.session.endCall()
        h.elapse(500)

        assertEquals(listOf("hangup"), h.calls.actions)
    }

    @Test
    fun whenTheWaitingCallGivesUpTheCallGoesOn() = runTest {
        val h = Harness(this)
        h.begin()
        h.secondCallWaits()

        h.goOffHook()
        h.elapse(5_000)

        assertEquals(CallPhase.OFFHOOK, h.session.callPhase.value)
        assertTrue(h.speaker.spoken.isEmpty())
        assertEquals(0, h.capturer.begins)
    }

    @Test
    fun onceThePhoneIsIdleTheNextCallIsAskedAboutAsUsual() = runTest {
        val h = Harness(this)
        h.begin()
        h.secondCallWaits()
        h.stopRinging()
        h.elapse(2_000)
        assertEquals(CallPhase.IDLE, h.session.callPhase.value)

        h.ring()
        h.elapse(5_000)

        assertEquals(CallPhase.RINGING, h.session.callPhase.value)
        assertTrue(h.speaker.spoken.isNotEmpty())
    }
}
