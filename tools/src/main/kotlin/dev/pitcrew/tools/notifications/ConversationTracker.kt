package dev.pitcrew.tools.notifications

/**
 * Remembers, per conversation, which messages were already shown to the announcer, so a notification that is
 * updated (or re-posted, or replaced by another notification of the same chat) only ever yields what is new.
 *
 * Messages are told apart by a hash of timestamp, sender and text, never stored as text. A message is new when
 * its hash is unseen and it is not older than the newest message seen before. A message without a timestamp is
 * judged by its hash alone. Messages up to the user's own latest reply count as read: they are remembered and
 * never reported.
 *
 * The state of a conversation lives as long as one of its notifications is showing, through the user's own
 * replies, and is dropped when the last one is dismissed ([onRemoved]).
 *
 * Not thread safe: [MessageStore] calls it under its lock.
 */
internal class ConversationTracker(private val maxSeen: Int = MAX_SEEN) {
    private class State {
        var newest = Long.MIN_VALUE
        val seen = LinkedHashSet<Long>()
        val keys = HashSet<String>()
    }

    private val states = HashMap<String, State>()
    private val conversationOfKey = HashMap<String, String>()

    /**
     * Records the messages of the notification [key] in [conversation] and returns the new ones, oldest first, from
     * other people. With [announce] false they are recorded as seen and nothing is returned.
     */
    fun observe(conversation: String, key: String, messages: List<RawMessage>, announce: Boolean = true): List<RawMessage> {
        detachIfMoved(conversation, key)
        val state = states.getOrPut(conversation) { State() }
        state.keys += key
        conversationOfKey[key] = conversation

        val ordered = messages.withIndex().sortedWith(compareBy({ it.value.timestamp }, { it.index })).map { it.value }
        val lastSelf = ordered.indexOfLast { it.fromSelf }
        val before = state.newest
        val fresh = ArrayList<RawMessage>()
        for ((i, m) in ordered.withIndex()) {
            val hash = fingerprint(m)
            // At the same instant as the newest known message only an unseen hash counts, which `unseen` says.
            val unseen = hash !in state.seen
            val notOlder = m.timestamp <= 0 || m.timestamp >= before
            if (announce && !m.fromSelf && i > lastSelf && unseen && notOlder) fresh += m
            state.seen += hash
            if (m.timestamp > state.newest) state.newest = m.timestamp
        }
        while (state.seen.size > maxSeen) state.seen.remove(state.seen.first())
        return if (fresh.size > MAX_NEW) fresh.takeLast(MAX_NEW) else fresh
    }

    /** The notification [key] is gone (dismissed, or read in its app). The conversation's memory goes with its last notification. */
    fun onRemoved(key: String) {
        val conversation = conversationOfKey.remove(key) ?: return
        val state = states[conversation] ?: return
        state.keys -= key
        if (state.keys.isEmpty()) states.remove(conversation)
    }

    fun clear() {
        states.clear()
        conversationOfKey.clear()
    }

    private fun detachIfMoved(conversation: String, key: String) {
        val old = conversationOfKey[key] ?: return
        if (old != conversation) onRemoved(key)
    }

    companion object {
        const val MAX_SEEN = 256

        /** Most messages one update can announce. An older burst than this is not worth reading out. */
        const val MAX_NEW = 10

        /** 64-bit FNV-1a over timestamp, sender and text. */
        fun fingerprint(m: RawMessage): Long {
            var h = -0x340d631b7bdddcdbL
            fun mix(s: String) {
                for (c in s) {
                    h = (h xor c.code.toLong()) * 0x100000001b3L
                }
                h = (h xor 0x1f) * 0x100000001b3L
            }
            mix(m.timestamp.toString())
            mix(m.senderKey ?: m.senderName)
            mix(m.text)
            return h
        }
    }
}
