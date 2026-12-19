package dev.pitcrew.driving.session

import dev.pitcrew.core.assistant.ActionKind
import dev.pitcrew.core.assistant.AssistantState
import dev.pitcrew.core.assistant.TurnRole
import dev.pitcrew.core.intent.CompositeIntentRouter
import dev.pitcrew.core.intent.RulesIntentRouter
import dev.pitcrew.core.log.LogSink
import dev.pitcrew.core.log.PitcrewLog
import dev.pitcrew.core.settings.MessageReadMode
import dev.pitcrew.core.settings.PitcrewSettings
import dev.pitcrew.core.tools.IncomingMessage
import dev.pitcrew.driving.announce.FakeSummarizer
import dev.pitcrew.driving.announce.Summarizer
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

/**
 * The announcement path through the whole session on virtual time: a burst waits for the settle window, is grouped,
 * long messages are summarised, nothing interrupts a turn, and reply and confirm still work afterwards.
 */
class AnnouncementSessionTest {
    private val long1 = "I was thinking we could all meet this weekend at the lake house and then drive up to the mountains together if the weather holds up and everyone can get away from work"

    private class Harness(val test: TestScope, settings: PitcrewSettings, summarizer: Summarizer, own: (IncomingMessage) -> Boolean) {
        val settings = MutableStateFlow(settings)
        val capturer = FakeCapturer()
        val speaker = FakeSpeaker()
        val messages = FakeMessages()
        val media = FakeMedia()
        val calls = FakeCalls()
        val rules = RulesIntentRouter()
        val session = DrivingAssistantSession(
            scope = test.backgroundScope,
            settings = this.settings,
            tools = toolbox(messages, media, calls),
            engines = SessionEngines(
                transcriber = FakeTranscriber(capturer),
                speaker = speaker,
                router = CompositeIntentRouter(rules, FakeModelRouter()),
                fastRouter = rules,
                chatter = FakeChatter(),
                capturer = capturer,
                loader = FakeModelLoader(),
                summarizer = summarizer,
            ),
            clock = FakeClock(test.testScheduler),
            zone = java.time.ZoneOffset.UTC,
            isOwnTestMessage = own,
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

        suspend fun arrive(vararg m: IncomingMessage) {
            for (one in m) {
                messages.unreadList += one
                messages.incomingFlow.emit(one)
            }
        }

        val now get() = test.testScheduler.currentTime
    }

    private fun harness(
        test: TestScope,
        mode: MessageReadMode = MessageReadMode.ALWAYS,
        followUp: Int = 6,
        summarizer: Summarizer = Summarizer.None,
        own: (IncomingMessage) -> Boolean = { false },
    ) = Harness(test, PitcrewSettings(readMessageBody = mode, followUpSeconds = followUp), summarizer, own)

    private val rahul = { text: String, key: String -> message(sender = "Rahul", text = text, key = key, conversation = "wa|rahul") }
    private fun family(sender: String, text: String) = message(sender = sender, text = text, key = "fam", title = "Family", conversation = "wa|family")

    @After
    fun restoreLog() {
        PitcrewLog.debug = false
    }

    // ---------------------------------------------------------------- the settle window

    @Test
    fun aBurstWaitsForTheSettleWindowAndIsAnnouncedOnce() = runTest {
        val h = harness(this, followUp = 0)
        h.begin()
        h.arrive(rahul("hey", "a"))
        h.elapse(1_000)
        h.arrive(rahul("where are you?", "a"))
        h.elapse(2_000)
        // 2.5 s after the first message would be too early: the second one restarted the window.
        assertTrue(h.speaker.spoken.isEmpty())
        h.arrive(rahul("call me", "a"))
        h.elapse(2_400)
        assertTrue(h.speaker.spoken.isEmpty())
        h.elapse(200)

        assertEquals(listOf("Rahul sent 3 messages: hey. where are you? call me."), h.speaker.spoken)
    }

    @Test
    fun aSingleMessageIsAnnouncedAfterTheSettleWindowNotBefore() = runTest {
        val h = harness(this, followUp = 0)
        h.begin()
        h.arrive(rahul("where are you?", "a"))
        h.elapse(2_400)
        assertTrue(h.speaker.spoken.isEmpty())
        h.elapse(200)
        assertEquals(listOf("Rahul on WhatsApp says: where are you?"), h.speaker.spoken)
        assertEquals(2_500L, h.now - 100)
    }

    @Test
    fun aChattyGroupIsStillAnnouncedWithinTheBurstLimit() = runTest {
        val h = harness(this, followUp = 0, mode = MessageReadMode.SENDER_ONLY)
        h.begin()
        // A message every 2 s never lets the window settle, so the limit announces it at 8 s.
        repeat(5) {
            h.arrive(family("Mum", "m$it"))
            h.elapse(2_000)
        }
        assertEquals(listOf("Family group: 4 new messages, from Mum."), h.speaker.spoken)
    }

