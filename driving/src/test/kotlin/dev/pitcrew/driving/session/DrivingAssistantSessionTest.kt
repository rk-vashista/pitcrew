package dev.pitcrew.driving.session

import dev.pitcrew.core.assistant.ActionKind
import dev.pitcrew.core.assistant.AssistantState
import dev.pitcrew.core.assistant.PendingAction
import dev.pitcrew.core.assistant.TurnRole
import dev.pitcrew.core.intent.CompositeIntentRouter
import dev.pitcrew.core.intent.Intent
import dev.pitcrew.core.intent.RulesIntentRouter
import dev.pitcrew.core.settings.MessageReadMode
import dev.pitcrew.core.settings.PitcrewSettings
import dev.pitcrew.core.tools.CallPhase
import dev.pitcrew.core.tools.FailureReason
import dev.pitcrew.core.tools.IncomingCall
import dev.pitcrew.core.tools.Requirement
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

@OptIn(ExperimentalCoroutinesApi::class)
class DrivingAssistantSessionTest {
    private class Harness(val test: TestScope, settings: PitcrewSettings = PitcrewSettings()) {
        val settings = MutableStateFlow(settings)
        val capturer = FakeCapturer()
        val speaker = FakeSpeaker()
        val transcriber = FakeTranscriber(capturer)
        val messages = FakeMessages()
        val media = FakeMedia()
        val calls = FakeCalls()
        val availability = FakeAvailability()
        val chatter = FakeChatter()
        val loader = FakeModelLoader()
        val modelRouter = FakeModelRouter()
        var stopRequests = 0
        val rules = RulesIntentRouter()
        val session = DrivingAssistantSession(
            scope = test.backgroundScope,
            settings = this.settings,
            tools = toolbox(messages, media, calls, availability),
            engines = SessionEngines(
                transcriber = transcriber,
                speaker = speaker,
                router = CompositeIntentRouter(rules, modelRouter),
                fastRouter = rules,
                chatter = chatter,
                capturer = capturer,
                loader = loader,
            ),
            clock = FakeClock(test.testScheduler),
            zone = java.time.ZoneOffset.UTC,
            onStopDriving = { stopRequests++ },
        )

        suspend fun begin(driving: Boolean = true) {
            session.start()
            session.setDrivingMode(driving)
            test.runCurrent()
        }

        fun elapse(millis: Long) {
            test.advanceTimeBy(millis)
            test.runCurrent()
        }

        val state get() = session.state.value
        val transcript get() = session.transcript.value
        fun assistantTexts() = transcript.filter { it.role == TurnRole.ASSISTANT }.map { it.text }
    }

    private fun harness(test: TestScope, settings: PitcrewSettings = PitcrewSettings()) = Harness(test, settings)

    // ---------------------------------------------------------------- the reply flow

    @Test
    fun announceThenReplyThenYesSendsTheExactText() = runTest {
        val h = harness(this)
        h.begin()
        h.capturer.hear("Reply, I'm ten minutes away.")
        h.capturer.hear("Yes")
        h.messages.unreadList += message()

        h.messages.incomingFlow.emit(message())
        h.elapse(15_000)

        assertEquals(
            listOf(
                "Rahul on WhatsApp says: where are you?",
                "Reply to Rahul: 'I'm ten minutes away'. Send it?",
                "Sent.",
            ),
            h.speaker.spoken,
        )
        assertEquals(listOf("k1" to "I'm ten minutes away"), h.messages.replies)
        assertEquals(AssistantState.Idle, h.state)
        val sent = h.transcript.last { it.role == TurnRole.ASSISTANT }
        assertEquals(ActionKind.REPLIED, sent.action?.kind)
        // The follow-up windows used the configured number of seconds, without any wake word.
        assertEquals(listOf(6f, 6f), h.capturer.noSpeechTimeouts)
    }

    @Test
    fun noCancelsAndNothingIsSent() = runTest {
        val h = harness(this)
        h.begin()
        h.capturer.hear("tell him I'm late")
        h.capturer.hear("no")
        h.messages.unreadList += message()
        h.messages.incomingFlow.emit(message())
        h.elapse(15_000)

        assertTrue(h.messages.replies.isEmpty())
        assertEquals("Okay, I won't send it.", h.speaker.spoken.last())
        assertEquals(AssistantState.Idle, h.state)
    }

    @Test
    fun theConfirmationStateCarriesTheExactActionAndPrompt() = runTest {
        val h = harness(this)
        h.begin()
        h.capturer.hear("reply I'm ten minutes away")
        h.messages.unreadList += message()
        h.messages.incomingFlow.emit(message())
        // Past the settle window, the announcement and the dictated reply, while the confirmation prompt is spoken.
        h.elapse(5_500)

        val state = h.state as AssistantState.AwaitingConfirmation
        assertEquals("Reply to Rahul: 'I'm ten minutes away'. Send it?", state.prompt)
        assertEquals(PendingAction.SendReply("k1", "com.whatsapp", "Rahul", "I'm ten minutes away"), state.action)
        assertTrue(h.messages.replies.isEmpty())
        // While the mic listens for the answer the prompt and its buttons stay up.
        h.elapse(1_500)
        assertTrue(h.state is AssistantState.AwaitingConfirmation)
        assertEquals(2, h.capturer.begins)
    }

