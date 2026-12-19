package dev.pitcrew.driving.announce

import dev.pitcrew.core.assistant.ActionKind
import dev.pitcrew.core.settings.MessageReadMode
import dev.pitcrew.core.tools.IncomingMessage
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

internal class FakeSummarizer(var answer: String? = "the weekend plan", var delayMillis: Long = 0, var failWith: Throwable? = null) : Summarizer {
    val inputs = mutableListOf<String>()
    override suspend fun summarize(text: String): String? {
        inputs += text
        failWith?.let { throw it }
        if (delayMillis > 0) delay(delayMillis)
        return answer
    }
}

class AnnouncementPlannerTest {
    private val long1 = "I was thinking we could all meet this weekend at the lake house and then drive up to the mountains together if the weather holds up and everyone can get away from work"
    private val long2 = "Also please remember to bring the camping gear and the folding chairs and some snacks for the kids because the shops near the lake close early on Sundays"

    private fun msg(
        sender: String = "Rahul",
        text: String = "where are you?",
        title: String? = null,
        key: String = "k1",
        app: String = "com.whatsapp",
        label: String = "WhatsApp",
        conversation: String? = null,
        at: Long = 0,
    ) = IncomingMessage(key, app, label, sender, title, text, at, canReply = true, conversationId = conversation)

    private fun planner(summarizer: Summarizer = Summarizer.None) = AnnouncementPlanner(summarizer)

    private suspend fun AnnouncementPlanner.always(vararg m: IncomingMessage) = announce(m.toList(), MessageReadMode.ALWAYS)!!

    // ---------------------------------------------------------------- one message, exactly as before

    @Test
    fun oneShortMessageReadsAsItAlwaysDid() = runTest {
        val plan = planner().always(msg())
        assertEquals("Rahul on WhatsApp says: where are you?", plan.text)
        assertNull(plan.offer)
        assertTrue(plan.expectAnswer)
        assertEquals("k1", plan.focus?.key)
        assertEquals(ActionKind.READ_MESSAGES, plan.action?.kind)
        assertEquals("Rahul on WhatsApp", plan.action?.description)
    }

    @Test
    fun oneMessageInAGroupNamesTheGroup() = runTest {
        val plan = planner().always(msg(sender = "Priya", text = "dinner at 8?", title = "Family"))
        assertEquals("Priya in Family on WhatsApp says: dinner at 8?", plan.text)
    }

    @Test
    fun askFirstNamesTheSenderThenAsksAndAYesReadsIt() = runTest {
        val plan = planner().announce(listOf(msg()), MessageReadMode.ASK_FIRST)!!
        assertEquals("Message from Rahul on WhatsApp. Read it?", plan.text)
        val offer = plan.offer!!
        assertTrue(offer.echoGuard)
        assertEquals("Rahul on WhatsApp says: where are you?", offer.accept().text)
    }

    @Test
    fun senderOnlyNeverGivesTheContentOrAnOffer() = runTest {
        val plan = planner().announce(listOf(msg(text = "secret plans")), MessageReadMode.SENDER_ONLY)!!
        assertEquals("Message from Rahul on WhatsApp.", plan.text)
        assertNull(plan.offer)
        assertFalse(plan.text.contains("secret"))
    }

    // ---------------------------------------------------------------- cleaning inside a sentence

    @Test
    fun linksEmojiAndPlaceholdersAreCleanedBeforeSpeaking() = runTest {
        val p = planner()
        assertEquals("Rahul on WhatsApp says: watch this a link to youtube.com", p.always(msg(text = "watch this https://youtu.be/abc 😂😂😂")).text)
        assertEquals("Rahul on WhatsApp sent a thumbs up.", p.always(msg(text = "👍👍")).text)
        assertEquals("Rahul on WhatsApp sent a photo.", p.always(msg(text = "[image]")).text)
        assertEquals("Rahul on WhatsApp sent a voice message.", p.always(msg(text = "🎤 Voice message (0:08)")).text)
        assertEquals("Rahul on WhatsApp sent a photo: nice view.", p.always(msg(text = "📷 nice view")).text)
        assertEquals("Rahul on WhatsApp sent a message I can't read.", p.always(msg(text = "")).text)
    }

