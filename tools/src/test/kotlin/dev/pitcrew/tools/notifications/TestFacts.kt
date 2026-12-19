package dev.pitcrew.tools.notifications

/** Builders for the plain data the announcement rules work on. */
internal fun raw(
    text: String,
    at: Long = 1L,
    sender: String = "Rahul",
    key: String? = "p-$sender",
    fromSelf: Boolean = false,
) = RawMessage(at, sender, key, text, fromSelf)

internal fun self(text: String, at: Long) = RawMessage(at, "You", "me", text, fromSelf = true)

internal fun facts(
    key: String = "k",
    pkg: String = "com.whatsapp",
    category: String? = "msg",
    channel: String? = "chat",
    importance: Int? = 4,
    summary: Boolean = false,
    ongoing: Boolean = false,
    style: Boolean = true,
    replyAction: Boolean = true,
    conversation: String = "$pkg|rahul",
    group: String? = null,
    messages: List<RawMessage> = listOf(raw("hi")),
) = NotificationFacts(
    key = key,
    packageName = pkg,
    appLabel = "WhatsApp",
    category = category,
    channelId = channel,
    importance = importance,
    isGroupSummary = summary,
    isOngoing = ongoing,
    hasMessagingStyle = style,
    hasReplyAction = replyAction,
    conversationKey = conversation,
    conversationTitle = group,
    messages = messages,
)

internal fun parsed(f: NotificationFacts, reply: ReplyChannel? = null, read: ReadChannel? = null) = ParsedNotification(f, reply, read)
