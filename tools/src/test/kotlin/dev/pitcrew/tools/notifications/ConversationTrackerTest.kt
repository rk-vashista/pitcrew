package dev.pitcrew.tools.notifications

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ConversationTrackerTest {
    private val conv = "com.whatsapp|rahul"

    private fun ConversationTracker.texts(key: String, vararg messages: RawMessage, announce: Boolean = true) =
        observe(conv, key, messages.toList(), announce).map { it.text }

    @Test
    fun aFirstMessageIsNew() {
        assertEquals(listOf("hi"), ConversationTracker().texts("a", raw("hi", 1)))
    }

    @Test
    fun anUpdatedNotificationYieldsOnlyTheNewMessage() {
        val t = ConversationTracker()
        assertEquals(listOf("one"), t.texts("a", raw("one", 1)))
        assertEquals(listOf("two"), t.texts("a", raw("one", 1), raw("two", 2)))
        assertEquals(listOf("three"), t.texts("a", raw("one", 1), raw("two", 2), raw("three", 3)))
    }

    @Test
    fun repostingTheSameNotificationYieldsNothing() {
        val t = ConversationTracker()
        t.texts("a", raw("one", 1), raw("two", 2))
        assertTrue(t.texts("a", raw("one", 1), raw("two", 2)).isEmpty())
        assertTrue(t.texts("a", raw("one", 1), raw("two", 2)).isEmpty())
    }

    @Test
    fun anAppThatPostsOneNotificationPerMessageIsFollowedAcrossKeys() {
        val t = ConversationTracker()
        assertEquals(listOf("one"), t.texts("n1", raw("one", 1)))
        assertEquals(listOf("two"), t.texts("n2", raw("two", 2)))
        // The third notification repeats the thread, as some apps do: only its new message is announced.
        assertEquals(listOf("three"), t.texts("n3", raw("one", 1), raw("two", 2), raw("three", 3)))
    }

    @Test
    fun aBatchInOneUpdateIsAllNewOldestFirst() {
        val t = ConversationTracker()
        t.texts("a", raw("one", 1))
        assertEquals(listOf("two", "three", "four"), t.texts("a", raw("one", 1), raw("four", 4), raw("two", 2), raw("three", 3)))
    }

    @Test
    fun firstSightOfANotificationThatCarriesHistoryAnnouncesWhatFollowsTheUsersLastReply() {
        val t = ConversationTracker()
        val messages = arrayOf(raw("old question", 1), self("old answer", 2), raw("new one", 3), raw("new two", 4))
        assertEquals(listOf("new one", "new two"), t.texts("a", *messages))
    }

    @Test
    fun theSnapshotAtConnectionIsRememberedButNotAnnounced() {
        val t = ConversationTracker()
        assertTrue(t.texts("a", raw("one", 1), raw("two", 2), announce = false).isEmpty())
        assertTrue(t.texts("a", raw("one", 1), raw("two", 2)).isEmpty())
        assertEquals(listOf("three"), t.texts("a", raw("one", 1), raw("two", 2), raw("three", 3)))
    }

    @Test
    fun theUsersOwnReplyKeepsTheMemoryAndIsNeverAnnounced() {
        val t = ConversationTracker()
        t.texts("a", raw("where are you?", 1))
        assertTrue(t.texts("a", raw("where are you?", 1), self("ten minutes", 2)).isEmpty())
        // The next update still carries the old thread: none of it is read again.
        assertEquals(listOf("ok"), t.texts("a", raw("where are you?", 1), self("ten minutes", 2), raw("ok", 3)))
    }

    @Test
    fun aRollingListThatDropsTheOldestMessagesDoesNotReplayThem() {
        val t = ConversationTracker()
        t.texts("a", raw("m1", 1), raw("m2", 2), raw("m3", 3))
        assertEquals(listOf("m4"), t.texts("a", raw("m2", 2), raw("m3", 3), raw("m4", 4)))
        // And a list that has rolled so far that only a single message is left.
        assertEquals(listOf("m5"), t.texts("a", raw("m5", 5)))
    }

    @Test
    fun anOlderMessageThatShowsUpLateIsNotAnnounced() {
        val t = ConversationTracker()
        t.texts("a", raw("m2", 2), raw("m3", 3))
        assertTrue(t.texts("a", raw("m1", 1), raw("m2", 2), raw("m3", 3)).isEmpty())
    }

    @Test
    fun equalTimestampsAreToldApartByTheirText() {
        val t = ConversationTracker()
        assertEquals(listOf("a", "b"), t.texts("n", raw("a", 5), raw("b", 5)))
        assertEquals(listOf("c"), t.texts("n", raw("a", 5), raw("b", 5), raw("c", 5)))
        assertTrue(t.texts("n", raw("a", 5), raw("b", 5), raw("c", 5)).isEmpty())
    }

    @Test
    fun messagesWithoutATimestampAreJudgedByTheirHash() {
        val t = ConversationTracker()
        assertEquals(listOf("a", "b"), t.texts("n", raw("a", 0), raw("b", 0)))
        assertEquals(listOf("c"), t.texts("n", raw("a", 0), raw("b", 0), raw("c", 0)))
    }

    @Test
    fun theSameTextFromAnotherSenderOrAtAnotherTimeIsADifferentMessage() {
        val t = ConversationTracker()
        assertEquals(listOf("ok"), t.texts("n", raw("ok", 1, sender = "Rahul")))
        assertEquals(listOf("ok"), t.texts("n", raw("ok", 1, sender = "Rahul"), raw("ok", 2, sender = "Rahul")))
        assertEquals(listOf("ok"), t.texts("n", raw("ok", 2, sender = "Rahul"), raw("ok", 2, sender = "Priya")))
    }

    @Test
    fun dismissingTheLastNotificationClearsTheConversation() {
        val t = ConversationTracker()
        t.texts("a", raw("one", 1))
        t.onRemoved("a")
        // Gone means gone: the same message arriving again is new.
        assertEquals(listOf("one"), t.texts("a", raw("one", 1)))
    }

    @Test
    fun dismissingOneOfSeveralNotificationsOfAChatKeepsTheMemory() {
        val t = ConversationTracker()
        t.texts("n1", raw("one", 1))
        t.texts("n2", raw("two", 2))
        t.onRemoved("n1")
        assertTrue(t.texts("n2", raw("one", 1), raw("two", 2)).isEmpty())
    }

    @Test
    fun conversationsDoNotShareMemory() {
        val t = ConversationTracker()
        assertEquals(listOf("hi"), t.observe("whatsapp|rahul", "a", listOf(raw("hi", 1)), true).map { it.text })
        assertEquals(listOf("hi"), t.observe("telegram|rahul", "b", listOf(raw("hi", 1)), true).map { it.text })
    }

    @Test
    fun aHugeBurstIsCappedToTheNewestMessages() {
        val t = ConversationTracker()
        val many = (1..25).map { raw("m$it", it.toLong()) }
        val fresh = t.observe(conv, "a", many, true).map { it.text }
        assertEquals((16..25).map { "m$it" }, fresh)
    }

    @Test
    fun theMemoryIsBounded() {
        val t = ConversationTracker(maxSeen = 8)
        for (i in 1..50) t.texts("a", raw("m$i", i.toLong()))
        // Still announces the newest correctly after many updates.
        assertEquals(listOf("m51"), t.texts("a", raw("m51", 51)))
    }
}