    @Test
    fun namesLoseTheirEmoji() = runTest {
        val plan = planner().always(msg(sender = "Rahul 🏍️", text = "hi", title = "Family 👨‍👩‍👧"))
        assertEquals("Rahul in Family on WhatsApp says: hi", plan.text)
    }

    // ---------------------------------------------------------------- bursts from one sender

    @Test
    fun threeMessagesFromOnePersonAreReadInOrderInOneSentence() = runTest {
        val plan = planner().always(msg(text = "hey"), msg(text = "where are you?"), msg(text = "call me"))
        assertEquals("Rahul sent 3 messages: hey. where are you? call me.", plan.text)
        assertEquals("k1", plan.focus?.key)
        assertNull(plan.offer)
    }

    @Test
    fun aBurstInAskFirstAndSenderOnlyModes() = runTest {
        val burst = listOf(msg(text = "hey"), msg(text = "where are you?"), msg(text = "call me"))
        val ask = planner().announce(burst, MessageReadMode.ASK_FIRST)!!
        assertEquals("3 messages from Rahul on WhatsApp. Read them?", ask.text)
        assertEquals("Rahul sent 3 messages: hey. where are you? call me.", ask.offer!!.accept().text)
        val only = planner().announce(burst, MessageReadMode.SENDER_ONLY)!!
        assertEquals("3 messages from Rahul on WhatsApp.", only.text)
        assertNull(only.offer)
    }

    @Test
    fun aLongBurstIsSummarisedWithTheThinker() = runTest {
        val s = FakeSummarizer("weekend plans at the lake")
        val plan = planner(s).always(msg(text = long1), msg(text = long2), msg(text = "ok?"))
        assertEquals("Rahul sent 3 messages about weekend plans at the lake. Want me to read them all?", plan.text)
        assertTrue(plan.offer!!.accept().text.startsWith("Rahul sent 3 messages: I was thinking we could"))
    }

    // ---------------------------------------------------------------- long messages

    @Test
    fun aLongMessageIsSummarisedByTheThinker() = runTest {
        val s = FakeSummarizer("The message is about plans for the weekend.")
        val plan = planner(s).always(msg(text = long1))
        assertEquals("Rahul sent a long message about plans for the weekend. Want me to read it all?", plan.text)
        assertEquals(1, s.inputs.size)
        assertEquals("k1", plan.focus?.key)
    }

    @Test
    fun yesReadsTheFullCleanedText() = runTest {
        val plan = planner(FakeSummarizer()).always(msg(text = "$long1 https://example.com/page 😀"))
        val offer = plan.offer!!
        val full = offer.accept()
        assertTrue(full.text.startsWith("Rahul on WhatsApp says: I was thinking we could all meet this weekend"))
        assertTrue(full.text.contains("a link to example.com"))
        assertFalse(full.text.contains("😀"))
        assertEquals("k1", full.focus?.key)
        assertNull(full.offer)
    }

    @Test
    fun theWayToSayYesIncludesReadItAll() = runTest {
        val offer = planner(FakeSummarizer()).always(msg(text = long1)).offer!!
        assertTrue(offer.accepts("read it all"))
        assertTrue(offer.accepts("Yes, read it all."))
        assertTrue(offer.accepts("read the whole thing"))
        assertFalse(offer.accepts("reply on my way"))
        assertFalse(offer.echoGuard)
        assertNull(offer.decline)
    }

    @Test
    fun withoutAThinkerTheHeuristicTakesTheFirstSentence() = runTest {
        val plan = planner(Summarizer.None).always(msg(text = "Can you pick up the kids today? $long1"))
        assertEquals("Rahul sent a long message: Can you pick up the kids today…and more. Want me to read it all?", plan.text)
    }

    @Test
    fun theHeuristicCutsALongFirstSentenceAtFifteenWords() = runTest {
        val plan = planner().always(msg(text = long1))
        assertEquals(
            "Rahul sent a long message: I was thinking we could all meet this weekend at the lake house and then…and more. Want me to read it all?",
            plan.text,
        )
    }

    @Test
    fun aSlowThinkerFallsBackToTheHeuristicAfterTwoSeconds() = runTest {
        val slow = FakeSummarizer("too late", delayMillis = 5_000)
        val plan = planner(slow).always(msg(text = long1))
        assertEquals(2_000L, testScheduler.currentTime)
        assertTrue(plan.text.contains("…and more. Want me to read it all?"))
        assertFalse(plan.text.contains("too late"))
    }

