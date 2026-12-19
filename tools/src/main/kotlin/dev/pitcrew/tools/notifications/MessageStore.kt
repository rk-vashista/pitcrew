package dev.pitcrew.tools.notifications

import dev.pitcrew.core.tools.IncomingMessage
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/**
 * In-memory list of the messaging notifications that are still showing, plus the stream of new
 * ones. Nothing is written to disk and nothing is logged.
 *
 * Thread safe: the listener posts from the main thread and tools read from anywhere.
 */
internal class MessageStore {
    private class Entry(var parsed: ParsedMessage, var announcedSignature: String?)

    private val lock = Any()
    private val entries = LinkedHashMap<String, Entry>()
    private val _incoming = MutableSharedFlow<IncomingMessage>(extraBufferCapacity = 16, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /** Each new message once, as it arrives. Hot: no replay. */
    val incoming = _incoming.asSharedFlow()

    /**
     * Records [parsed]. Announces it unless it is the same content as before, the user's own message, or [announce] is false.
     * A message from the user clears the conversation from the unread list.
     */
    fun onPosted(parsed: ParsedMessage, announce: Boolean = true) {
        val toEmit: IncomingMessage?
        synchronized(lock) {
            val key = parsed.message.key
            val existing = entries[key]
            if (parsed.fromSelf) {
                entries.remove(key)
                return
            }
            val fresh = existing == null || existing.announcedSignature != parsed.signature
            if (existing == null) {
                entries[key] = Entry(parsed, parsed.signature)
            } else {
                existing.parsed = parsed
                if (fresh) existing.announcedSignature = parsed.signature
            }
            toEmit = if (announce && fresh) parsed.latest else null
        }
        toEmit?.let { _incoming.tryEmit(it) }
    }

    fun onRemoved(key: String) {
        synchronized(lock) { entries.remove(key) }
    }

    /** Replaces everything with the notifications showing now, without announcing any of them. */
    fun replaceAll(all: List<ParsedMessage>) {
        synchronized(lock) {
            entries.clear()
            for (p in all) if (!p.fromSelf) entries[p.message.key] = Entry(p, p.signature)
        }
    }

    fun clear() {
        synchronized(lock) { entries.clear() }
    }

    /** Messages still showing, oldest first. */
    fun unread(): List<IncomingMessage> = synchronized(lock) {
        entries.values.map { it.parsed.message }.sortedBy { it.timestampMillis }
    }

    fun reply(key: String): ReplyChannel? = synchronized(lock) { entries[key]?.parsed?.reply }

    fun read(key: String): ReadChannel? = synchronized(lock) { entries[key]?.parsed?.read }

    fun has(key: String): Boolean = synchronized(lock) { key in entries }
}