    @Test
    fun pressingTalkDuringTheWindowDoesNotDropTheBurst() = runTest {
        val h = harness(this, followUp = 0)
        h.begin()
        h.capturer.hear("what time is it")
        h.arrive(rahul("hey", "a"), rahul("call me", "a"))
        h.elapse(500)
        h.session.onTalk()
        h.elapse(10_000)

        assertTrue(h.speaker.spoken.toString(), h.speaker.spoken.contains("Rahul sent 2 messages: hey. call me."))
        assertTrue(h.speaker.spoken.any { it.startsWith("It's ") })
    }

    @Test
    fun nothingIsAnnouncedWhenAnnouncingIsOffOrNotDriving() = runTest {
        val off = Harness(this, PitcrewSettings(announceMessages = false), Summarizer.None) { false }
        off.begin()
        off.arrive(rahul("hi", "a"))
        off.elapse(10_000)
        assertTrue(off.speaker.spoken.isEmpty())

        val parked = harness(this)
        parked.session.start()
        parked.session.setDrivingMode(false)
        parked.elapse(100)
        parked.arrive(rahul("hi", "a"))
        parked.elapse(10_000)
        assertTrue(parked.speaker.spoken.isEmpty())
    }

    // ---------------------------------------------------------------- groups and several chats

    @Test
    fun aShortGroupChatIsReadDirectly() = runTest {
        val h = harness(this, followUp = 0)
        h.begin()
        h.arrive(family("Mum", "dinner at eight?"), family("Priya", "I'll bring dessert"))
        h.elapse(4_000)
        assertEquals(listOf("Family group: 2 new messages. Mum: dinner at eight? Priya: I'll bring dessert."), h.speaker.spoken)
    }

    @Test
    fun aLongGroupChatIsOfferedAndYesReadsIt() = runTest {
        val h = harness(this)
        h.begin()
        h.capturer.hear("read them")
        h.arrive(family("Mum", long1), family("Priya", "ok"), family("Mum", "great"), family("Priya", "see you"))
        h.elapse(9_000)

        assertEquals("Family group: 4 new messages, from Mum and Priya. Read them?", h.speaker.spoken.first())
        assertTrue(h.speaker.spoken.toString(), h.speaker.spoken[1].startsWith("Family group: 4 new messages. Mum: I was thinking"))
    }

    @Test
    fun noToTheGroupOfferSkipsIt() = runTest {
        val h = harness(this)
        h.begin()
        h.capturer.hear("no")
        h.arrive(family("Mum", long1), family("Priya", "ok"))
        h.elapse(9_000)
        assertEquals(listOf("Family group: 2 new messages, from Mum and Priya. Read them?", "Okay."), h.speaker.spoken)
    }

    @Test
    fun severalConversationsAreNamedAndOffered() = runTest {
        val h = harness(this)
        h.begin()
        h.capturer.hear("yes")
        h.arrive(rahul("where are you?", "r"), family("Mum", "dinner at eight?"))
        h.elapse(9_000)

        assertEquals("New messages from Rahul and the Family group. Read them?", h.speaker.spoken.first())
        assertEquals("Rahul on WhatsApp says: where are you? Mum in Family on WhatsApp says: dinner at eight?", h.speaker.spoken[1])
    }

    @Test
    fun aReplyAfterSeveralConversationsAsksWhoInsteadOfGuessing() = runTest {
        val h = harness(this)
        h.begin()
        h.capturer.hear("reply on my way")
        h.arrive(rahul("where are you?", "r"), message(sender = "Priya", text = "lunch?", key = "p", conversation = "wa|priya"))
        h.elapse(9_000)

        assertEquals("New messages from Rahul and Priya. Read them?", h.speaker.spoken.first())
        assertEquals("Who should I reply to, Rahul or Priya?", h.speaker.spoken.last())
        assertTrue(h.messages.replies.isEmpty())
    }

    @Test
    fun replyingToANamedChatAfterSeveralStillWorks() = runTest {
        val h = harness(this)
        h.begin()
        h.capturer.hear("reply to Rahul on my way")
        h.capturer.hear("yes")
        h.arrive(rahul("where are you?", "r"), message(sender = "Priya", text = "lunch?", key = "p", conversation = "wa|priya"))
        h.elapse(15_000)

        assertEquals(listOf("r" to "on my way"), h.messages.replies)
    }

    // ---------------------------------------------------------------- long messages

