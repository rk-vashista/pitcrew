package dev.pitcrew.tools.notifications

/**
 * Decides which notifications Pitcrew may read out and which texts inside them. Small and pure on
 * purpose: everything it needs arrives in [NotificationFacts], so every rule has a plain unit test.
 *
 * A notification is announced when it is a message, which means any of these:
 * - its category is `CATEGORY_MESSAGE`,
 * - it uses `MessagingStyle`,
 * - it has an inline reply action and comes from a known messaging app (or the default SMS app).
 *
 * and none of these is true: it is a group summary, it is ongoing or a foreground service, its channel is silent
 * (importance below default), it is one of Pitcrew's own notifications (except the debug fake-message channel),
 * or it is not a message at all. Within a message notification, a placeholder ("Checking for new messages") and a
 * verification code are skipped one by one, so a real message next to one is still read.
 */
internal class AnnouncePolicy(
    private val ownPackage: () -> String,
    private val defaultSmsPackage: () -> String? = { null },
    private val testChannelId: String = TEST_CHANNEL_ID,
    private val knownApps: Set<String> = KNOWN_MESSAGING_APPS,
) {
    enum class Reason {
        OWN_NOTIFICATION,
        GROUP_SUMMARY,
        ONGOING,
        SILENT,
        NOT_A_MESSAGE,
        PLACEHOLDER,
        VERIFICATION_CODE,
    }

    sealed interface Verdict {
        data object Accept : Verdict

        data class Reject(val reason: Reason) : Verdict
    }

    fun isKnownMessagingApp(packageName: String): Boolean =
        packageName in knownApps || packageName == defaultSmsPackage()

    /** Whether the notification as a whole may be announced. */
    fun evaluate(f: NotificationFacts): Verdict {
        if (f.packageName == ownPackage() && f.channelId != testChannelId) return reject(Reason.OWN_NOTIFICATION)
        if (f.isGroupSummary) return reject(Reason.GROUP_SUMMARY)
        if (f.isOngoing) return reject(Reason.ONGOING)
        if (f.importance != null && f.importance != IMPORTANCE_UNSPECIFIED && f.importance < IMPORTANCE_DEFAULT) return reject(Reason.SILENT)
        val isMessage = f.category == CATEGORY_MESSAGE ||
            f.hasMessagingStyle ||
            (f.hasReplyAction && isKnownMessagingApp(f.packageName))
        if (!isMessage) return reject(Reason.NOT_A_MESSAGE)
        return Verdict.Accept
    }

    /** Whether one message's [text] may be read out. Rejects placeholders, redacted text and one-time codes. */
    fun judgeText(text: String): Verdict {
        val t = text.trim()
        if (t.isEmpty()) return reject(Reason.PLACEHOLDER)
        // Android swaps a detected one-time code for a fixed phrase for listeners it does not trust.
        if (REDACTION_MARKERS.any { t.equals(it, ignoreCase = true) }) return reject(Reason.VERIFICATION_CODE)
        if (PLACEHOLDERS.any { it.matches(t) }) return reject(Reason.PLACEHOLDER)
        if (looksLikeVerificationCode(t)) return reject(Reason.VERIFICATION_CODE)
        return Verdict.Accept
    }

    private fun reject(reason: Reason) = Verdict.Reject(reason)

    companion object {
        /** Channel of the debug build's fake messages (see `FakeMessageReceiver`). The only own-package channel accepted. */
        const val TEST_CHANNEL_ID = "pitcrew_test_messages"

        const val CATEGORY_MESSAGE = "msg"

        // NotificationManager.IMPORTANCE_*, copied so this class has no Android dependency.
        const val IMPORTANCE_UNSPECIFIED = -1000
        const val IMPORTANCE_DEFAULT = 3

        /** WhatsApp (and Business), Google and Samsung Messages, Telegram, Signal, Instagram, Messenger, Slack, Teams, Discord. */
        val KNOWN_MESSAGING_APPS: Set<String> = setOf(
            "com.whatsapp",
            "com.whatsapp.w4b",
            "com.google.android.apps.messaging",
            "com.android.messaging",
            "com.samsung.android.messaging",
            "org.telegram.messenger",
            "org.telegram.messenger.web",
            "org.thunderdog.challegram",
            "org.thoughtcrime.securesms",
            "com.instagram.android",
            "com.instagram.lite",
            "com.facebook.orca",
            "com.facebook.mlite",
            "com.Slack",
            "com.microsoft.teams",
            "com.discord",
        )

        private val REDACTION_MARKERS = listOf(
            "Sensitive notification content hidden",
            "Sensitive content hidden",
            "Content hidden",
        )

        private val PLACEHOLDERS: List<Regex> = listOf(
            "checking for (new )?messages\\.*",
            "looking for (new )?messages\\.*",
            "fetching (new )?messages\\.*",
            "(\\d+ )?new messages?( from \\d+ (chats?|conversations?))?",
            "\\d+ messages? from \\d+ (chats?|conversations?)",
            "you have (\\d+|new) (new )?messages?",
            "whatsapp web is currently active",
            "whatsapp web login",
            "(chat |message )?(backup|restore) (in progress|complete|completed)\\.*",
            "(syncing|connecting|restoring)( messages)?\\.+",
            "waiting for network\\.*",
        ).map { Regex(it, RegexOption.IGNORE_CASE) }

        private val CODE_TOKEN = Regex("""(?<![\w])(?:[A-Za-z]{1,2}-)?\d{4,8}(?![\w])|(?<!\d)\d{3}[ -]\d{3}(?!\d)""")
        private val CODE_WORDS = Regex(
            """\b(?:otp|one[- ]?time|verification|verify|security code|authentication code|auth code|login code|log[- ]?in code|sign[- ]?in code|""" +
                """passcode|do not share|don't share|never share|valid for \d+ ?min|expires? in \d+|confirmation code|2fa|""" +
                """your (?:\w+ ){0,3}(?:code|pin|password))\b""",
            RegexOption.IGNORE_CASE,
        )

        /** A message that carries a 4 to 8 digit code and says what it is for. A bare number is not enough. */
        fun looksLikeVerificationCode(text: String): Boolean = CODE_TOKEN.containsMatchIn(text) && CODE_WORDS.containsMatchIn(text)
    }
}
