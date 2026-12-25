package dev.pitcrew.driving.session

import dev.pitcrew.core.intent.CompositeIntentRouter
import dev.pitcrew.core.intent.Intent
import dev.pitcrew.core.intent.RulesIntentRouter
import dev.pitcrew.core.log.LogSink
import dev.pitcrew.core.log.PitcrewLog
import dev.pitcrew.core.settings.PitcrewSettings
import dev.pitcrew.core.tools.IncomingCall
import dev.pitcrew.core.tools.CallPhase
import dev.pitcrew.core.tools.FailureReason
import dev.pitcrew.core.tools.ToolResult
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Commands as a driver says them: lead-ins, volume, bare music, the model's guesses, and what the debug trace writes. */
@OptIn(ExperimentalCoroutinesApi::class)
class CommandTurnTest {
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
            isOwnTestMessage = { it.sender == "TestSender" },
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

        fun say(text: String, wait: Long = 4_000) {
            session.submitText(text)
            elapse(wait)
        }
    }

    private val lines = mutableListOf<String>()
    private val savedSink = PitcrewLog.sink
    private val savedDebug = PitcrewLog.debug

    private fun captureLog() {
        PitcrewLog.debug = true
        PitcrewLog.sink = LogSink { _, tag, message -> lines += "$tag: $message" }
    }

    @After
    fun restoreLog() {
        PitcrewLog.sink = savedSink
        PitcrewLog.debug = savedDebug
    }

    // ---------------------------------------------------------------- lead-ins

    @Test
    fun theWakePhraseAndFillersAreStrippedBeforeEveryCommandIsRouted() = runTest {
        val cases = mapOf(
            "Okay Google, pause." to "pause",
            "Okay, we will pause." to "pause",
            "ok google next song" to "next",
            "Hey Pitcrew, previous song" to "previous",
            "please play music" to "play",
            "just skip" to "next",
            "okay we will reduce volume" to "volume:DOWN",
        )
        for ((said, expected) in cases) {
            val h = Harness(this)
            h.begin()
            h.say(said)
            assertEquals("\"$said\"", listOf(expected), h.media.calls)
        }
    }

    @Test
    fun theUsersOwnWakePhraseIsStrippedToo() = runTest {
        val h = Harness(this, PitcrewSettings(wakePhrase = "Hey Jarvis"))
        h.begin()
        h.say("Hey Jarvis, pause")
        assertEquals(listOf("pause"), h.media.calls)
    }

    @Test
    fun onlyAWakePhraseSaidMeansNothingWasAsked() = runTest {
        val h = Harness(this)
        h.begin()
        h.say("Okay Google")
        assertTrue(h.media.calls.isEmpty())
        assertEquals(listOf("Sorry, I didn't catch that."), h.speaker.spoken)
        assertTrue("the model was not woken for a lead-in", h.modelRouter.utterances.isEmpty())
    }

    @Test
    fun aBareOkayAnswersAQuestionBeforeItIsEverStripped() = runTest {
        val h = Harness(this)
        h.begin()
        h.messages.unreadList += message()
        h.say("reply on my way")
        h.say("okay")
        assertEquals(listOf("k1" to "on my way"), h.messages.replies)
    }

    @Test
    fun theTextOfAReplyIsNeverStripped() = runTest {
        val h = Harness(this)
        h.begin()
        h.messages.unreadList += message()
        h.say("reply")
        h.say("we will be there soon")
        h.say("yes")
        assertEquals(listOf("k1" to "we will be there soon"), h.messages.replies)
    }

    // ---------------------------------------------------------------- commands

    @Test
    fun bareMusicResumesThePlayback() = runTest {
        for (said in listOf("Music.", "some music", "songs")) {
            val h = Harness(this)
            h.begin()
            h.say(said)
            assertEquals("\"$said\"", listOf("play"), h.media.calls)
            assertEquals("Playing.", h.speaker.spoken.last())
        }
    }

    @Test
    fun volumeCommandsChangeTheVolumeAndSayWhatHappened() = runTest {
        val cases = listOf(
            "volume up" to ("volume:UP" to "Volume up."),
            "louder" to ("volume:UP" to "Volume up."),
            "reduce volume" to ("volume:DOWN" to "Volume down."),
            "quieter" to ("volume:DOWN" to "Volume down."),
            "turn it down" to ("volume:DOWN" to "Volume down."),
            "mute" to ("volume:MUTE" to "Muted."),
            "unmute" to ("volume:UNMUTE" to "Unmuted."),
        )
        for ((said, expected) in cases) {
            val h = Harness(this)
            h.begin()
            h.say(said)
            assertEquals("\"$said\"", listOf(expected.first), h.media.calls)
            assertEquals("\"$said\"", expected.second, h.speaker.spoken.last())
            assertTrue("the model was not asked: ${h.modelRouter.utterances}", h.modelRouter.utterances.isEmpty())
        }
    }

    @Test
    fun aVolumeThatCannotMoveIsSaidInTheToolsOwnWords() = runTest {
        val h = Harness(this)
        h.begin()
        h.media.result = ToolResult.Failure(FailureReason.FAILED, "The volume is already at maximum.")
        h.say("volume up")
        assertEquals("The volume is already at maximum.", h.speaker.spoken.last())
    }

    // ---------------------------------------------------------------- the model's guesses

    @Test
    fun aModelGuessAtGoingBackIsAskedAboutBeforeItRuns() = runTest {
        val h = Harness(this)
        h.begin()
        h.modelRouter.intent = Intent.MediaPrevious
        h.say("take me to whatever came before")
        assertTrue("nothing ran yet: ${h.media.calls}", h.media.calls.isEmpty())
        assertEquals("Go back to the previous track?", h.speaker.spoken.last())

        h.say("yes")
        assertEquals(listOf("previous"), h.media.calls)
    }

    @Test
    fun aNoToTheModelsGuessDropsItAndASkipIsAskedAboutToo() = runTest {
        val h = Harness(this)
        h.begin()
        h.modelRouter.intent = Intent.MediaNext
        h.say("get me out of this tune")
        assertEquals("Skip to the next track?", h.speaker.spoken.last())
        h.say("no")
        assertTrue(h.media.calls.isEmpty())
        assertEquals("Okay.", h.speaker.spoken.last())
    }

    @Test
    fun aNewCommandInsteadOfAnAnswerDropsTheGuessWithoutRunningIt() = runTest {
        val h = Harness(this)
        h.begin()
        h.modelRouter.intent = Intent.MediaPrevious
        h.say("take me to whatever came before")
        h.say("pause")
        assertEquals(listOf("pause"), h.media.calls)
    }

    @Test
    fun stoppingDrivingFromTheModelAloneIsConfirmed() = runTest {
        val h = Harness(this)
        h.begin()
        h.modelRouter.intent = Intent.Stop
        h.say("we are done for the day with this assistant")
        assertEquals("Stop driving mode?", h.speaker.spoken.last())
        h.say("yes")
        assertEquals("Stopping driving mode.", h.speaker.spoken.last())
    }

    @Test
    fun resumeAndPauseFromTheModelRunAtOnce() = runTest {
        val h = Harness(this)
        h.begin()
        h.modelRouter.intent = Intent.MediaPause
        h.say("hush the thing please sir")
        assertEquals(listOf("pause"), h.media.calls)
    }

    @Test
    fun aRulesMatchNeverAsksForConfirmation() = runTest {
        val h = Harness(this)
        h.begin()
        h.say("next song")
        assertEquals(listOf("next"), h.media.calls)
        assertEquals("Next.", h.speaker.spoken.last())
    }

    @Test
    fun theConfirmButtonAnswersTheModelQuestionToo() = runTest {
        val h = Harness(this)
        h.begin()
        h.modelRouter.intent = Intent.MediaPrevious
        h.say("take me to whatever came before")
        h.session.confirm(true)
        h.elapse(3_000)
        assertEquals(listOf("previous"), h.media.calls)
    }

    // ---------------------------------------------------------------- the debug trace

    @Test
    fun everyTurnIsTracedFromTheTriggerToTheSpokenReply() = runTest {
        captureLog()
        val h = Harness(this)
        h.begin()
        h.say("Okay Google, next song")

        val turn = lines.filter { it.startsWith("${PitcrewLog.TURN}:") }
        fun has(part: String) = assertTrue("missing \"$part\" in\n${turn.joinToString("\n")}", turn.any { part in it })
        has("trigger=TEXT")
        has("heard=\"Okay Google, next song\"")
        has("command=\"next song\"")
        has("routed MediaNext (RULES")
        has("act MediaNext")
        has("result Success")
        has("say \"Next.\"")
    }

    @Test
    fun aModelRoutedTurnAndItsGateAreTraced() = runTest {
        captureLog()
        val h = Harness(this)
        h.begin()
        h.modelRouter.intent = Intent.MediaPrevious
        h.say("take me to whatever came before")

        val turn = lines.filter { it.startsWith("${PitcrewLog.TURN}:") }.joinToString("\n")
        assertTrue(turn, "(MODEL" in turn)
        assertTrue(turn, "gate: MediaPrevious came from the model, asking \"Go back to the previous track?\" first" in turn)
    }

    @Test
    fun theTraceNeverCarriesACallersNameOrNumber() = runTest {
        captureLog()
        val h = Harness(this)
        h.begin()
        h.capturer.hear("decline")
        h.calls.ringing = IncomingCall("+4915112345", "Rahul")
        h.calls.phaseChanges.emit(CallPhase.RINGING)
        h.calls.changes.emit(h.calls.ringing)
        h.elapse(10_000)

        assertEquals(listOf("reject"), h.calls.actions)
        val all = lines.joinToString("\n")
        assertFalse(all, "Rahul" in all)
        assertFalse(all, "4915112345" in all)
        assertTrue("the call turn is traced", "call reply DECLINE" in all)
    }

    @Test
    fun theTraceNeverCarriesAMessageThatIsNotPitcrewsOwnTestMessage() = runTest {
        captureLog()
        val h = Harness(this)
        h.begin()
        val secret = message(sender = "Rahul", text = "meet me behind the old station at nine")
        h.messages.unreadList += secret
        h.messages.incomingFlow.emit(secret)
        h.elapse(15_000)

        assertTrue("it was announced", h.speaker.spoken.any { "behind the old station" in it })
        val all = lines.joinToString("\n")
        assertFalse(all, "behind the old station" in all)
        assertFalse(all, "Rahul" in all)
    }

    @Test
    fun aTestMessageMayBeInTheDebugTrace() = runTest {
        captureLog()
        val h = Harness(this)
        h.begin()
        val test = message(sender = "TestSender", text = "hello from the test")
        h.messages.unreadList += test
        h.messages.incomingFlow.emit(test)
        h.elapse(15_000)

        assertTrue(lines.joinToString("\n"), lines.any { "hello from the test" in it })
    }

    @Test
    fun nothingIsTracedInAReleaseBuild() = runTest {
        PitcrewLog.debug = false
        PitcrewLog.sink = LogSink { _, tag, message -> lines += "$tag: $message" }
        val h = Harness(this)
        h.begin()
        h.say("next song")
        assertTrue(lines.toString(), lines.none { it.startsWith("${PitcrewLog.TURN}:") })
    }
}