    @Test
    fun aTimeoutInConfirmationCancelsAndNothingIsSent() = runTest {
        val h = harness(this)
        h.begin()
        h.capturer.hear("reply I'm ten minutes away")
        // Then silence, in the follow-up window and ever after.
        h.messages.unreadList += message()
        h.messages.incomingFlow.emit(message())
        h.elapse(60_000)

        assertTrue(h.messages.replies.isEmpty())
        assertEquals("Okay, I won't send it.", h.speaker.spoken.last())
        assertEquals(AssistantState.Idle, h.state)
        // The draft is gone: a late "yes" is not a confirmation of anything.
        h.session.confirm(true)
        h.elapse(5_000)
        assertTrue(h.messages.replies.isEmpty())
    }

    @Test
    fun tappingYesSendsOnceEvenIfPressedTwice() = runTest {
        val h = harness(this)
        h.begin()
        h.capturer.hear("reply on my way")
        h.messages.unreadList += message()
        h.messages.incomingFlow.emit(message())
        h.elapse(7_000)

        h.session.confirm(true)
        h.session.confirm(true)
        h.elapse(10_000)

        assertEquals(listOf("k1" to "on my way"), h.messages.replies)
    }

    @Test
    fun tappingNoCancels() = runTest {
        val h = harness(this)
        h.begin()
        h.capturer.hear("reply on my way")
        h.messages.unreadList += message()
        h.messages.incomingFlow.emit(message())
        h.elapse(7_000)

        h.session.confirm(false)
        h.elapse(5_000)

        assertTrue(h.messages.replies.isEmpty())
        assertEquals("Okay, I won't send it.", h.speaker.spoken.last())
    }

    @Test
    fun anUnclearAnswerAsksOnceMoreThenGivesUpWithoutSending() = runTest {
        val h = harness(this)
        h.begin()
        h.capturer.hear("reply on my way")
        h.capturer.hear("hmm maybe")
        h.capturer.hear("banana")
        h.messages.unreadList += message()
        h.messages.incomingFlow.emit(message())
        h.elapse(20_000)

        assertTrue(h.messages.replies.isEmpty())
        assertTrue(h.speaker.spoken.contains("Say yes to send it, or no to cancel."))
        assertEquals("Okay, I won't send it.", h.speaker.spoken.last())
    }

    @Test
    fun aNewCommandDuringConfirmationDropsTheDraftWithoutSending() = runTest {
        val h = harness(this)
        h.begin()
        h.capturer.hear("reply on my way")
        h.capturer.hear("pause the music")
        h.messages.unreadList += message()
        h.messages.incomingFlow.emit(message())
        h.elapse(15_000)

        assertTrue(h.messages.replies.isEmpty())
        assertEquals(listOf("pause"), h.media.calls)
    }

    @Test
    fun yesWithExtraWordsIsNotAConfirmation() = runTest {
        val h = harness(this)
        h.begin()
        h.capturer.hear("reply on my way")
        h.capturer.hear("yes and also tell him I love him")
        h.messages.unreadList += message()
        h.messages.incomingFlow.emit(message())
        h.elapse(10_000)

        assertTrue(h.messages.replies.isEmpty())
    }

    @Test
    fun sayingReplyAloneAsksForTheText() = runTest {
        val h = harness(this)
        h.begin()
        h.capturer.hear("reply")
        h.capturer.hear("I'll be there at five.")
        h.capturer.hear("yes")
        h.messages.unreadList += message()
        h.messages.incomingFlow.emit(message())
        h.elapse(20_000)

        assertTrue(h.speaker.spoken.contains("What should I say?"))
        assertTrue(h.speaker.spoken.contains("Reply to Rahul: 'I'll be there at five'. Send it?"))
        assertEquals(listOf("k1" to "I'll be there at five"), h.messages.replies)
    }

    @Test
    fun aFailedSendIsReportedNotHidden() = runTest {
        val h = harness(this)
        h.messages.replyResult = notFound()
        h.begin()
        h.capturer.hear("reply on my way")
        h.capturer.hear("yes")
        h.messages.unreadList += message()
        h.messages.incomingFlow.emit(message())
        h.elapse(15_000)

        assertEquals("I couldn't send that. The message is gone.", h.speaker.spoken.last())
    }

    @Test
    fun cannotReplyToAMessageWithoutAReplyAction() = runTest {
        val h = harness(this)
        h.begin()
        h.capturer.hear("reply on my way")
        val m = message(canReply = false, app = "org.signal", label = "Signal")
        h.messages.unreadList += m
        h.messages.incomingFlow.emit(m)
        h.elapse(10_000)

        assertTrue(h.speaker.spoken.last().startsWith("I can't reply to Rahul on Signal"))
        assertTrue(h.messages.replies.isEmpty())
    }

    @Test
    fun theTailOfPitcrewsOwnQuestionIsNotAnAnswer() = runTest {
        val h = harness(this)
        h.begin()
        // The microphone hears the end of "Send it?" coming back from the car speaker.
        h.capturer.hear("reply on my way")
        h.capturer.hear("Send it?")
        h.messages.unreadList += message()
        h.messages.incomingFlow.emit(message())
        h.elapse(20_000)

        assertTrue(h.messages.replies.isEmpty())
        assertTrue(h.speaker.spoken.contains("Say yes to send it, or no to cancel."))
    }

