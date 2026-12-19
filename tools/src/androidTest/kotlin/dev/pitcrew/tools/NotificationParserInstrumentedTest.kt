package dev.pitcrew.tools

import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.Person
import androidx.core.app.RemoteInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.pitcrew.tools.notifications.AnnouncePolicy
import dev.pitcrew.tools.notifications.NotificationParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Parses real [Notification] objects built with the support library, on a device. Needs no listener access. */
@RunWith(AndroidJUnit4::class)
class NotificationParserInstrumentedTest {
    private lateinit var context: Context
    private lateinit var parser: NotificationParser

    @Before
    fun setUp() {
        context = InstrumentationRegistry.getInstrumentation().targetContext
        parser = NotificationParser(context) { "WhatsApp" }
    }

    private val me = Person.Builder().setName("You").setKey("me").build()
    private fun person(name: String) = Person.Builder().setName(name).setKey("p-$name").build()

    private fun replyAction(semantic: Boolean = true): NotificationCompat.Action {
        val pending = PendingIntent.getBroadcast(
            context, 1, Intent("dev.pitcrew.test.REPLY").setPackage(context.packageName),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
        )
        val builder = NotificationCompat.Action.Builder(0, "Reply", pending)
            .addRemoteInput(RemoteInput.Builder("reply").setLabel("Reply").build())
        if (semantic) builder.setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_REPLY)
        return builder.build()
    }

    private fun builder(channel: String = "chat") = NotificationCompat.Builder(context, channel)
        .setSmallIcon(android.R.drawable.stat_notify_chat)

    private fun parse(n: Notification, pkg: String = "com.whatsapp", importance: Int? = null) =
        parser.parse(n, "key-$pkg", pkg, 1_000L, importance).facts

    @Test
    fun messagingStyleOneToOne() {
        val style = NotificationCompat.MessagingStyle(me).addMessage("where are you?", 5_000L, person("Rahul"))
        val f = parse(builder().setStyle(style).addAction(replyAction()).build())

        val m = f.messages.single()
        assertEquals("Rahul", m.senderName)
        assertEquals("where are you?", m.text)
        assertEquals(5_000L, m.timestamp)
        assertFalse(m.fromSelf)
        assertNull(f.conversationTitle)
        assertEquals("WhatsApp", f.appLabel)
        assertTrue(f.hasMessagingStyle)
        assertTrue(f.hasReplyAction)
    }

    @Test
    fun groupConversationKeepsTheTitleAndTheSender() {
        val style = NotificationCompat.MessagingStyle(me)
            .setConversationTitle("Family").setGroupConversation(true)
            .addMessage("dinner at 8?", 5_000L, person("Priya"))
        val f = parse(builder().setStyle(style).addAction(replyAction()).build())

        assertEquals("Priya", f.messages.single().senderName)
        assertEquals("Family", f.conversationTitle)
        assertEquals("com.whatsapp|Family", f.conversationKey)
    }

    @Test
    fun everyMessageOfTheThreadIsListedOldestFirstAndTheUsersOwnAreFlagged() {
        val rahul = person("Rahul")
        val style = NotificationCompat.MessagingStyle(me)
            .addMessage("hey", 1_000L, rahul).addMessage("ten minutes", 2_000L, me).addMessage("call me", 3_000L, rahul)
        val f = parse(builder().setStyle(style).addAction(replyAction()).build())

        assertEquals(listOf("hey", "ten minutes", "call me"), f.messages.map { it.text })
        assertEquals(listOf(false, true, false), f.messages.map { it.fromSelf })
    }

    @Test
    fun theReplyActionIsFoundWithAndWithoutTheSemanticFlag() {
        val style = NotificationCompat.MessagingStyle(me).addMessage("hi", 1L, person("Rahul"))
        assertTrue(parse(builder().setStyle(style).addAction(replyAction(semantic = false)).build()).hasReplyAction)
        assertFalse(parse(builder().setStyle(style).build()).hasReplyAction)
    }

    @Test
    fun fallsBackToTitleAndTextForACategoryMessageWithoutMessagingStyle() {
        val n = builder().setCategory(NotificationCompat.CATEGORY_MESSAGE).setContentTitle("Mum").setContentText("Call me").build()
        val f = parse(n, pkg = "com.example.sms")
        val m = f.messages.single()
        assertEquals("Mum", m.senderName)
        assertEquals("Call me", m.text)
        assertFalse(f.hasMessagingStyle)
        assertEquals(NotificationCompat.CATEGORY_MESSAGE, f.category)
    }

    @Test
    fun flagsAndImportanceReachThePolicy() {
        val style = NotificationCompat.MessagingStyle(me).addMessage("hi", 1L, person("Rahul"))
        val summary = parse(builder().setStyle(style).setGroup("chats").setGroupSummary(true).build(), importance = 2)
        assertTrue(summary.isGroupSummary)
        assertEquals(2, summary.importance)
        val ongoing = parse(builder().setOngoing(true).setContentTitle("Trip").setContentText("3 min").build())
        assertTrue(ongoing.isOngoing)
        assertFalse(ongoing.hasMessagingStyle)
    }

    @Test
    fun theTestChannelIsReportedSoThePolicyCanAcceptPitcrewsOwnFakeMessages() {
        val style = NotificationCompat.MessagingStyle(me).addMessage("hi", 1L, person("Rahul"))
        val f = parse(builder(AnnouncePolicy.TEST_CHANNEL_ID).setStyle(style).addAction(replyAction()).build(), pkg = context.packageName)
        assertEquals(AnnouncePolicy.TEST_CHANNEL_ID, f.channelId)
        assertEquals(AnnouncePolicy.Verdict.Accept, AnnouncePolicy(ownPackage = { context.packageName }).evaluate(f))
    }
}