    @Test
    fun aLongMessageIsSummarisedAndYesReadsItAll() = runTest {
        val h = harness(this, summarizer = FakeSummarizer("plans for the weekend"))
        h.begin()
        h.capturer.hear("read it all")
        h.arrive(rahul(long1, "r"))
        h.elapse(9_000)

        assertEquals("Rahul sent a long message about plans for the weekend. Want me to read it all?", h.speaker.spoken.first())
        assertEquals("Rahul on WhatsApp says: $long1", h.speaker.spoken[1])
        assertEquals(ActionKind.READ_MESSAGES, h.session.transcript.value.last { it.role == TurnRole.ASSISTANT }.action?.kind)
    }

    @Test
    fun plainReadItAndYesBothWorkAndNoSkips() = runTest {
        for (answer in listOf("read it", "yes")) {
            val h = harness(this, summarizer = FakeSummarizer())
            h.begin()
            h.capturer.hear(answer)
            h.arrive(rahul(long1, "r"))
            h.elapse(9_000)
            assertEquals(answer, "Rahul on WhatsApp says: $long1", h.speaker.spoken[1])
        }
        val h = harness(this, summarizer = FakeSummarizer())
        h.begin()
        h.capturer.hear("no")
        h.arrive(rahul(long1, "r"))
        h.elapse(9_000)
        assertEquals("Okay.", h.speaker.spoken.last())
        assertEquals(2, h.speaker.spoken.size)
    }

    @Test
    fun withoutAThinkerALongMessageUsesTheFirstWords() = runTest {
        val h = harness(this, followUp = 0)
        h.begin()
        h.arrive(rahul(long1, "r"))
        h.elapse(4_000)
        assertEquals(
            listOf("Rahul sent a long message: I was thinking we could all meet this weekend at the lake house and then…and more. Want me to read it all?"),
            h.speaker.spoken,
        )
    }

    @Test
    fun aSlowThinkerCostsAtMostTwoSecondsThenTheHeuristicSpeaks() = runTest {
        val h = harness(this, followUp = 0, summarizer = FakeSummarizer("late", delayMillis = 10_000))
        h.begin()
        h.arrive(rahul(long1, "r"))
        h.elapse(2_400)
        assertTrue(h.speaker.spoken.isEmpty())
        h.elapse(2_200)
        assertTrue(h.speaker.spoken.single().endsWith("…and more. Want me to read it all?"))
    }

    @Test
    fun replyStillWorksAfterASummarisedAnnouncement() = runTest {
        val h = harness(this, summarizer = FakeSummarizer("plans for the weekend"))
        h.begin()
        h.capturer.hear("reply sounds good, see you there")
        h.capturer.hear("yes")
        h.arrive(rahul(long1, "r"))
        h.elapse(20_000)

        assertEquals(
            listOf(
                "Rahul sent a long message about plans for the weekend. Want me to read it all?",
                "Reply to Rahul: 'sounds good, see you there'. Send it?",
                "Sent.",
            ),
            h.speaker.spoken,
        )
        assertEquals(listOf("r" to "sounds good, see you there"), h.messages.replies)
    }

    @Test
    fun theConfirmationAfterASummaryStillNeedsAYes() = runTest {
        val h = harness(this, summarizer = FakeSummarizer())
        h.begin()
        h.capturer.hear("reply sounds good")
        h.capturer.hear("no")
        h.arrive(rahul(long1, "r"))
        h.elapse(20_000)
        assertTrue(h.messages.replies.isEmpty())
        assertEquals("Okay, I won't send it.", h.speaker.spoken.last())
    }

    // ---------------------------------------------------------------- the three read modes

    @Test
    fun senderOnlyNeverSaysWhatWasWritten() = runTest {
        val h = harness(this, mode = MessageReadMode.SENDER_ONLY, followUp = 0)
        h.begin()
        h.arrive(rahul("my secret", "a"), rahul("another secret", "a"), rahul("third secret", "a"))
        h.elapse(4_000)
        assertEquals(listOf("3 messages from Rahul on WhatsApp."), h.speaker.spoken)
    }

    @Test
    fun askFirstNamesTheSenderThenReadsOnYes() = runTest {
        val h = harness(this, mode = MessageReadMode.ASK_FIRST)
        h.begin()
        h.capturer.hear("yes")
        h.arrive(rahul("where are you?", "a"))
        h.elapse(9_000)
        assertEquals(listOf("Message from Rahul on WhatsApp. Read it?", "Rahul on WhatsApp says: where are you?"), h.speaker.spoken)
    }

    @Test
    fun askFirstForABurstOffersThemAll() = runTest {
        val h = harness(this, mode = MessageReadMode.ASK_FIRST)
        h.begin()
        h.capturer.hear("read them all")
        h.arrive(rahul("hey", "a"), rahul("call me", "a"))
        h.elapse(9_000)
        assertEquals(listOf("2 messages from Rahul on WhatsApp. Read them?", "Rahul sent 2 messages: hey. call me."), h.speaker.spoken)
    }