    @Test
    fun aThinkerThatFailsOrSaysNothingUsableFallsBack() = runTest {
        for (summarizer in listOf(FakeSummarizer(failWith = IllegalStateException("model gone")), FakeSummarizer(answer = null), FakeSummarizer(answer = "🙂"), FakeSummarizer(answer = "  "))) {
            val plan = planner(summarizer).always(msg(text = long1))
            assertTrue(plan.text, plan.text.endsWith("…and more. Want me to read it all?"))
        }
    }

    @Test
    fun aSummaryLongerThanFifteenWordsIsCut() = runTest {
        val s = FakeSummarizer((1..30).joinToString(" ") { "word$it" })
        val text = planner(s).always(msg(text = long1)).text
        assertTrue(text, text.startsWith("Rahul sent a long message about word1 word2"))
        assertTrue(text, text.contains("word15. Want me to read it all?"))
        assertFalse(text.contains("word16"))
    }

    @Test
    fun theSummarizerOnlyEverSeesCleanedTextOfAReasonableSize() = runTest {
        val s = FakeSummarizer()
        planner(s).always(msg(text = "$long1 https://example.com/a 😀 " + "more words ".repeat(300)))
        assertTrue(s.inputs.single().length <= Brevity.MAX_SUMMARY_INPUT_CHARS)
        assertTrue(s.inputs.single().contains("a link to example.com"))
        assertFalse(s.inputs.single().contains("😀"))
    }

    @Test
    fun aMessageJustUnderTheLimitIsReadWhole() = runTest {
        val text = (1..25).joinToString(" ") { "w$it" }
        val plan = planner(FakeSummarizer()).always(msg(text = text))
        assertEquals("Rahul on WhatsApp says: $text", plan.text)
        assertNull(plan.offer)
    }

    @Test
    fun aReallyHugeMessageIsCappedEvenWhenReadInFull() = runTest {
        val plan = planner(FakeSummarizer()).always(msg(text = "word ".repeat(1000)))
        val full = plan.offer!!.accept().text
        assertTrue(full.length < Brevity.MAX_READ_CHARS + 60)
        assertTrue(full.endsWith("…and more."))
    }

    // ---------------------------------------------------------------- a group

    private val family = listOf(
        msg(sender = "Mum", text = "dinner at eight?", title = "Family", key = "g"),
        msg(sender = "Priya", text = "I'll bring dessert", title = "Family", key = "g"),
        msg(sender = "Mum", text = "great", title = "Family", key = "g"),
        msg(sender = "Priya", text = "see you", title = "Family", key = "g"),
    )

    @Test
    fun aShortGroupChatIsReadDirectlyWhenEverythingIsRead() = runTest {
        val plan = planner().announce(family.take(2), MessageReadMode.ALWAYS)!!
        assertEquals("Family group: 2 new messages. Mum: dinner at eight? Priya: I'll bring dessert.", plan.text)
        assertNull(plan.offer)
    }

    @Test
    fun aLongGroupChatIsOnlyAnnouncedAndOffered() = runTest {
        val busy = listOf(
            msg(sender = "Mum", text = long1, title = "Family", key = "g"),
            msg(sender = "Priya", text = long2, title = "Family", key = "g"),
            msg(sender = "Mum", text = "great", title = "Family", key = "g"),
            msg(sender = "Priya", text = "see you", title = "Family", key = "g"),
        )
        val plan = planner(FakeSummarizer()).announce(busy, MessageReadMode.ALWAYS)!!
        assertEquals("Family group: 4 new messages, from Mum and Priya. Read them?", plan.text)
        val offer = plan.offer!!
        assertFalse(offer.echoGuard)
        assertTrue(offer.accepts("read them all"))
        val read = offer.accept()
        assertTrue(read.text.startsWith("Family group: 4 new messages. Mum: I was thinking"))
        assertEquals("g", read.focus?.key)
    }

