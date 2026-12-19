package dev.pitcrew.tools.notifications

import dev.pitcrew.core.tools.IncomingMessage
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/**
 * In-memory list of the messaging notifications that are still showing, plus the stream of new messages.
 * Nothing is written to disk and nothing is logged.
 *
 * Every notification goes through [AnnouncePolicy] first, so promos, ongoing notifications, silent channels
 * and one-time codes never reach the stream or [unread]. What reaches the stream is one [IncomingMessage] per
 * message that is new to its conversation (see [ConversationTracker]), whether the app updates one notification
 * or posts one per message.
 *
 * Thread safe: the listener posts from the main thread and tools read from anywhere.
 */
internal class MessageStore(
    private val policy: AnnouncePolicy,
    private val tracker: ConversationTracker = ConversationTracker(),
) {
    private class Entry(var parsed: ParsedNotification, var visible: List<RawMessage>)

    private val lock = Any()
    private val entries = LinkedHashMap<String, Entry>()
    private val _incoming = MutableSharedFlow<IncomingMessage>(extraBufferCapacity = 64, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /** Each new message once, oldest first, as it arrives. Hot: no replay. */
    val incoming = _incoming.asSharedFlow()

    /** Records [parsed] and announces what is new in it, unless [announce] is false. */
    fun onPosted(parsed: ParsedNotification, announce: Boolean = true) {
        val toEmit: List<IncomingMessage>
        synchronized(lock) { toEmit = record(parsed, announce) }
        toEmit.forEach { _incoming.tryEmit(it) }
    }

    fun onRemoved(key: String) {
        synchronized(lock) {
            entries.remove(key)
            tracker.onRemoved(key)
        }
    }

    /** Replaces everything with the notifications showing now, without announcing any of them. */
    fun replaceAll(all: List<ParsedNotification>) {
        synchronized(lock) {
            entries.clear()
            tracker.clear()
            for (p in all) record(p, announce = false)
        }
    }

    fun clear() {
        synchronized(lock) {
            entries.clear()
            tracker.clear()
        }
    }

    /**
     * What a person would still find unread on the shade, one entry per message, oldest first. Messages after the
     * user's own latest reply, without one-time codes, and without repeats when an app posts the same history in
     * several notifications.
     */
    fun unread(): List<IncomingMessage> = synchronized(lock) {
        val seen = HashSet<Pair<String, Long>>()
        val all = ArrayList<IncomingMessage>()
        for (entry in entries.values) {
            val f = entry.parsed.facts
            for (m in entry.visible) {
                if (seen.add(f.conversationKey to ConversationTracker.fingerprint(m))) all += toIncoming(f, m)
            }
        }
        all.sortedBy { it.timestampMillis }
    }

    fun reply(key: String): ReplyChannel? = synchronized(lock) { entries[key]?.parsed?.reply }

    fun read(key: String): ReadChannel? = synchronized(lock) { entries[key]?.parsed?.read }

    fun has(key: String): Boolean = synchronized(lock) { key in entries }

    /** Whether [key] still has unread messages on the shade. */
    fun isShowing(key: String): Boolean = has(key)

    private fun record(parsed: ParsedNotification, announce: Boolean): List<IncomingMessage> {
        val f = parsed.facts
        if (policy.evaluate(f) is AnnouncePolicy.Verdict.Reject) {
            entries.remove(f.key)
            tracker.onRemoved(f.key)
            return emptyList()
        }
        // One-time codes and placeholders are dropped one by one. The user's own messages stay: they mark what is read.
        val speakable = f.messages.filter { it.fromSelf || policy.judgeText(it.text) is AnnouncePolicy.Verdict.Accept }
        val fresh = tracker.observe(f.conversationKey, f.key, speakable, announce)
        val ordered = speakable.withIndex().sortedWith(compareBy({ it.value.timestamp }, { it.index })).map { it.value }
        val afterReply = ordered.takeLastWhile { !it.fromSelf }.takeLast(MAX_UNREAD_PER_NOTIFICATION)
        if (afterReply.isEmpty()) {
            entries.remove(f.key) // the user answered it: nothing unread here, but the conversation's memory stays
        } else {
            val existing = entries[f.key]
            if (existing == null) entries[f.key] = Entry(parsed, afterReply) else {
                existing.parsed = parsed
                existing.visible = afterReply
            }
        }
        return fresh.map { toIncoming(f, it) }
    }

    private companion object {
        /** A thread older than this is not "unread" in any useful sense. */
        const val MAX_UNREAD_PER_NOTIFICATION = 10
    }

    private fun toIncoming(f: NotificationFacts, m: RawMessage) = IncomingMessage(
        key = f.key,
        app = f.packageName,
        appLabel = f.appLabel,
        sender = m.senderName,
        conversationTitle = f.conversationTitle,
        text = m.text.trim(),
        timestampMillis = m.timestamp,
        canReply = f.hasReplyAction,
        conversationId = f.conversationKey,
    )
}
