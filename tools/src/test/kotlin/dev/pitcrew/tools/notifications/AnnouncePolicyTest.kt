package dev.pitcrew.tools.notifications

import dev.pitcrew.tools.notifications.AnnouncePolicy.Reason
import dev.pitcrew.tools.notifications.AnnouncePolicy.Verdict
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AnnouncePolicyTest {
    private val policy = AnnouncePolicy(ownPackage = { "dev.pitcrew.app" }, defaultSmsPackage = { "com.example.sms" })

    private fun reason(f: NotificationFacts) = (policy.evaluate(f) as? Verdict.Reject)?.reason
    private fun text(t: String) = (policy.judgeText(t) as? Verdict.Reject)?.reason

    // ---- what counts as a message

    @Test
    fun aMessagingStyleNotificationFromAnyAppIsAMessage() {
        assertEquals(Verdict.Accept, policy.evaluate(facts(pkg = "com.unknown.chat", category = null, style = true, replyAction = false)))
    }

    @Test
    fun theMessageCategoryAloneIsEnough() {
        assertEquals(Verdict.Accept, policy.evaluate(facts(pkg = "com.unknown.chat", category = "msg", style = false, replyAction = false)))
    }

    @Test
    fun aReplyActionCountsOnlyFromAKnownMessagingApp() {
        val noSignals = facts(category = null, style = false, replyAction = true)
        assertEquals(Verdict.Accept, policy.evaluate(noSignals.copy(packageName = "com.whatsapp")))
        assertEquals(Verdict.Accept, policy.evaluate(noSignals.copy(packageName = "org.telegram.messenger")))
        assertEquals(Reason.NOT_A_MESSAGE, reason(noSignals.copy(packageName = "com.shop.app")))
    }

    @Test
    fun theDefaultSmsAppIsKnownWhateverItIsCalled() {
        val f = facts(pkg = "com.example.sms", category = null, style = false, replyAction = true)
        assertEquals(Verdict.Accept, policy.evaluate(f))
        assertTrue(policy.isKnownMessagingApp("com.example.sms"))
        assertFalse(AnnouncePolicy(ownPackage = { "x" }).isKnownMessagingApp("com.example.sms"))
    }

    @Test
    fun everyAppTheUserNamedIsKnown() {
        val named = listOf(
            "com.whatsapp", "com.whatsapp.w4b", "com.google.android.apps.messaging", "com.samsung.android.messaging",
            "org.telegram.messenger", "org.thoughtcrime.securesms", "com.instagram.android", "com.facebook.orca",
            "com.Slack", "com.microsoft.teams", "com.discord",
        )
        for (pkg in named) assertTrue(pkg, policy.isKnownMessagingApp(pkg))
    }

    // ---- what must stay quiet

    @Test
    fun aShoppingPromoIsNotAMessage() {
        val promo = facts(pkg = "com.shop.app", category = "promo", style = false, replyAction = false, messages = listOf(raw("50% off everything today")))
        assertEquals(Reason.NOT_A_MESSAGE, reason(promo))
    }

    @Test
    fun aRideTrackingOngoingNotificationIsIgnored() {
        val ride = facts(pkg = "com.ride.app", category = "progress", style = false, replyAction = false, ongoing = true, messages = listOf(raw("Driver arriving in 3 min")))
        assertEquals(Reason.ONGOING, reason(ride))
        // Even a chat-looking one stays quiet when it is a foreground service or ongoing.
        assertEquals(Reason.ONGOING, reason(facts(ongoing = true)))
    }

    @Test
    fun groupSummariesAreIgnored() {
        assertEquals(Reason.GROUP_SUMMARY, reason(facts(summary = true)))
    }

    @Test
    fun silentAndLowImportanceChannelsAreIgnored() {
        assertEquals(Reason.SILENT, reason(facts(importance = 2)))
        assertEquals(Reason.SILENT, reason(facts(importance = 1)))
        assertEquals(Reason.SILENT, reason(facts(importance = 0)))
        assertEquals(Verdict.Accept, policy.evaluate(facts(importance = 3)))
        assertEquals(Verdict.Accept, policy.evaluate(facts(importance = 4)))
    }

    @Test
    fun anUnknownImportanceDoesNotSilenceAMessage() {
        assertEquals(Verdict.Accept, policy.evaluate(facts(importance = null)))
        assertEquals(Verdict.Accept, policy.evaluate(facts(importance = AnnouncePolicy.IMPORTANCE_UNSPECIFIED)))
    }

    @Test
    fun pitcrewsOwnNotificationsAreIgnoredExceptTheDebugFakeMessageChannel() {
        val own = facts(pkg = "dev.pitcrew.app", channel = "pitcrew_session")
        assertEquals(Reason.OWN_NOTIFICATION, reason(own))
        assertEquals(Verdict.Accept, policy.evaluate(own.copy(channelId = AnnouncePolicy.TEST_CHANNEL_ID)))
    }

    // ---- text inside a message notification

    @Test
    fun aVerificationCodeIsNotAnnounced() {
        assertEquals(Reason.VERIFICATION_CODE, text("Your verification code is 482913"))
        assertEquals(Reason.VERIFICATION_CODE, text("123456 is your Google verification code."))
        assertEquals(Reason.VERIFICATION_CODE, text("<#> 4821 is your OTP for login. Do not share it with anyone."))
        assertEquals(Reason.VERIFICATION_CODE, text("Use 998 877 as your sign-in code"))
        assertEquals(Reason.VERIFICATION_CODE, text("Your Swiggy code: 5521"))
    }

    @Test
    fun theSystemsRedactionPhraseCountsAsACodeAndIsNotAnnounced() {
        assertEquals(Reason.VERIFICATION_CODE, text("Sensitive notification content hidden"))
    }

    @Test
    fun aBareNumberOrAnOrdinaryMessageIsNotAVerificationCode() {
        assertEquals(null, text("see you at 1830 near gate 4"))
        assertEquals(null, text("my verification went through fine"))
        assertEquals(null, text("call me on 98765 43210"))
        assertEquals(null, text("ok 4821"))
    }

    @Test
    fun checkingForNewMessagesStylePlaceholdersAreNotAnnounced() {
        for (placeholder in listOf(
            "Checking for new messages",
            "Checking for new messages...",
            "3 new messages",
            "12 messages from 4 chats",
            "WhatsApp Web is currently active",
            "Backup in progress",
            "",
            "   ",
        )) {
            assertEquals("'$placeholder'", Reason.PLACEHOLDER, text(placeholder))
        }
    }

    @Test
    fun anOrdinaryMessageIsAccepted() {
        assertEquals(Verdict.Accept, policy.judgeText("where are you?"))
        assertEquals(Verdict.Accept, policy.judgeText("Syncing up tomorrow?"))
        assertEquals(Verdict.Accept, policy.judgeText("Photo"))
    }
}