    @Test
    fun askFirstOffersAGroupEvenWhenItIsShort() = runTest {
        val plan = planner().announce(family.take(2), MessageReadMode.ASK_FIRST)!!
        assertEquals("Family group: 2 new messages, from Mum and Priya. Read them?", plan.text)
        assertEquals("Family group: 2 new messages. Mum: dinner at eight? Priya: I'll bring dessert.", plan.offer!!.accept().text)
    }

    @Test
    fun senderOnlySaysWhoAndHowManyForAGroup() = runTest {
        val plan = planner().announce(family, MessageReadMode.SENDER_ONLY)!!
        assertEquals("Family group: 4 new messages, from Mum and Priya.", plan.text)
        assertNull(plan.offer)
    }

    @Test
    fun aGroupNamedGroupIsNotCalledGroupGroup() = runTest {
        val plan = planner().announce(family.map { it.copy(conversationTitle = "Family group") }, MessageReadMode.SENDER_ONLY)!!
        assertEquals("Family group: 4 new messages, from Mum and Priya.", plan.text)
        val chat = planner().announce(family.map { it.copy(conversationTitle = "Work chat") }, MessageReadMode.SENDER_ONLY)!!
        assertEquals("Work chat: 4 new messages, from Mum and Priya.", chat.text)
    }

    @Test
    fun aLongGroupHasItsSenderListShortened() = runTest {
        val people = listOf("Mum", "Priya", "Dad", "Anil", "Sita").map { msg(sender = it, text = "hi", title = "Family", key = "g") }
        assertEquals("Family group: 5 new messages, from Mum, Priya, Dad and 2 others.", planner().announce(people, MessageReadMode.SENDER_ONLY)!!.text)
    }

    // ---------------------------------------------------------------- several conversations

    private val twoChats = listOf(
        msg(sender = "Rahul", text = "where are you?", key = "r", conversation = "wa|rahul"),
        msg(sender = "Mum", text = "dinner at eight?", title = "Family", key = "g", conversation = "wa|family"),
        msg(sender = "Priya", text = "I'll bring dessert", title = "Family", key = "g", conversation = "wa|family"),
    )

    @Test
    fun severalConversationsAreNamedThenOffered() = runTest {
        val plan = planner().announce(twoChats, MessageReadMode.ALWAYS)!!
        assertEquals("New messages from Rahul and the Family group. Read them?", plan.text)
        assertNull("no guess about who a reply goes to", plan.focus)
        assertEquals(listOf("Rahul", "the Family group"), plan.ambiguous)
        val offer = plan.offer!!
        assertFalse(offer.echoGuard)
        val read = offer.accept()
        assertEquals(
            "Rahul on WhatsApp says: where are you? Family group: 2 new messages. Mum: dinner at eight? Priya: I'll bring dessert.",
            read.text,
        )
    }

    @Test
    fun severalConversationsAreOfferedInAskFirstAndOnlyNamedInSenderOnly() = runTest {
        assertEquals("New messages from Rahul and the Family group. Read them?", planner().announce(twoChats, MessageReadMode.ASK_FIRST)!!.text)
        val only = planner().announce(twoChats, MessageReadMode.SENDER_ONLY)!!
        assertEquals("New messages from Rahul and the Family group.", only.text)
        assertNull(only.offer)
    }

    @Test
    fun theSameNameInTwoAppsIsTwoConversations() = runTest {
        val plan = planner().announce(
            listOf(msg(sender = "Rahul", key = "a", app = "com.whatsapp"), msg(sender = "Rahul", key = "b", app = "org.telegram.messenger", label = "Telegram")),
            MessageReadMode.ALWAYS,
        )!!
        assertEquals("New messages from Rahul. Read them?", plan.text)
    }

    @Test
    fun nothingToSayGivesNoPlan() = runTest {
        assertNull(planner().announce(emptyList(), MessageReadMode.ALWAYS))
    }

    // ---------------------------------------------------------------- read my messages

    private fun chat(name: String, n: Int, at: Long, key: String = name, title: String? = null) =
        (1..n).map { msg(sender = name, text = "$name says $it", title = title, key = key, conversation = "wa|$name", at = at + it) }

