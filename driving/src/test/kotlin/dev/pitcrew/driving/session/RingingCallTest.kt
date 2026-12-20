package dev.pitcrew.driving.session

import dev.pitcrew.core.assistant.AssistantState
import dev.pitcrew.core.intent.CompositeIntentRouter
import dev.pitcrew.core.intent.RulesIntentRouter
import dev.pitcrew.core.settings.PitcrewSettings
import dev.pitcrew.core.tools.CallPhase
import dev.pitcrew.core.tools.IncomingCall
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
 * The call question as the Pixel showed it needs to behave: it stays open for as long as the phone rings, every utterance
 * is about the call (never music or messages), mishearings of "decline" and "answer" still work, and a muddled reply is
 * asked about at most every other time.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class RingingCallTest {
    private class Harness(val test: TestScope, settings: PitcrewSettings = PitcrewSettings()) {
        val settings = MutableStateFlow(settings)
        val capturer = FakeCapturer()
        val speaker = FakeSpeaker()
        val messages = FakeMessages()
        val media = FakeMedia()
        val calls = FakeCalls()
        val modelRouter = FakeModelRouter()
        val rules = RulesIntentRouter()
        val session = DrivingAssistantSession(
            scope = test.backgroundScope,
            settings = this.settings,
            tools = toolbox(messages, media, calls),
            engines = SessionEngines(
                transcriber = FakeTranscriber(capturer),
                speaker = speaker,
                router = CompositeIntentRouter(rules, modelRouter),
                fastRouter = rules,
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

        suspend fun ring(call: IncomingCall = IncomingCall("+4915112345", "Rahul")) {
            calls.ringing = call
            calls.phaseChanges.emit(CallPhase.RINGING)
            calls.changes.emit(call)
        }

        suspend fun stopRinging() {
            calls.ringing = null
            calls.phaseChanges.emit(CallPhase.IDLE)
            calls.changes.emit(null)
        }
    }

    @Test
    fun mishearingsOfDeclineStillDeclineTheCall() = runTest {
        listOf("Declared.", "Decline foul.", "The client.", "The channel.", "okay google decline", "Hey Pitcrew, decline").forEach { said ->
            val h = Harness(this)
            h.begin()
            h.capturer.hear(said)
            h.ring()
            h.elapse(8_000)
            assertEquals("\"$said\"", listOf("reject"), h.calls.actions)
            assertEquals("Call declined.", h.speaker.spoken.last())
            assertTrue("\"$said\" never reached the music: ${h.media.calls}", h.media.calls.isEmpty())
        }
    }

    @Test
    fun theSentenceFromTheRealTestAnswersTheCall() = runTest {
        val h = Harness(this)
        h.begin()
        h.capturer.hear("Attend call.")
        h.capturer.hear("Okay, we will attend call.")
        h.ring()
        h.elapse(20_000)
        // "Attend call" alone is already an answer now.
        assertEquals(listOf("answer"), h.calls.actions)
    }

    @Test
    fun aMuddledReplyIsAskedAgainFirstThenLeftAloneThenAskedAgain() = runTest {
        val h = Harness(this)
        h.begin()
        listOf("what", "hmm", "who is it", "um what").forEach { h.capturer.hear(it) }
        h.capturer.hear("answer")
        h.ring()
        h.elapse(60_000)

        assertEquals(listOf("Call from Rahul. Answer?", "Answer or decline?", "Answer or decline?"), h.speaker.spoken)
        assertEquals(listOf("answer"), h.calls.actions)
    }

    @Test
    fun theQuestionIsStillListeningWellPastFourWindowsWhileThePhoneRings() = runTest {
        val h = Harness(this)
        h.begin()
        repeat(7) { h.capturer.queue += FakeCapturer.Item.Silence }
        h.capturer.hear("decline")
        h.ring()
        h.elapse(75_000)

        assertTrue("it kept listening: ${h.capturer.begins} windows", h.capturer.begins >= 8)
        assertEquals(listOf("reject"), h.calls.actions)
    }

    @Test
    fun theQuestionStopsWhenTheRingingStops() = runTest {
        val h = Harness(this)
        h.begin()
        h.ring()
        h.elapse(20_000)
        assertTrue(h.session.isBusy)

        h.stopRinging()
        h.elapse(500)

        assertFalse("nothing is left listening for a call that is gone", h.session.isBusy)
        val begins = h.capturer.begins
        h.elapse(30_000)
        assertEquals("no more windows after the ring ended", begins, h.capturer.begins)
    }

    @Test
    fun nothingButACallReplyIsRoutedWhileThePhoneRings() = runTest {
        val h = Harness(this)
        h.begin()
        listOf("next song", "pause", "play music", "volume up", "read my messages", "what time is it", "previous song").forEach { h.capturer.hear(it) }
        h.ring()
        h.elapse(40_000)

        assertTrue("no media call while it rings: ${h.media.calls}", h.media.calls.isEmpty())
        assertTrue("the model was never asked: ${h.modelRouter.utterances}", h.modelRouter.utterances.isEmpty())
        assertTrue("nothing about messages or the time was said: ${h.speaker.spoken}", h.speaker.spoken.all { it == "Call from Rahul. Answer?" || it == "Answer or decline?" })
    }

    @Test
    fun typedTextWhileRingingIsAlsoOnlyACallReply() = runTest {
        val h = Harness(this, PitcrewSettings(followUpSeconds = 0))
        h.begin()
        h.ring()
        h.elapse(1_000)
        h.session.submitText("next song")
        h.elapse(2_000)
        assertTrue(h.media.calls.isEmpty())

        h.session.submitText("decline")
        h.elapse(3_000)
        assertEquals(listOf("reject"), h.calls.actions)
    }

    @Test
    fun talkDuringTheRingingStillTakesTheReplyAndTheQuestionResumesAfterAnUnclearOne() = runTest {
        val h = Harness(this)
        h.begin()
        h.capturer.queue += FakeCapturer.Item.Silence
        h.ring()
        h.elapse(2_000)
        h.capturer.hear("what")
        h.capturer.hear("decline")
        h.session.onTalk()
        h.elapse(30_000)

        assertEquals(listOf("reject"), h.calls.actions)
    }

    @Test
    fun onceTheRingingEndsCommandsRouteAgain() = runTest {
        val h = Harness(this)
        h.begin()
        h.ring()
        h.elapse(1_000)
        h.stopRinging()
        h.elapse(1_000)

        h.session.submitText("next song")
        h.elapse(3_000)
        assertEquals(listOf("next"), h.media.calls)
    }

    @Test
    fun afterTheCapTheQuestionLapsesButTheRingingStillOwnsTheUtterances() = runTest {
        val h = Harness(this)
        h.begin()
        h.ring()
        h.elapse(DrivingAssistantSession.MAX_CALL_QUESTION_MILLIS + 20_000)
        assertEquals(AssistantState.Idle, h.session.state.value)

        h.session.submitText("next song")
        h.elapse(2_000)
        assertTrue("still ringing: not routed", h.media.calls.isEmpty())
        h.session.submitText("decline")
        h.elapse(2_000)
        assertEquals(listOf("reject"), h.calls.actions)
    }
}
