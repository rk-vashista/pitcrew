package dev.pitcrew.tools.notifications

import dev.pitcrew.core.tools.FailureReason
import dev.pitcrew.core.tools.IncomingMessage
import dev.pitcrew.core.tools.ToolResult
import dev.pitcrew.tools.messages.MessagesToolImpl
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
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

    private fun parsed(
        key: String = "k",
        sender: String = "Rahul",
        text: String = "hi",
        at: Long = 1L,
        signature: String = "$at:$text",
        fromSelf: Boolean = false,
        reply: ReplyChannel? = null,
        read: ReadChannel? = null,
    ): ParsedMessage {
        val m = IncomingMessage(key, "com.whatsapp", "WhatsApp", sender, null, text, at, canReply = reply != null)
        return ParsedMessage(m, m, signature, fromSelf, reply, read)
    }

    @Test
    fun aNewMessageIsAnnouncedOnce() = runTest {
        val store = MessageStore()
        val seen = mutableListOf<IncomingMessage>()
        val job = launch(UnconfinedTestDispatcher(testScheduler)) { store.incoming.toList(seen) }

        store.onPosted(parsed(text = "hello"))
        store.onPosted(parsed(text = "hello")) // the app re-posts the same notification
        store.onPosted(parsed(text = "hello"))

        assertEquals(listOf("hello"), seen.map { it.text })
        job.cancel()
    }

    @Test
    fun anUpdatedConversationAnnouncesTheNewMessageOnly() = runTest {
        val store = MessageStore()
        val seen = mutableListOf<IncomingMessage>()
        val job = launch(UnconfinedTestDispatcher(testScheduler)) { store.incoming.toList(seen) }

        store.onPosted(parsed(text = "one", at = 1))
        store.onPosted(parsed(text = "two", at = 2))

        assertEquals(listOf("one", "two"), seen.map { it.text })
        assertEquals(1, store.unread().size)
        job.cancel()
    }

    @Test
    fun theSnapshotAtConnectionIsNotAnnounced() = runTest {
        val store = MessageStore()
        val seen = mutableListOf<IncomingMessage>()
        val job = launch(UnconfinedTestDispatcher(testScheduler)) { store.incoming.toList(seen) }

        store.replaceAll(listOf(parsed(key = "a", text = "old"), parsed(key = "b", text = "older")))

        assertTrue(seen.isEmpty())
        assertEquals(2, store.unread().size)
        // Re-posting the same content after connecting is still a duplicate.
        store.onPosted(parsed(key = "a", text = "old"))
        assertTrue(seen.isEmpty())
        job.cancel()
    }

    @Test
    fun theUsersOwnMessageClearsTheConversationAndIsNotAnnounced() = runTest {
        val store = MessageStore()
        val seen = mutableListOf<IncomingMessage>()
        val job = launch(UnconfinedTestDispatcher(testScheduler)) { store.incoming.toList(seen) }

        store.onPosted(parsed(text = "where are you?"))
        store.onPosted(parsed(text = "on my way", at = 2, fromSelf = true))

        assertEquals(listOf("where are you?"), seen.map { it.text })
        assertTrue(store.unread().isEmpty())
        job.cancel()
    }

    @Test
    fun removedNotificationsLeaveTheUnreadList() {
        val store = MessageStore()
        store.onPosted(parsed(key = "a"))
        store.onPosted(parsed(key = "b", at = 2))
        store.onRemoved("a")
        assertEquals(listOf("b"), store.unread().map { it.key })
    }

    @Test
    fun unreadIsOldestFirst() {
        val store = MessageStore()
        store.onPosted(parsed(key = "late", at = 9))
        store.onPosted(parsed(key = "early", at = 3))
        assertEquals(listOf("early", "late"), store.unread().map { it.key })
    }

    @Test
    fun replyGoesThroughTheChannelWithTheExactText() = runTest {
        val store = MessageStore()
        val channel = Recorder()
        store.onPosted(parsed(key = "k", reply = channel))
        val tool = MessagesToolImpl(store) { true }

        val result = tool.reply("k", "I'm ten minutes away")

        assertEquals(ToolResult.Success, result)
        assertEquals(listOf("I'm ten minutes away"), channel.sent)
    }

    @Test
    fun replyWithoutAccessOrAReplyActionOrAMessageFailsClearly() = runTest {
        val store = MessageStore()
        store.onPosted(parsed(key = "plain", reply = null))
        store.onPosted(parsed(key = "k", reply = Recorder()))

        fun reason(result: ToolResult) = (result as ToolResult.Failure).reason

        assertEquals(FailureReason.PERMISSION_MISSING, reason(MessagesToolImpl(store) { false }.reply("k", "x")))
        val tool = MessagesToolImpl(store) { true }
        assertEquals(FailureReason.NOT_SUPPORTED, reason(tool.reply("plain", "x")))
        assertEquals(FailureReason.NOT_FOUND, reason(tool.reply("gone", "x")))
        assertEquals(FailureReason.FAILED, reason(tool.reply("k", "   ")))
    }

    @Test
    fun aCancelledPendingIntentIsAFailureNotACrash() = runTest {
        val store = MessageStore()
        store.onPosted(parsed(key = "k", reply = Recorder().apply { problem = "cancelled" }))
        val result = MessagesToolImpl(store) { true }.reply("k", "hi")
        assertEquals(FailureReason.FAILED, (result as ToolResult.Failure).reason)
    }

    @Test
    fun noAccessMeansNoUnreadMessages() = runTest {
        val store = MessageStore()
        store.onPosted(parsed())
        assertTrue(MessagesToolImpl(store) { false }.unread().isEmpty())
        assertEquals(1, MessagesToolImpl(store) { true }.unread().size)
    }

    @Test
    fun markReadUsesTheAppsAction() = runTest {
        val store = MessageStore()
        var marked = 0
        store.onPosted(parsed(key = "k", read = ReadChannel { marked++; null }))
        store.onPosted(parsed(key = "n", at = 2))
        val tool = MessagesToolImpl(store) { true }

        assertEquals(ToolResult.Success, tool.markRead("k"))
        assertEquals(1, marked)
        assertEquals(FailureReason.NOT_SUPPORTED, (tool.markRead("n") as ToolResult.Failure).reason)
    }
}