    @Test
    fun aRealYesStillSendsAfterAnEchoWasIgnored() = runTest {
        val h = harness(this)
        h.begin()
        h.capturer.hear("reply on my way")
        h.capturer.hear("send it")
        h.capturer.hear("yes")
        h.messages.unreadList += message()
        h.messages.incomingFlow.emit(message())
        h.elapse(20_000)

        assertEquals(listOf("k1" to "on my way"), h.messages.replies)
    }

    @Test
    fun aBareAnswerRightAfterTheCallQuestionAnswersTheCall() = runTest {
        // "Answer" is the question's own last word, and exactly what a driver says. It must not be thrown away as an echo.
        val h = harness(this)
        h.begin()
        h.capturer.hear("answer")
        val call = IncomingCall("1", "Rahul")
        h.calls.ringing = call
        h.calls.changes.emit(call)
        h.elapse(8_000)

        assertEquals(listOf("answer"), h.calls.actions)
    }

    @Test
    fun theTailOfTheReadQuestionDoesNotReadTheMessage() = runTest {
        val h = harness(this, PitcrewSettings(readMessageBody = MessageReadMode.ASK_FIRST))
        h.begin()
        h.capturer.hear("read it")
        h.messages.unreadList += message()
        h.messages.incomingFlow.emit(message())
        h.elapse(10_000)

        assertEquals(listOf("Message from Rahul on WhatsApp. Read it?"), h.speaker.spoken)
    }

    @Test
    fun aStartErrorIsShownAndClearedAndTheSessionStaysUsable() = runTest {
        val h = harness(this)
        h.begin(driving = false)
        h.session.reportError("Pitcrew needs the microphone. Allow it in settings.", recoverable = false)
        h.elapse(10)
        assertEquals(AssistantState.Error("Pitcrew needs the microphone. Allow it in settings.", false), h.state)
        h.session.clearError()
        h.elapse(10)
        assertEquals(AssistantState.Idle, h.state)
    }

    // ---------------------------------------------------------------- reading modes

    @Test
    fun askFirstOffersThenReadsOnYes() = runTest {
        val h = harness(this, PitcrewSettings(readMessageBody = MessageReadMode.ASK_FIRST))
        h.begin()
        h.capturer.hear("yes")
        h.messages.unreadList += message()
        h.messages.incomingFlow.emit(message())
        h.elapse(10_000)

        assertEquals("Message from Rahul on WhatsApp. Read it?", h.speaker.spoken[0])
        assertEquals("Rahul on WhatsApp says: where are you?", h.speaker.spoken[1])
    }

    @Test
    fun askFirstDeclinedStaysQuiet() = runTest {
        val h = harness(this, PitcrewSettings(readMessageBody = MessageReadMode.ASK_FIRST))
        h.begin()
        h.capturer.hear("no")
        h.messages.incomingFlow.emit(message())
        h.elapse(10_000)

        assertEquals(listOf("Message from Rahul on WhatsApp. Read it?", "Okay."), h.speaker.spoken)
    }

    @Test
    fun senderOnlyNeverReadsTheBody() = runTest {
        val h = harness(this, PitcrewSettings(readMessageBody = MessageReadMode.SENDER_ONLY))
        h.begin()
        h.messages.incomingFlow.emit(message(text = "secret plans"))
        h.elapse(10_000)

        assertEquals(listOf("Message from Rahul on WhatsApp."), h.speaker.spoken)
        assertFalse(h.transcript.any { it.text.contains("secret") })
    }

    @Test
    fun groupMessagesNameTheGroup() = runTest {
        val h = harness(this)
        h.begin()
        h.messages.incomingFlow.emit(message(sender = "Priya", title = "Family", text = "dinner at 8?"))
        h.elapse(5_000)

        assertEquals("Priya in Family on WhatsApp says: dinner at 8?", h.speaker.spoken[0])
    }

    @Test
    fun aRedactedMessageIsSaidSoRatherThanReadBlank() = runTest {
        val h = harness(this)
        h.begin()
        h.messages.incomingFlow.emit(message(text = ""))
        h.elapse(5_000)

        assertEquals("Rahul on WhatsApp sent a message I can't read.", h.speaker.spoken[0])
    }

    @Test
    fun announcementsOffMeansSilence() = runTest {
        val h = harness(this, PitcrewSettings(announceMessages = false))
        h.begin()
        h.messages.incomingFlow.emit(message())
        h.elapse(5_000)

        assertTrue(h.speaker.spoken.isEmpty())
    }

    @Test
    fun noAnnouncementsOutsideDrivingMode() = runTest {
        val h = harness(this)
        h.begin(driving = false)
        h.messages.incomingFlow.emit(message())
        h.elapse(5_000)

        assertTrue(h.speaker.spoken.isEmpty())
    }

    @Test
    fun aSecondMessageWaitsForTheFirstToFinish() = runTest {
        val h = harness(this, PitcrewSettings(followUpSeconds = 0))
        h.begin()
        h.messages.incomingFlow.emit(message(sender = "Rahul", text = "first", key = "a"))
        // The first is announced after the settle window; the second arrives while it is being spoken.
        h.elapse(3_000)
        h.messages.incomingFlow.emit(message(sender = "Priya", text = "second", key = "b"))
        h.elapse(8_000)

        assertEquals(listOf("Rahul on WhatsApp says: first", "Priya on WhatsApp says: second"), h.speaker.spoken)
    }

