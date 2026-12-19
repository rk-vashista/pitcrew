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
        parser = NotificationParser(context, ownPackage = "dev.pitcrew.app") { "WhatsApp" }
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

    private fun parse(n: Notification, pkg: String = "com.whatsapp") = parser.parse(n, "key-$pkg", pkg, 1_000L)

    @Test
    fun messagingStyleOneToOne() {
        val style = NotificationCompat.MessagingStyle(me).addMessage("where are you?", 5_000L, person("Rahul"))
        val parsed = parse(builder().setStyle(style).addAction(replyAction()).build())!!

        assertEquals("Rahul", parsed.message.sender)
        assertNull(parsed.message.conversationTitle)
        assertEquals("where are you?", parsed.message.text)
        assertEquals("WhatsApp", parsed.message.appLabel)
        assertTrue(parsed.message.canReply)
        assertEquals(5_000L, parsed.message.timestampMillis)
        assertFalse(parsed.fromSelf)
    }

    @Test
    fun groupConversationKeepsTheTitleAndTheSender() {
        val style = NotificationCompat.MessagingStyle(me)
            .setConversationTitle("Family").setGroupConversation(true)
            .addMessage("dinner at 8?", 5_000L, person("Priya"))
        val parsed = parse(builder().setStyle(style).addAction(replyAction()).build())!!

        assertEquals("Priya", parsed.message.sender)
        assertEquals("Family", parsed.message.conversationTitle)
    }

    @Test
    fun consecutiveMessagesFromOnePersonAreJoinedButTheLatestIsAnnouncedAlone() {
        val rahul = person("Rahul")
        val style = NotificationCompat.MessagingStyle(me)
            .addMessage("hey", 1_000L, rahul).addMessage("are you there", 2_000L, rahul).addMessage("call me", 3_000L, rahul)
        val parsed = parse(builder().setStyle(style).addAction(replyAction()).build())!!

        assertEquals("hey. are you there. call me", parsed.message.text)
        assertEquals("call me", parsed.latest.text)
    }

    @Test
    fun aReplyFromTheUserMakesTheConversationReadAndIsFlagged() {
        val style = NotificationCompat.MessagingStyle(me)
            .addMessage("where are you?", 1_000L, person("Rahul")).addMessage("ten minutes", 2_000L, me)
        val parsed = parse(builder().setStyle(style).addAction(replyAction()).build())!!
        assertTrue(parsed.fromSelf)
    }

    @Test
    fun equalTimestampsLetTheLaterMessageWin() {
        val style = NotificationCompat.MessagingStyle(me)
            .addMessage("where are you?", 1_000L, person("Rahul")).addMessage("ten minutes", 1_000L, me)
        assertTrue(parse(builder().setStyle(style).addAction(replyAction()).build())!!.fromSelf)
        val other = NotificationCompat.MessagingStyle(me)
            .addMessage("ten minutes", 1_000L, me).addMessage("where are you?", 1_000L, person("Rahul"))
        assertFalse(parse(builder().setStyle(other).addAction(replyAction()).build())!!.fromSelf)
    }

    @Test
    fun theReplyActionIsFoundWithAndWithoutTheSemanticFlag() {
        val style = NotificationCompat.MessagingStyle(me).addMessage("hi", 1L, person("Rahul"))
        assertTrue(parse(builder().setStyle(style).addAction(replyAction(semantic = false)).build())!!.message.canReply)
        assertFalse(parse(builder().setStyle(style).build())!!.message.canReply)
    }

    @Test
    fun fallsBackToTitleAndTextForACategoryMessageWithoutMessagingStyle() {
        val n = builder().setCategory(NotificationCompat.CATEGORY_MESSAGE).setContentTitle("Mum").setContentText("Call me").build()
        val parsed = parse(n, pkg = "com.example.sms")!!
        assertEquals("Mum", parsed.message.sender)
        assertEquals("Call me", parsed.message.text)
        assertEquals(1_000L, parsed.message.timestampMillis)
    }

    @Test
    fun ignoresWhatIsNotAMessage() {
        assertNull(parse(builder().setContentTitle("Downloading").setContentText("50%").build()))
        assertNull(parse(builder().setCategory(NotificationCompat.CATEGORY_EMAIL).setContentTitle("x").build()))
    }

    @Test
    fun ignoresGroupSummaries() {
        val style = NotificationCompat.MessagingStyle(me).addMessage("hi", 1L, person("Rahul"))
        val summary = builder().setStyle(style).setGroup("chats").setGroupSummary(true).build()
        assertNull(parse(summary))
    }

    @Test
    fun ignoresPitcrewsOwnSessionNotificationButAcceptsItsTestChannel() {
        val own = NotificationParser(context, ownPackage = context.packageName) { "Pitcrew" }
        val style = NotificationCompat.MessagingStyle(me).addMessage("hi", 1L, person("Rahul"))
        val session = builder("pitcrew_session").setStyle(style).setCategory(NotificationCompat.CATEGORY_MESSAGE).build()
        assertNull(own.parse(session, "k", context.packageName, 1L))

        val test = builder(NotificationParser.TEST_CHANNEL_ID).setStyle(style).addAction(replyAction()).build()
        assertNotNull(own.parse(test, "k", context.packageName, 1L))
    }

    @Test
    fun redactedContentBecomesEmptyText() {
        val style = NotificationCompat.MessagingStyle(me).addMessage("Sensitive notification content hidden", 1L, person("Bank"))
        val parsed = parse(builder().setStyle(style).build())!!
        assertEquals("", parsed.message.text)
        assertEquals("Bank", parsed.message.sender)
    }
}