    @Test
    fun readMyMessagesGoesNewestConversationFirstThreeAtATime() = runTest {
        val unread = chat("A", 1, 100) + chat("B", 1, 200) + chat("C", 1, 300) + chat("D", 1, 400) + chat("E", 1, 500)
        val first = planner().onDemand(unread, null)!!
        assertEquals(
            "E on WhatsApp says: E says 1 D on WhatsApp says: D says 1 C on WhatsApp says: C says 1 There are more. Keep going?",
            first.text,
        )
        val offer = first.offer!!
        assertTrue(offer.accepts("keep going"))
        assertTrue(offer.accepts("yes continue"))
        val second = offer.accept()
        assertEquals("B on WhatsApp says: B says 1 A on WhatsApp says: A says 1", second.text)
        assertNull(second.offer)
    }

    @Test
    fun readMyMessagesGroupsABurstPerConversation() = runTest {
        val plan = planner().onDemand(chat("Rahul", 3, 100), null)!!
        assertEquals("Rahul sent 3 messages: Rahul says 1. Rahul says 2. Rahul says 3.", plan.text)
        assertNull(plan.offer)
        assertEquals("Rahul", plan.focus?.sender)
    }

    @Test
    fun readMyMessagesWithTiedTimestampsKeepsArrivalOrder() = runTest {
        val unread = listOf(msg(sender = "A", conversation = "a", text = "one"), msg(sender = "B", conversation = "b", text = "two"))
        assertEquals("B on WhatsApp says: two A on WhatsApp says: one", planner().onDemand(unread, null)!!.text)
    }

    @Test
    fun readMyMessagesSummarisesALongOneAndOffersTheRest() = runTest {
        val unread = chat("A", 1, 100) + listOf(msg(sender = "Rahul", text = long1, key = "r", conversation = "wa|rahul", at = 200)) + chat("C", 1, 300)
        val plan = planner(FakeSummarizer("the weekend plan")).onDemand(unread, null)!!
        assertEquals(
            "C on WhatsApp says: C says 1 Rahul sent a long message about the weekend plan. A on WhatsApp says: A says 1 Want me to read it all?",
            plan.text,
        )
        val full = plan.offer!!.accept()
        assertTrue(full.text.startsWith("Rahul on WhatsApp says: I was thinking we could all meet"))
    }

    @Test
    fun aLongMessageAmongMoreConversationsKeepsPagingAfterItIsReadOrSkipped() = runTest {
        val unread = chat("A", 1, 100) + chat("B", 1, 200) + chat("C", 1, 300) +
            listOf(msg(sender = "Rahul", text = long1, key = "r", conversation = "wa|rahul", at = 400))
        val plan = planner(FakeSummarizer("the weekend plan")).onDemand(unread, null)!!
        assertTrue(plan.text.endsWith("Want me to read it all?"))
        val offer = plan.offer!!

        val read = offer.accept()
        assertTrue(read.text.endsWith("There are more. Keep going?"))
        assertNotNull(read.offer)

        val skipped = offer.decline!!()
        assertEquals("There are more. Keep going?", skipped.text)
        assertEquals("A on WhatsApp says: A says 1", skipped.offer!!.accept().text)
    }

    @Test
    fun readMyMessagesFromOnePerson() = runTest {
        val unread = chat("Rahul", 1, 100) + chat("Priya", 1, 200)
        assertEquals("Priya on WhatsApp says: Priya says 1", planner().onDemand(unread, "priya")!!.text)
        assertNull(planner().onDemand(unread, "Anil"))
    }

    @Test
    fun readMyMessagesInAGroupReadsTheLines() = runTest {
        val unread = family.take(2).map { it.copy(conversationId = "wa|family") }
        assertEquals("Family group: 2 new messages. Mum: dinner at eight? Priya: I'll bring dessert.", planner().onDemand(unread, null)!!.text)
    }

    @Test
    fun aVeryBusyThreadIsReadAsItsLatestMessages() = runTest {
        val busy = (1..9).map { msg(text = "m$it", conversation = "wa|rahul", at = 100L + it) }
        val plan = planner().onDemand(busy, null)!!
        assertEquals("Rahul sent 9 messages, the last 5: m5. m6. m7. m8. m9.", plan.text)
    }

    @Test
    fun againReadsASingleMessageWithoutTheQuestions() = runTest {
        val plan = planner().again(msg(text = long1))
        assertTrue(plan.text.startsWith("Rahul on WhatsApp says: I was thinking"))
        assertNull(plan.offer)
    }
}
