package dev.pitcrew.driving.session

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
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A push-to-talk release belongs to the capture that press opened. On the Pixel it used to be remembered until the next press,
 * so after one push-to-talk every wake, follow-up, confirmation and call-answer capture ended after 0.1 s with nothing in it.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PushToTalkTest {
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

        /** One whole press: down, the microphone opens, the user speaks, up. Whatever [said] is captured. */
        fun press(said: String) {
            capturer.hold(said)
            session.pushToTalkDown()
            elapse(300)
            session.pushToTalkUp()
            elapse(3_000)
        }
    }

    @Test
    fun aFollowUpAfterAPushToTalkIsCapturedInFull() = runTest {
        val h = Harness(this)
        h.begin()
        h.press("pause the music")
        assertEquals(listOf("pause"), h.media.calls)

        h.capturer.hear("Reply, I'm ten minutes away.", durationMillis = 2_000)
        h.capturer.hear("Yes")
        h.messages.unreadList += message()
        h.messages.incomingFlow.emit(message())
        h.elapse(20_000)

        assertEquals(listOf("k1" to "I'm ten minutes away"), h.messages.replies)
        assertTrue("no capture after the press was cut short: ${h.capturer.finished}", h.capturer.finished.size == 1)
    }

    @Test
    fun aConfirmationAfterAPushToTalkHearsTheYes() = runTest {
        val h = Harness(this)
        h.begin()
        h.messages.unreadList += message()
        h.press("pause the music")

        h.capturer.hold("reply I will be late")
        h.session.pushToTalkDown()
        h.elapse(300)
        h.session.pushToTalkUp()
        h.capturer.hear("yes", durationMillis = 1_500)
        h.elapse(15_000)

        assertEquals(listOf("k1" to "I will be late"), h.messages.replies)
        // Only the two presses were ever finished by hand: the confirmation window ran to its own end.
        assertEquals(listOf(1, 2), h.capturer.finished)
    }

    @Test
    fun aCallIsAnsweredByVoiceAfterAPushToTalk() = runTest {
        val h = Harness(this)
        h.begin()
        h.press("pause the music")

        h.capturer.hear("answer")
        val call = IncomingCall("+4915112345", "Rahul")
        h.calls.ringing = call
        h.calls.phaseChanges.emit(CallPhase.RINGING)
        h.calls.changes.emit(call)
        h.elapse(15_000)

        assertEquals(listOf("answer"), h.calls.actions)
    }

    @Test
    fun everyWindowOfTheCallQuestionAfterAPushToTalkIsFullLength() = runTest {
        val h = Harness(this)
        h.begin()
        h.press("pause the music")

        val call = IncomingCall("+4915112345", "Rahul")
        h.calls.ringing = call
        h.calls.phaseChanges.emit(CallPhase.RINGING)
        h.calls.changes.emit(call)
        h.elapse(30_000)

        assertTrue("several windows opened: ${h.capturer.begins}", h.capturer.begins >= 4)
        assertEquals("none of them was ended by hand", listOf(1), h.capturer.finished)
    }

    @Test
    fun aWakeAfterTheSessionWasStoppedAndStartedAgainCapturesNormally() = runTest {
        val h = Harness(this)
        h.begin()
        h.press("pause the music")

        h.session.shutDown()
        h.elapse(100)
        h.begin()
        h.capturer.hear("next song", durationMillis = 2_000)
        h.session.onWake()
        h.elapse(8_000)

        assertEquals(listOf("pause", "next"), h.media.calls)
    }

    @Test
    fun aReleaseThatArrivesAfterTheSessionWasStoppedDoesNotLeakIntoTheNextStart() = runTest {
        val h = Harness(this)
        h.begin()
        h.capturer.hold("pause")
        h.session.pushToTalkDown()
        h.elapse(300)
        h.session.shutDown()
        h.elapse(100)
        h.session.pushToTalkUp()
        h.elapse(100)

        h.begin()
        h.capturer.hear("next song", durationMillis = 2_000)
        h.session.onWake()
        h.elapse(8_000)

        assertEquals(listOf("next"), h.media.calls)
    }

    @Test
    fun aReleaseBeforeTheMicrophoneOpensEndsThatCaptureOnlyAndNotTheNextOne() = runTest {
        val h = Harness(this)
        h.begin()
        h.capturer.hold("skip")
        h.session.pushToTalkDown()
        h.session.pushToTalkUp()
        h.elapse(3_000)
        assertEquals(listOf("next"), h.media.calls)

        h.capturer.hear("pause", durationMillis = 2_000)
        h.session.onWake()
        h.elapse(8_000)
        assertEquals(listOf("next", "pause"), h.media.calls)
        assertEquals("only the press was finished", listOf(1), h.capturer.finished)
    }

    @Test
    fun aLateReleaseWhileAFollowUpIsListeningDoesNotCutItShort() = runTest {
        val h = Harness(this)
        h.begin()
        h.press("pause the music")

        h.capturer.hear("Reply, on my way.", durationMillis = 3_000)
        h.capturer.hear("Yes")
        h.messages.unreadList += message()
        h.messages.incomingFlow.emit(message())
        // The announcement is spoken, then the follow-up window opens. A duplicate or delayed release arrives in the middle of it.
        h.elapse(4_500)
        h.session.pushToTalkUp()
        h.elapse(20_000)

        assertEquals(listOf("k1" to "on my way"), h.messages.replies)
        assertEquals(listOf(1), h.capturer.finished)
    }

    @Test
    fun aSecondPressIsItsOwnCapture() = runTest {
        val h = Harness(this)
        h.begin()
        h.press("pause the music")
        h.press("next song")
        h.press("play music")
        assertEquals(listOf("pause", "next", "play"), h.media.calls)
        assertEquals(listOf(1, 2, 3), h.capturer.finished)
    }
}