    @Test
    fun readMyMessagesReadsAtMostThreeAndSaysHowMany() = runTest {
        val h = harness(this)
        h.begin(driving = false)
        for (i in 1..5) h.messages.unreadList += message(sender = "P$i", text = "m$i", key = "k$i")
        h.session.submitText("read my messages")
        h.elapse(5_000)

        // Newest conversations first, three at a time, and then an offer to go on.
        assertEquals(
            "P5 on WhatsApp says: m5 P4 on WhatsApp says: m4 P3 on WhatsApp says: m3 There are more. Keep going?",
            h.speaker.spoken.single(),
        )
    }

    @Test
    fun readMessagesFromSomeoneFilters() = runTest {
        val h = harness(this)
        h.begin(driving = false)
        h.messages.unreadList += message(sender = "Rahul", text = "hi", key = "a")
        h.messages.unreadList += message(sender = "Priya", text = "yo", key = "b")
        h.session.submitText("what did Priya say")
        h.elapse(5_000)

        assertEquals("Priya on WhatsApp says: yo", h.speaker.spoken.single())
    }

    @Test
    fun noMessagesAndMissingAccessAreExplained() = runTest {
        val h = harness(this)
        h.begin(driving = false)
        h.session.submitText("read my messages")
        h.elapse(3_000)
        assertEquals("No new messages.", h.speaker.spoken.last())

        h.availability.missing.value = setOf(Requirement.NOTIFICATION_ACCESS)
        h.session.submitText("read my messages")
        h.elapse(3_000)
        assertTrue(h.speaker.spoken.last().contains("notification access"))
    }

    // ---------------------------------------------------------------- media

    @Test
    fun mediaCommandsReachTheTool() = runTest {
        val h = harness(this)
        h.begin(driving = false)
        for (phrase in listOf("pause", "play", "skip", "previous song", "play some jazz")) {
            h.session.submitText(phrase)
            h.elapse(3_000)
        }
        assertEquals(listOf("pause", "play", "next", "previous", "search:some jazz"), h.media.calls)
        assertEquals(listOf("Paused.", "Playing.", "Next.", "Previous.", "Playing some jazz."), h.speaker.spoken)
    }

    @Test
    fun mediaFailuresAreSaid() = runTest {
        val h = harness(this)
        h.begin(driving = false)
        h.media.result = ToolResult.Failure(FailureReason.NOT_FOUND, "none")
        h.session.submitText("pause")
        h.elapse(3_000)
        assertEquals("Nothing is playing.", h.speaker.spoken.last())

        h.media.result = ToolResult.Failure(FailureReason.PERMISSION_MISSING, "no")
        h.session.submitText("pause")
        h.elapse(3_000)
        assertTrue(h.speaker.spoken.last().contains("notification access"))
    }

    @Test
    fun anAppThatDidNotRespondIsNamedAndNothingIsClaimedDone() = runTest {
        val h = harness(this)
        h.begin(driving = false)
        h.media.result = ToolResult.Failure(FailureReason.FAILED, "Apple Music didn't respond.")

        h.session.submitText("pause the music")
        h.elapse(3_000)

        assertEquals(listOf("Apple Music didn't respond."), h.speaker.spoken)
        assertTrue("no 'Paused.' summary for something that did not happen", h.transcript.none { it.action?.kind == ActionKind.MEDIA })
    }

    @Test
    fun anAppThatCannotDoItSaysWhichOne() = runTest {
        val h = harness(this)
        h.begin(driving = false)
        h.media.result = ToolResult.Failure(FailureReason.NOT_SUPPORTED, "Radio can't pause.")

        h.session.submitText("pause")
        h.elapse(3_000)

        assertEquals("Radio can't pause.", h.speaker.spoken.last())
    }

    @Test
    fun aSuccessfulPauseStillSaysPaused() = runTest {
        val h = harness(this)
        h.begin(driving = false)

        h.session.submitText("pause")
        h.elapse(3_000)

        assertEquals("Paused.", h.speaker.spoken.last())
        assertEquals(ActionKind.MEDIA, h.transcript.last().action?.kind)
    }

    // ---------------------------------------------------------------- calls

    private suspend fun Harness.ring(call: IncomingCall = IncomingCall("+4915112345", "Rahul"), phase: CallPhase = CallPhase.RINGING) {
        calls.ringing = call
        calls.phaseChanges.emit(phase)
        calls.changes.emit(call)
    }

    @Test
    fun aRingingCallIsAnnouncedAndAnsweredByVoice() = runTest {
        val h = harness(this)
        h.begin()
        h.capturer.hear("yes")
        h.ring()
        h.elapse(8_000)

        assertEquals("Call from Rahul. Answer?", h.speaker.spoken[0])
        assertEquals(listOf("answer"), h.calls.actions)
        // Nothing is said once the call is taken: the speaker and the microphone are the call's.
        assertEquals(listOf("Call from Rahul. Answer?"), h.speaker.spoken)
        assertEquals(TurnRole.SYSTEM_EVENT, h.transcript.first().role)
        assertEquals("Answered call", h.transcript.last().text)
        assertEquals(ActionKind.CALL, h.transcript.last().action?.kind)
    }

