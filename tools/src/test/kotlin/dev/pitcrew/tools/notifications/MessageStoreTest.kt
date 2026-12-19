package dev.pitcrew.tools.notifications

import dev.pitcrew.core.tools.FailureReason
import dev.pitcrew.core.tools.IncomingMessage
import dev.pitcrew.core.tools.ToolResult
import dev.pitcrew.tools.messages.MessagesToolImpl
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class MessageStoreTest {
    private class Recorder : ReplyChannel {
        val sent = mutableListOf<String>()
        var problem: String? = null
        override fun send(text: String): String? {
            sent += text
            return problem
        }
    }

    private fun newStore() = MessageStore(AnnouncePolicy(ownPackage = { "dev.pitcrew.app" }))

    private class Watch(val seen: MutableList<IncomingMessage>, val job: Job) {
        val texts get() = seen.map { it.text }
    }

    private fun TestScope.watch(store: MessageStore): Watch {
        val seen = mutableListOf<IncomingMessage>()
        return Watch(seen, launch(UnconfinedTestDispatcher(testScheduler)) { store.incoming.toList(seen) })
    }

    private fun post(store: MessageStore, f: NotificationFacts, reply: ReplyChannel? = null, read: ReadChannel? = null) =
        store.onPosted(parsed(f, reply, read))

    // ---------------------------------------------------------------- only what is new

    @Test
    fun aNewMessageIsAnnouncedOnce() = runTest {
        val store = newStore()
        val w = watch(store)

        val f = facts(messages = listOf(raw("hello", 1)))
        post(store, f)
        post(store, f) // the app re-posts the same notification
        post(store, f)

        assertEquals(listOf("hello"), w.texts)
        w.job.cancel()
    }

    @Test
    fun anUpdatedNotificationAnnouncesOnlyWhatIsNew() = runTest {
        val store = newStore()
        val w = watch(store)

        post(store, facts(messages = listOf(raw("one", 1))))
        post(store, facts(messages = listOf(raw("one", 1), raw("two", 2))))
        post(store, facts(messages = listOf(raw("one", 1), raw("two", 2), raw("three", 3), raw("four", 4))))

        assertEquals(listOf("one", "two", "three", "four"), w.texts)
        assertEquals(listOf("one", "two", "three", "four"), store.unread().map { it.text })
        w.job.cancel()
    }

    @Test
    fun anAppThatPostsOneNotificationPerMessageAnnouncesEachOnce() = runTest {
        val store = newStore()
        val w = watch(store)

        post(store, facts(key = "n1", messages = listOf(raw("one", 1))))
        post(store, facts(key = "n2", messages = listOf(raw("two", 2))))
        post(store, facts(key = "n3", messages = listOf(raw("one", 1), raw("two", 2), raw("three", 3))))

        assertEquals(listOf("one", "two", "three"), w.texts)
        // "Read my messages" does not hear the repeated history twice either.
        assertEquals(listOf("one", "two", "three"), store.unread().map { it.text })
        assertEquals(setOf("n1", "n2", "n3"), w.seen.map { it.key }.toSet())
        w.job.cancel()
    }

    @Test
    fun everyMessageCarriesItsConversationAndReplyKey() = runTest {
        val store = newStore()
        val w = watch(store)
        post(store, facts(key = "k9", conversation = "com.whatsapp|family", group = "Family", messages = listOf(raw("a", 1, "Mum"), raw("b", 2, "Priya"))))

        assertEquals(listOf("Mum", "Priya"), w.seen.map { it.sender })
        assertTrue(w.seen.all { it.key == "k9" && it.conversationTitle == "Family" && it.conversationId == "com.whatsapp|family" && it.canReply })
        w.job.cancel()
    }

    @Test
    fun theSnapshotAtConnectionIsNotAnnounced() = runTest {
        val store = newStore()
        val w = watch(store)

        store.replaceAll(
            listOf(
                parsed(facts(key = "a", messages = listOf(raw("old", 1)))),
                parsed(facts(key = "b", conversation = "com.whatsapp|priya", messages = listOf(raw("older", 1, "Priya")))),
            ),
        )

        assertTrue(w.seen.isEmpty())
        assertEquals(2, store.unread().size)
        // Re-posting the same content after connecting is still a duplicate, and a new message is announced alone.
        post(store, facts(key = "a", messages = listOf(raw("old", 1))))
        assertTrue(w.seen.isEmpty())
        post(store, facts(key = "a", messages = listOf(raw("old", 1), raw("new", 2))))
        assertEquals(listOf("new"), w.texts)
        w.job.cancel()
    }

    @Test
    fun theUsersOwnReplyIsNotAnnouncedAndTheThreadIsNotReadAgainAfterIt() = runTest {
        val store = newStore()
        val w = watch(store)

        post(store, facts(messages = listOf(raw("where are you?", 1))))
        post(store, facts(messages = listOf(raw("where are you?", 1), self("on my way", 2))))
        assertEquals(listOf("where are you?"), w.texts)
        assertTrue(store.unread().isEmpty())

        post(store, facts(messages = listOf(raw("where are you?", 1), self("on my way", 2), raw("ok", 3))))
        assertEquals(listOf("where are you?", "ok"), w.texts)
        assertEquals(listOf("ok"), store.unread().map { it.text })
        w.job.cancel()
    }

    @Test
    fun aDismissedNotificationClearsItsStateSoItsLeavesTheUnreadListAndForgetsTheThread() = runTest {
        val store = newStore()
        val w = watch(store)
        post(store, facts(key = "a", messages = listOf(raw("hi", 1))))
        store.onRemoved("a")
        assertTrue(store.unread().isEmpty())

        post(store, facts(key = "a", messages = listOf(raw("hi", 1))))
        assertEquals(listOf("hi", "hi"), w.texts)
        w.job.cancel()
    }

    @Test
    fun removingOneOfTwoNotificationsKeepsTheOther() {
        val store = newStore()
        post(store, facts(key = "a", messages = listOf(raw("one", 1))))
        post(store, facts(key = "b", conversation = "com.whatsapp|priya", messages = listOf(raw("two", 2, "Priya"))))
        store.onRemoved("a")
        assertEquals(listOf("b"), store.unread().map { it.key })
    }

    // ---------------------------------------------------------------- what is filtered out

    @Test
    fun nothingThePolicyRejectsIsAnnouncedOrKept() = runTest {
        val store = newStore()
        val w = watch(store)

        post(store, facts(key = "promo", pkg = "com.shop.app", category = "promo", style = false, replyAction = false, messages = listOf(raw("50% off", 1, "Shop"))))
        post(store, facts(key = "ride", pkg = "com.ride.app", category = "progress", style = false, replyAction = false, ongoing = true, messages = listOf(raw("Arriving in 3 min", 1, "Ride"))))
        post(store, facts(key = "summary", summary = true, messages = listOf(raw("5 new messages", 1))))
        post(store, facts(key = "silent", importance = 2, messages = listOf(raw("muted chat", 1))))
        post(store, facts(key = "own", pkg = "dev.pitcrew.app", channel = "pitcrew_session", messages = listOf(raw("Listening", 1, "Pitcrew"))))

        assertTrue(w.seen.isEmpty())
        assertTrue(store.unread().isEmpty())
        w.job.cancel()
    }

    @Test
    fun theDebugFakeMessageChannelIsAnnounced() = runTest {
        val store = newStore()
        val w = watch(store)
        post(store, facts(pkg = "dev.pitcrew.app", channel = AnnouncePolicy.TEST_CHANNEL_ID, messages = listOf(raw("test", 1))))
        assertEquals(listOf("test"), w.texts)
        w.job.cancel()
    }

    @Test
    fun aVerificationCodeIsNeitherAnnouncedNorReadOnDemand() = runTest {
        val store = newStore()
        val w = watch(store)

        post(store, facts(pkg = "com.google.android.apps.messaging", messages = listOf(raw("Your verification code is 482913", 1, "Bank"))))
        post(store, facts(key = "red", messages = listOf(raw("Sensitive notification content hidden", 1, "Bank"))))

        assertTrue(w.seen.isEmpty())
        assertTrue(store.unread().isEmpty())
        w.job.cancel()
    }

    @Test
    fun placeholdersAreSkippedButARealMessageNextToOneIsRead() = runTest {
        val store = newStore()
        val w = watch(store)
        post(store, facts(messages = listOf(raw("Checking for new messages", 1), raw("lunch?", 2))))
        assertEquals(listOf("lunch?"), w.texts)
        w.job.cancel()
    }

    @Test
    fun aNotificationThatBecomesIgnorableLeavesTheStore() {
        val store = newStore()
        post(store, facts(key = "a", messages = listOf(raw("hi", 1))))
        post(store, facts(key = "a", ongoing = true, messages = listOf(raw("hi", 1))))
        assertTrue(store.unread().isEmpty())
        assertFalse(store.has("a"))
    }

    // ---------------------------------------------------------------- unread

    @Test
    fun unreadIsOldestFirstAndOnePerMessage() {
        val store = newStore()
        post(store, facts(key = "late", conversation = "c1", messages = listOf(raw("late", 9))))
        post(store, facts(key = "early", conversation = "c2", messages = listOf(raw("e1", 3, "Priya"), raw("e2", 4, "Priya"))))
        assertEquals(listOf("e1", "e2", "late"), store.unread().map { it.text })
        assertEquals(listOf("early", "early", "late"), store.unread().map { it.key })
    }

    @Test
    fun unreadOfAHugeThreadIsTheNewestMessages() {
        val store = newStore()
        post(store, facts(messages = (1..30).map { raw("m$it", it.toLong()) }))
        assertEquals((21..30).map { "m$it" }, store.unread().map { it.text })
    }

    // ---------------------------------------------------------------- the tool

    @Test
    fun replyGoesThroughTheChannelWithTheExactText() = runTest {
        val store = newStore()
        val channel = Recorder()
        post(store, facts(key = "k"), reply = channel)
        val tool = MessagesToolImpl(store) { true }

        val result = tool.reply("k", "I'm ten minutes away")

        assertEquals(ToolResult.Success, result)
        assertEquals(listOf("I'm ten minutes away"), channel.sent)
    }

    @Test
    fun replyWithoutAccessOrAReplyActionOrAMessageFailsClearly() = runTest {
        val store = newStore()
        post(store, facts(key = "plain", replyAction = false), reply = null)
        post(store, facts(key = "k", conversation = "c2"), reply = Recorder())

        fun reason(result: ToolResult) = (result as ToolResult.Failure).reason

        assertEquals(FailureReason.PERMISSION_MISSING, reason(MessagesToolImpl(store) { false }.reply("k", "x")))
        val tool = MessagesToolImpl(store) { true }
        assertEquals(FailureReason.NOT_SUPPORTED, reason(tool.reply("plain", "x")))
        assertEquals(FailureReason.NOT_FOUND, reason(tool.reply("gone", "x")))
        assertEquals(FailureReason.FAILED, reason(tool.reply("k", "   ")))
    }

    @Test
    fun aCancelledPendingIntentIsAFailureNotACrash() = runTest {
        val store = newStore()
        post(store, facts(key = "k"), reply = Recorder().apply { problem = "cancelled" })
        val result = MessagesToolImpl(store) { true }.reply("k", "hi")
        assertEquals(FailureReason.FAILED, (result as ToolResult.Failure).reason)
    }

    @Test
    fun noAccessMeansNoUnreadMessages() = runTest {
        val store = newStore()
        post(store, facts())
        assertTrue(MessagesToolImpl(store) { false }.unread().isEmpty())
        assertEquals(1, MessagesToolImpl(store) { true }.unread().size)
    }

    @Test
    fun isShowingFollowsTheNotification() = runTest {
        val store = newStore()
        post(store, facts(key = "k"))
        val tool = MessagesToolImpl(store) { true }
        assertTrue(tool.isShowing("k"))
        store.onRemoved("k")
        assertFalse(tool.isShowing("k"))
    }

    @Test
    fun markReadUsesTheAppsAction() = runTest {
        val store = newStore()
        var marked = 0
        post(store, facts(key = "k"), read = ReadChannel { marked++; null })
        post(store, facts(key = "n", conversation = "c2", messages = listOf(raw("x", 2, "Priya"))))
        val tool = MessagesToolImpl(store) { true }

        assertEquals(ToolResult.Success, tool.markRead("k"))
        assertEquals(1, marked)
        assertEquals(FailureReason.NOT_SUPPORTED, (tool.markRead("n") as ToolResult.Failure).reason)
    }
}