    // ---------------------------------------------------------------- never interrupt

    @Test
    fun messagesThatArriveWhileSpeakingWaitTheirTurn() = runTest {
        val h = harness(this, followUp = 0)
        h.speaker.speakMillis = 5_000
        h.begin()
        h.arrive(rahul("first", "a"))
        h.elapse(3_000)
        // Speaking the first (2.5 s to 7.5 s). The next burst settles at 5.5 s + but must wait.
        h.arrive(message(sender = "Priya", text = "second", key = "b", conversation = "wa|priya"))
        h.elapse(3_000)
        assertEquals(listOf("Rahul on WhatsApp says: first"), h.speaker.spoken)
        h.elapse(6_000)
        assertEquals(listOf("Rahul on WhatsApp says: first", "Priya on WhatsApp says: second"), h.speaker.spoken)
    }

    @Test
    fun messagesThatArriveWhileAReplyAwaitsConfirmationAreQueued() = runTest {
        val h = harness(this)
        h.begin()
        h.capturer.hear("reply on my way")
        h.capturer.hear("yes", durationMillis = 8_000) // the driver takes a while to answer
        h.arrive(rahul("where are you?", "r"))
        h.elapse(6_500)
        assertTrue(h.state() is AssistantState.AwaitingConfirmation)

        // A new message while the draft waits for yes or no: its window settles, but it is not spoken yet.
        h.arrive(message(sender = "Priya", text = "lunch?", key = "p", conversation = "wa|priya"))
        h.elapse(5_000)
        assertTrue(h.state() is AssistantState.AwaitingConfirmation)
        assertFalse(h.speaker.spoken.toString(), h.speaker.spoken.any { it.contains("lunch") })

        h.elapse(15_000)
        assertEquals(listOf("r" to "on my way"), h.messages.replies)
        assertEquals("Priya on WhatsApp says: lunch?", h.speaker.spoken.last())
        assertTrue(h.speaker.spoken.indexOf("Sent.") < h.speaker.spoken.indexOfLast { it.contains("lunch") })
    }

    @Test
    fun aDismissedNotificationIsNotAnnouncedAfterWaiting() = runTest {
        val h = harness(this, followUp = 0)
        h.begin()
        h.arrive(rahul("never mind this", "a"))
        h.messages.dismissed += "a"
        h.elapse(5_000)
        assertTrue(h.speaker.spoken.isEmpty())
    }

    // ---------------------------------------------------------------- read my messages

    @Test
    fun readMyMessagesPagesThreeConversationsAtATime() = runTest {
        val h = harness(this)
        h.begin()
        h.capturer.hear("keep going")
        for (i in 1..5) h.messages.unreadList += message(sender = "P$i", text = "m$i", key = "k$i", conversation = "c$i")
        h.session.submitText("read my messages")
        h.elapse(10_000)

        assertEquals("P5 on WhatsApp says: m5 P4 on WhatsApp says: m4 P3 on WhatsApp says: m3 There are more. Keep going?", h.speaker.spoken[0])
        assertEquals("P2 on WhatsApp says: m2 P1 on WhatsApp says: m1", h.speaker.spoken[1])
    }

    @Test
    fun readMyMessagesSummarisesALongOneToo() = runTest {
        val h = harness(this, summarizer = FakeSummarizer("the weekend plan"), followUp = 0)
        h.begin()
        h.messages.unreadList += rahul(long1, "r")
        h.session.submitText("read my messages")
        h.elapse(5_000)
        assertEquals("Rahul sent a long message about the weekend plan. Want me to read it all?", h.speaker.spoken.single())
    }

    // ---------------------------------------------------------------- privacy

    @Test
    fun messageTextIsNeverLoggedExceptForPitcrewsOwnTestMessages() = runTest {
        val lines = mutableListOf<String>()
        val previous = PitcrewLog.sink
        PitcrewLog.sink = LogSink { _, _, message -> lines += message }
        PitcrewLog.debug = true
        try {
            val real = harness(this, followUp = 0)
            real.begin()
            real.arrive(rahul("my private plans for tomorrow", "a"))
            real.elapse(5_000)
            assertEquals(listOf("Rahul on WhatsApp says: my private plans for tomorrow"), real.speaker.spoken)
            assertFalse(lines.toString(), lines.any { it.contains("private") })

            val own = harness(this, followUp = 0, own = { it.key == "test" })
            own.begin()
            own.arrive(message(sender = "Test Sender", text = "debug hello", key = "test"))
            own.elapse(5_000)
            assertTrue(lines.toString(), lines.any { it.contains("debug hello") })
        } finally {
            PitcrewLog.sink = previous
        }
    }

    private fun Harness.state() = session.state.value
}