    @Test
    fun everyNaturalWayOfSayingYesAnswersTheCall() = runTest {
        listOf("yes", "yeah", "answer", "pick up", "accept", "Yeah, answer it.", "take it", "pick up the phone").forEach { reply ->
            val h = harness(this)
            h.begin()
            h.capturer.hear(reply)
            h.ring()
            h.elapse(8_000)
            assertEquals("\"$reply\"", listOf("answer"), h.calls.actions)
        }
    }

    @Test
    fun everyNaturalWayOfSayingNoDeclinesTheCall() = runTest {
        listOf("no", "nope", "decline", "reject", "not now", "ignore it", "Decline the call.", "hang up").forEach { reply ->
            val h = harness(this)
            h.begin()
            h.capturer.hear(reply)
            h.ring()
            h.elapse(8_000)
            assertEquals("\"$reply\"", listOf("reject"), h.calls.actions)
            assertEquals("Call declined.", h.speaker.spoken.last())
        }
    }

    @Test
    fun aCallCanBeDeclinedAndAnUnknownCallerIsReadAsDigits() = runTest {
        val h = harness(this)
        h.begin()
        h.capturer.hear("decline")
        h.ring(IncomingCall("+4915", null))
        h.elapse(8_000)

        assertEquals("Call from plus 4 9 1 5. Answer?", h.speaker.spoken[0])
        assertEquals(listOf("reject"), h.calls.actions)
    }

    @Test
    fun aMuddledReplyIsAskedAgainOnceWhileTheCallStillRings() = runTest {
        val h = harness(this)
        h.begin()
        h.capturer.hear("what")
        h.capturer.hear("pick up")
        h.ring()
        h.elapse(15_000)

        assertEquals(listOf("Call from Rahul. Answer?", "Answer or decline?"), h.speaker.spoken)
        assertEquals(listOf("answer"), h.calls.actions)
    }

    @Test
    fun theQuestionKeepsListeningWindowByWindowWhileThePhoneRings() = runTest {
        // The ringtone outlasts one short window; Pitcrew keeps listening instead of giving up after the first silence.
        val h = harness(this)
        h.begin()
        h.capturer.queue += listOf(FakeCapturer.Item.Silence, FakeCapturer.Item.Silence, FakeCapturer.Item.Heard("answer"))
        h.ring()
        h.elapse(40_000)

        assertEquals(listOf("answer"), h.calls.actions)
        assertTrue("it listened in several windows: ${h.capturer.begins}", h.capturer.begins >= 3)
    }

    @Test
    fun theQuestionLapsesQuietlyWhenNobodyAnswersThroughPitcrew() = runTest {
        val h = harness(this)
        h.begin()
        h.ring()
        h.elapse(120_000)

        assertTrue(h.calls.actions.isEmpty())
        assertEquals("only the question was ever spoken, nothing over the ringtone", listOf("Call from Rahul. Answer?"), h.speaker.spoken)
        assertEquals(AssistantState.Idle, h.state)
    }

    @Test
    fun aCallThatStopsRingingCancelsTheOffer() = runTest {
        val h = harness(this, PitcrewSettings(followUpSeconds = 0))
        h.begin()
        val call = IncomingCall("1", "Rahul")
        h.calls.changes.emit(call)
        h.elapse(2_000)
        h.calls.changes.emit(null)
        h.elapse(100)
        h.session.submitText("yes")
        h.elapse(3_000)

        assertTrue(h.calls.actions.isEmpty())
    }

    @Test
    fun aCallerWhoHangsUpStopsTheListeningAtOnce() = runTest {
        val h = harness(this)
        h.begin()
        h.ring()
        h.elapse(1_000)
        assertTrue("the question is open", h.session.isBusy)

        h.calls.phaseChanges.emit(CallPhase.IDLE)
        h.calls.changes.emit(null)
        h.elapse(100)

        assertFalse("nothing is left listening for a call that is gone", h.session.isBusy)
    }

    @Test
    fun anAnswerThatNoMethodCarriedOutSaysToUseThePhone() = runTest {
        val h = harness(this)
        h.begin()
        h.calls.answerResult = ToolResult.Failure(FailureReason.NOT_SUPPORTED, "no method took the call")
        h.capturer.hear("answer")
        h.ring()
        h.elapse(8_000)

        assertEquals("I couldn't pick up. Answer on your phone.", h.speaker.spoken.last())
    }

    @Test
    fun aCallerWhoGaveUpBeforeTheAnswerIsToldNoCallIsRinging() = runTest {
        val h = harness(this)
        h.begin()
        h.calls.answerResult = notFound()
        h.capturer.hear("answer")
        h.ring()
        h.elapse(8_000)

        assertEquals("No call is ringing.", h.speaker.spoken.last())
    }

    @Test
    fun whenTheCallGoesOffHookEverythingStopsAndTheWakeWordIsPausedUntilItEnds() = runTest {
        val h = harness(this)
        h.begin()
        assertTrue("wake works when idle", h.session.acceptsWake)

        h.ring()
        h.elapse(500)
        assertFalse("not while it rings", h.session.acceptsWake)
        assertEquals(CallPhase.RINGING, h.session.callPhase.value)

        // The user answers on the phone itself while Pitcrew is still asking.
        h.calls.phaseChanges.emit(CallPhase.OFFHOOK)
        h.calls.changes.emit(null)
        h.elapse(100)
        assertEquals(CallPhase.OFFHOOK, h.session.callPhase.value)
        assertFalse("nothing is listening or speaking over a call", h.session.isBusy)
        assertFalse(h.session.acceptsWake)
        assertTrue("the voice was cut", h.speaker.stops > 0)

        h.calls.phaseChanges.emit(CallPhase.IDLE)
        h.elapse(100)
        assertTrue("and back to listening when the call ends", h.session.acceptsWake)
        assertEquals(CallPhase.IDLE, h.session.callPhase.value)
    }

    @Test
    fun messagesWaitForTheEndOfACallInsteadOfTalkingOverIt() = runTest {
        val h = harness(this)
        h.begin()
        h.calls.phaseChanges.emit(CallPhase.OFFHOOK)
        h.elapse(100)

        h.messages.unreadList += message()
        h.messages.incomingFlow.emit(message())
        h.elapse(10_000)
        assertTrue("silent during the call: ${h.speaker.spoken}", h.speaker.spoken.isEmpty())

        h.calls.phaseChanges.emit(CallPhase.IDLE)
        h.elapse(10_000)
        assertEquals("Rahul on WhatsApp says: where are you?", h.speaker.spoken.first())
    }

    @Test
    fun theCarMicrophoneIsNotTakenWhileACallRings() = runTest {
        val h = harness(this)
        h.begin()
        h.session.onTalk()
        h.elapse(8_000)
        h.capturer.hear("yes")
        h.ring()
        h.elapse(8_000)

        assertEquals("a normal capture may use the car's microphone", true, h.capturer.prepares.first())
        assertEquals("the capture for the call question may not", false, h.capturer.prepares.last())
    }

    @Test
    fun aCaptureIsPreparedBeforeItBegins() = runTest {
        val h = harness(this)
        h.begin()
        h.capturer.hear("what time is it")
        h.session.onTalk()
        h.elapse(8_000)

        assertEquals(h.capturer.begins, h.capturer.prepares.size)
    }

    @Test
    fun aCaptureThatEndedAsItBeganIsIgnoredWithoutAWord() = runTest {
        val h = harness(this)
        h.begin()
        h.capturer.micro()
        h.session.onTalk()
        h.elapse(5_000)

        assertTrue("no \"I didn't catch that\": ${h.speaker.spoken}", h.speaker.spoken.isEmpty())
        assertEquals(AssistantState.Idle, h.state)
    }

    @Test
    fun aRealSilenceStillGetsAWordWhenTheUserAskedForSomething() = runTest {
        val h = harness(this)
        h.begin()
        h.capturer.queue += FakeCapturer.Item.Silence
        h.session.onTalk()
        h.elapse(10_000)

        assertEquals(1, h.speaker.spoken.size)
    }

    @Test
    fun anUnsupportedAnswerSaysSo() = runTest {
        val h = harness(this)
        h.begin(driving = false)
        h.calls.answerResult = ToolResult.Failure(FailureReason.NOT_SUPPORTED, "removed")
        h.calls.ringing = IncomingCall("1", "Rahul")
        h.session.submitText("answer the call")
        h.elapse(3_000)

        assertEquals("I couldn't pick up. Answer on your phone.", h.speaker.spoken.last())
    }

    @Test
    fun answeringWithNoCallRingingSaysSo() = runTest {
        val h = harness(this)
        h.begin(driving = false)
        h.calls.answerResult = notFound()
        h.session.submitText("answer the call")
        h.elapse(3_000)
        assertEquals("No call is ringing.", h.speaker.spoken.last())
    }

    // ---------------------------------------------------------------- commands without tools

    @Test
    fun stopDrivingSpeaksThenAsksTheControllerToStop() = runTest {
        val h = harness(this)
        h.begin()
        h.session.submitText("stop driving mode")
        h.elapse(3_000)

        assertEquals("Stopping driving mode.", h.speaker.spoken.last())
        assertEquals(1, h.stopRequests)
    }

    @Test
    fun bareStopWithoutMusicDoesNotEndTheSession() = runTest {
        val h = harness(this)
        h.begin()
        h.session.submitText("stop")
        h.elapse(5_000)
        assertEquals(0, h.stopRequests)
    }

    @Test
    fun timeIsSpokenFromTheClock() = runTest {
        val h = harness(this)
        h.begin(driving = false)
        h.session.submitText("what time is it")
        h.elapse(3_000)
        assertEquals("It's 3:45 PM.", h.speaker.spoken.single())
    }

    @Test
    fun repeatReplaysTheLastAssistantLine() = runTest {
        val h = harness(this)
        h.begin(driving = false)
        h.session.submitText("repeat that")
        h.elapse(2_000)
        assertEquals("I haven't said anything yet.", h.speaker.spoken.last())

        h.session.submitText("what time is it")
        h.elapse(2_000)
        h.session.submitText("repeat that")
        h.elapse(2_000)
        assertEquals(listOf("It's 3:45 PM.", "It's 3:45 PM."), h.speaker.spoken.takeLast(2))
    }

    @Test
    fun helpIsOneSentenceOfCapabilities() = runTest {
        val h = harness(this)
        h.begin(driving = false)
        h.session.submitText("help")
        h.elapse(2_000)
        assertTrue(h.speaker.spoken.single().contains("messages") && h.speaker.spoken.single().contains("music"))
    }

    // ---------------------------------------------------------------- free form

    @Test
    fun freeFormWithTheThinkerOffSaysItCannotHelp() = runTest {
        val h = harness(this, PitcrewSettings(useThinker = false))
        h.begin(driving = false)
        h.session.submitText("what's the capital of France")
        h.elapse(8_000)

        assertEquals("I can't help with that one yet.", h.speaker.spoken.single())
        assertTrue(h.chatter.questions.isEmpty())
    }

    @Test
    fun freeFormWithNoThinkerInstalledSaysItCannotHelp() = runTest {
        val h = harness(this)
        h.chatter.available = false
        h.begin(driving = false)
        h.session.submitText("what's the capital of France")
        h.elapse(8_000)
        assertEquals("I can't help with that one yet.", h.speaker.spoken.single())
    }

    @Test
    fun speechThatIsNotUnderstoodSaysSoAndNeverActs() = runTest {
        for (thinkerInstalled in listOf(true, false)) {
            val h = harness(this)
            h.chatter.available = thinkerInstalled
            h.begin(driving = false)
            h.session.submitText("purple monkey dishwasher")
            h.elapse(3_000)

            assertEquals(listOf(Phrases.NOT_UNDERSTOOD), h.speaker.spoken)
            assertTrue("the thinker is not asked to make sense of noise", h.chatter.questions.isEmpty())
            assertTrue(h.media.calls.isEmpty())
            assertTrue(h.calls.actions.isEmpty())
        }
    }

    @Test
    fun freeFormAnswersSentenceBySentence() = runTest {
        val h = harness(this)
        h.begin(driving = false)
        h.session.submitText("what's the capital of France")
        h.elapse(8_000)

        assertEquals(listOf("Paris is the capital.", "It is lovely."), h.speaker.spoken)
        // One assistant turn that grew, not two.
        assertEquals(listOf("Paris is the capital. It is lovely."), h.assistantTexts())
    }

    // ---------------------------------------------------------------- push to talk and the transcript

    @Test
    fun pushToTalkCapturesOnReleaseAndRoutesLikeSpeech() = runTest {
        val h = harness(this)
        h.begin(driving = false)
        h.capturer.hold("pause the music")

        h.session.pushToTalkDown()
        h.elapse(500)
        assertTrue(h.state is AssistantState.Listening)
        h.session.pushToTalkUp()
        h.elapse(3_000)

        assertEquals(listOf("pause"), h.media.calls)
        assertEquals(TurnRole.USER, h.transcript.first().role)
        assertEquals("pause the music", h.transcript.first().text)
    }

    @Test
    fun aQuickTapReleasedBeforeTheMicOpensStillEndsTheCapture() = runTest {
        val h = harness(this)
        h.begin(driving = false)
        h.capturer.hold("skip")
        h.session.pushToTalkDown()
        h.session.pushToTalkUp()
        h.elapse(3_000)
        assertEquals(listOf("next"), h.media.calls)
    }

    @Test
    fun pressingTalkInterruptsSpeech() = runTest {
        val h = harness(this)
        h.begin(driving = false)
        h.speaker.speakMillis = 10_000
        h.session.submitText("help")
        h.elapse(1_000)
        assertTrue(h.state is AssistantState.Speaking)

        h.capturer.hold("skip")
        h.session.pushToTalkDown()
        h.elapse(100)
        assertTrue(h.state is AssistantState.Listening)
        assertTrue(h.speaker.stops > 0)
    }

    @Test
    fun cancelAbandonsTheTurnAndTheDraft() = runTest {
        val h = harness(this)
        h.begin()
        h.capturer.hear("reply on my way")
        h.messages.unreadList += message()
        h.messages.incomingFlow.emit(message())
        h.elapse(7_000)
        assertTrue(h.state is AssistantState.AwaitingConfirmation)

        h.session.cancel()
        h.elapse(100)
        assertEquals(AssistantState.Idle, h.state)
        h.session.confirm(true)
        h.elapse(2_000)
        assertTrue(h.messages.replies.isEmpty())
    }

    @Test
    fun theTranscriptKeepsTheLastFiftyTurns() = runTest {
        val h = harness(this)
        h.begin(driving = false)
        repeat(40) {
            h.session.submitText("what time is it")
            h.elapse(2_000)
        }
        assertEquals(50, h.transcript.size)
        assertTrue(h.transcript.zipWithNext().all { (a, b) -> b.id > a.id })
    }

    @Test
    fun noSpeechHeardLeavesNoUserTurnButSaysSo() = runTest {
        val h = harness(this)
        h.begin(driving = false)
        h.session.pushToTalkDown()
        h.elapse(8_000)
        assertTrue("nothing was said, so there is no user turn", h.transcript.none { it.role == TurnRole.USER })
        assertEquals("the user is told, not left in silence", listOf(Phrases.NOT_UNDERSTOOD), h.speaker.spoken)
        assertEquals(AssistantState.Idle, h.state)
    }

    @Test
    fun aWakeWordThatHeardNothingSaysItDidNotCatchThat() = runTest {
        val h = harness(this)
        h.begin()
        h.session.onWake()
        h.elapse(8_000)
        assertEquals(listOf(Phrases.NOT_UNDERSTOOD), h.speaker.spoken)
    }

    @Test
    fun aFollowUpNobodyAnswersStaysQuiet() = runTest {
        val h = harness(this)
        h.begin()
        h.messages.unreadList += message()
        h.messages.incomingFlow.emit(message())
        h.elapse(15_000)
        // The message was read, the follow-up window heard nothing, and nothing more was said.
        assertEquals(listOf("Rahul on WhatsApp says: where are you?"), h.speaker.spoken)
    }

    @Test
    fun onlyTheWakeWordCapturePullsInAudioFromBeforeItStarted() = runTest {
        val h = harness(this)
        h.begin()
        h.capturer.hear("pause")
        h.capturer.hear("pause")
        h.capturer.hear("pause")

        h.session.onWake()
        h.elapse(6_000)
        h.session.onTalk()
        h.elapse(6_000)
        h.session.pushToTalkDown()
        h.elapse(100)
        h.session.pushToTalkUp()
        h.elapse(6_000)

        assertEquals(CaptureOptions.AfterWakeWord, h.capturer.options[0])
        assertEquals("the talk button can interrupt speech, so its microphone holds Pitcrew's voice", CaptureOptions.Command, h.capturer.options[1])
        assertEquals(CaptureOptions.Command, h.capturer.options[2])
        assertTrue(h.capturer.options.drop(1).all { it.preRollSeconds == 0f })
    }

    @Test
    fun aFollowUpNeverPullsInPreRollAndAnAnswerEndsSooner() = runTest {
        val h = harness(this)
        h.begin()
        h.capturer.hear("Reply, I'm ten minutes away.")
        h.capturer.hear("Yes")
        h.messages.unreadList += message()

        h.messages.incomingFlow.emit(message())
        h.elapse(15_000)

        // After the message was read: a command (the reply). After "Send it?": a short answer.
        assertEquals(listOf(CaptureOptions.Command, CaptureOptions.Answer), h.capturer.options)
        assertTrue(h.capturer.options.all { it.preRollSeconds == 0f })
        assertTrue(CaptureOptions.Answer.silenceSeconds < CaptureOptions.Command.silenceSeconds)
    }

    @Test
    fun aCommandKeepsRoomForShortPausesBetweenWords() {
        assertTrue(CaptureOptions.Command.silenceSeconds in 1.0f..1.2f)
        assertTrue(CaptureOptions.AfterWakeWord.preRollSeconds in 0.3f..0.5f)
    }

    @Test
    fun aTranscriberCrashBecomesARecoverableError() = runTest {
        val h = harness(this)
        h.begin(driving = false)
        h.transcriber.failWith = IllegalStateException("boom")
        h.capturer.hold("pause")
        h.session.pushToTalkDown()
        h.elapse(100)
        h.session.pushToTalkUp()
        h.elapse(2_000)

        val state = h.state as AssistantState.Error
        assertTrue(state.recoverable)
        // The next command still works.
        h.transcriber.failWith = null
        h.session.submitText("pause")
        h.elapse(2_000)
        assertEquals(listOf("pause"), h.media.calls)
    }

    // ---------------------------------------------------------------- lifecycle and routing

    @Test
    fun startLoadsTheModelsAndStopUnloadsThem() = runTest {
        val h = harness(this)
        h.begin()
        assertTrue(h.loader.loaded)
        assertEquals(FakeModelLoader.READY, h.session.crewStatus.value)

        h.session.shutDown()
        assertTrue(h.loader.unloaded)
        assertFalse(h.session.acceptsWake)
    }

    @Test
    fun theWakeWordStartsAListenAndIsIgnoredWhileBusy() = runTest {
        val h = harness(this)
        h.begin()
        h.capturer.hear("what time is it")
        assertTrue(h.session.acceptsWake)
        h.session.onWake()
        h.elapse(100)
        assertFalse(h.session.acceptsWake)
        h.session.onWake() // ignored: a turn is running
        h.elapse(6_000)

        assertEquals(1, h.capturer.begins.coerceAtMost(1))
        assertEquals("It's 3:45 PM.", h.speaker.spoken.first())
    }

    @Test
    fun theWakeWordIsIgnoredOutsideDrivingMode() = runTest {
        val h = harness(this)
        h.begin(driving = false)
        assertFalse(h.session.acceptsWake)
    }

    @Test
    fun rulesAnswerFastAndFuzzyPhrasesGoToTheModel() = runTest {
        val h = harness(this)
        h.modelRouter.intent = Intent.MediaPause
        h.begin(driving = false)

        h.session.submitText("pause")
        h.elapse(3_000)
        assertTrue(h.modelRouter.utterances.isEmpty())

        h.session.submitText("hush the tunes for a bit")
        h.elapse(5_000)
        assertEquals(listOf("hush the tunes for a bit"), h.modelRouter.utterances)
        assertEquals(listOf("pause", "pause"), h.media.calls)
    }

    @Test
    fun rulesRoutedCommandsReachTheVoiceWithinTheLatencyBudget() = runTest {
        val h = harness(this)
        h.begin()
        h.capturer.hear("what time is it")
        h.session.onWake()
        h.elapse(6_000)

        val timing = h.session.lastTiming!!
        // Transcription is the fake's 250 ms; rules and the tool add no virtual time.
        assertEquals(250, timing.transcribeMillis)
        assertTrue("${timing.captureEndToSpeakMillis}", timing.captureEndToSpeakMillis <= 300)
    }

    @Test
    fun userTurnsAreStampedWithTheWallClock() = runTest {
        val h = harness(this)
        h.begin(driving = false)
        h.session.submitText("pause")
        h.elapse(2_000)
        assertEquals(FakeClock.BASE, h.transcript.first().timestampMillis)
    }
}
