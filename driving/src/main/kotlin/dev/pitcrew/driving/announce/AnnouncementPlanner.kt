package dev.pitcrew.driving.announce

import dev.pitcrew.core.assistant.ActionKind
import dev.pitcrew.core.assistant.ActionSummary
import dev.pitcrew.core.settings.MessageReadMode
import dev.pitcrew.core.tools.IncomingMessage
import dev.pitcrew.driving.session.Phrases
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Decides what Pitcrew says about new messages, and about "read my messages". Pure apart from the summarizer:
 * messages in, a [Plan] out, so every scenario is a plain test with a fake [Summarizer] and virtual time.
 *
 * - One message, as before: "Rahul on WhatsApp says: where are you?".
 * - A burst from one person: "Rahul sent 3 messages: a. b. c.".
 * - A group: "Family group: 4 new messages, from Mum and Priya. Read them?", or the lines straight away when
 *   they are short and the user wants everything read.
 * - Several conversations: "New messages from Rahul and the Family group. Read them?".
 * - Anything long (see [Brevity.isLong]) is summarised first: "Rahul sent a long message about X. Want me to read it all?"
 *
 * Text is cleaned for speech by [SpeechText] before any of this. Nothing is logged here.
 */
internal class AnnouncementPlanner(
    private val summarizer: Summarizer = Summarizer.None,
    private val summaryBudgetMillis: Long = SUMMARY_BUDGET_MILLIS,
) {
    // ---------------------------------------------------------------- the model of a batch

    private class Line(val message: IncomingMessage, val spoken: Spoken)

    private class Conversation(val lines: List<Line>) {
        val first: IncomingMessage get() = lines.first().message
        val last: IncomingMessage get() = lines.last().message
        val title: String? = first.conversationTitle?.let { SpeechText.name(it) }?.takeIf { it.isNotBlank() }
        val isGroup: Boolean get() = title != null
        val senders: List<String> = lines.map { senderOf(it.message) }.distinctBy { it.lowercase() }

        /** How this conversation is named in a list: "Rahul" or "the Family group". */
        val label: String get() = title?.let { "the ${groupLabel(it)}" } ?: senders.first()
    }

    /** One conversation's part of a read-out, with the question that must follow it, if any. */
    private class Block(val text: String, val longFull: String?)

    // ---------------------------------------------------------------- announcements

    /**
     * The announcement for a batch of messages that arrived together, oldest first, or null when there is nothing to say.
     */
    suspend fun announce(batch: List<IncomingMessage>, mode: MessageReadMode): Plan? {
        val conversations = group(batch, newestFirst = false)
        if (conversations.isEmpty()) return null
        if (conversations.size > 1) return several(conversations, mode)
        val c = conversations.single()
        return when {
            c.lines.size == 1 -> one(c, mode)
            c.isGroup -> groupBurst(c, mode)
            else -> burst(c, mode)
        }
    }

    private suspend fun one(c: Conversation, mode: MessageReadMode): Plan {
        val m = clean(c.last)
        return when (mode) {
            MessageReadMode.SENDER_ONLY -> Plan(Phrases.senderOnly(m), focus = c.last)
            MessageReadMode.ASK_FIRST -> Plan(
                Phrases.askFirst(m),
                offer = ReadOffer(echoGuard = true) { fullRead(c) },
                focus = c.last,
            )
            MessageReadMode.ALWAYS -> readBlock(c)
        }
    }

    private suspend fun burst(c: Conversation, mode: MessageReadMode): Plan {
        val who = Phrases.who(clean(c.last))
        return when (mode) {
            MessageReadMode.SENDER_ONLY -> Plan("${c.lines.size} messages from $who.", focus = c.last)
            MessageReadMode.ASK_FIRST -> Plan(
                "${c.lines.size} messages from $who. Read them?",
                offer = ReadOffer(ReadOffer.ReadAll, echoGuard = false) { fullRead(c) },
                focus = c.last,
            )
            MessageReadMode.ALWAYS -> readBlock(c)
        }
    }

    private suspend fun groupBurst(c: Conversation, mode: MessageReadMode): Plan {
        val header = groupHeader(c)
        return when (mode) {
            MessageReadMode.SENDER_ONLY -> Plan(header, focus = c.last)
            MessageReadMode.ASK_FIRST -> groupOffer(c, header)
            MessageReadMode.ALWAYS ->
                if (Brevity.isLong(allText(c))) groupOffer(c, header) else readBlock(c)
        }
    }

    private fun groupOffer(c: Conversation, header: String) = Plan(
        "$header Read them?",
        offer = ReadOffer(ReadOffer.ReadAll, echoGuard = false) { fullRead(c) },
        focus = c.last,
    )

    private fun several(conversations: List<Conversation>, mode: MessageReadMode): Plan {
        val names = conversations.map { it.label }
        val lead = "New messages from ${joinNames(names)}."
        return when (mode) {
            MessageReadMode.SENDER_ONLY -> Plan(lead, ambiguous = names)
            else -> Plan(
                "$lead Read them?",
                offer = ReadOffer(ReadOffer.ReadAll, echoGuard = false) { page(conversations, 0, summarize = false) },
                ambiguous = names,
            )
        }
    }

    // ---------------------------------------------------------------- reading on request

    /**
     * "Read my messages": [unread] oldest first, as the tool lists them. Newest conversations first, at most three,
     * then "There are more. Keep going?". [from] limits it to a sender or group. Null when nothing matches.
     */
    suspend fun onDemand(unread: List<IncomingMessage>, from: String?): Plan? {
        val matching = if (from == null) unread else unread.filter { m ->
            m.sender.contains(from, ignoreCase = true) || m.conversationTitle?.contains(from, ignoreCase = true) == true
        }
        val conversations = group(matching, newestFirst = true)
        if (conversations.isEmpty()) return null
        return page(conversations, 0, summarize = true)
    }

    /** Reads one already-heard message again, for "what did he say" with nothing unread. */
    fun again(message: IncomingMessage): Plan {
        val c = group(listOf(message), newestFirst = false).single()
        return Plan(fullText(c), focus = message, action = actionOf(c))
    }

    private suspend fun page(conversations: List<Conversation>, start: Int, summarize: Boolean): Plan {
        val shown = conversations.drop(start).take(MAX_CONVERSATIONS)
        val more = conversations.size > start + shown.size
        val blocks = shown.map { c ->
            if (summarize) block(c) else Block(fullText(c), null)
        }
        val text = blocks.joinToString(" ") { it.text }
        val longs = blocks.mapNotNull { it.longFull }
        val focus = if (conversations.size == 1) conversations.single().last else null
        val names = shown.map { it.label }
        val action = if (shown.size == 1) actionOf(shown.single()) else ActionSummary("Messages from ${joinNames(names)}", ActionKind.READ_MESSAGES)
        val keepGoing = ReadOffer(ReadOffer.KeepGoing) { page(conversations, start + shown.size, summarize) }

        if (longs.isNotEmpty()) {
            val question = if (longs.size == 1) ASK_ALL_ONE else ASK_ALL_MANY
            val readLongs: suspend () -> Plan = {
                val full = longs.joinToString(" ")
                if (more) Plan("$full $THERE_ARE_MORE", keepGoing, focus = focus, ambiguous = names, action = action)
                else Plan(full, focus = focus, ambiguous = names, action = action)
            }
            val skip: (suspend () -> Plan)? = if (more) ({ Plan(THERE_ARE_MORE, keepGoing, focus = focus, ambiguous = names) }) else null
            return Plan("$text $question", ReadOffer(ReadOffer.ReadAll, decline = skip, accept = readLongs), focus = focus, ambiguous = names, action = action)
        }
        if (more) return Plan("$text $THERE_ARE_MORE", keepGoing, focus = focus, ambiguous = names, action = action)
        return Plan(text, focus = focus, ambiguous = names, action = action)
    }

    // ---------------------------------------------------------------- one conversation, spoken

    /** [c] as the first thing heard about it, summarised when long. */
    private suspend fun readBlock(c: Conversation): Plan {
        val b = block(c)
        val action = actionOf(c)
        val full = b.longFull ?: return Plan(b.text, focus = c.last, action = action)
        val question = if (c.lines.size == 1) ASK_ALL_ONE else ASK_ALL_MANY
        return Plan(
            "${b.text} $question",
            ReadOffer(ReadOffer.ReadAll) { Plan(full, focus = c.last, action = action) },
            focus = c.last,
            action = action,
        )
    }

    private suspend fun fullRead(c: Conversation) = Plan(fullText(c), focus = c.last, action = actionOf(c))

    /** The conversation as it is read when it is short, or when the user has asked for all of it. */
    private fun fullText(c: Conversation): String = Brevity.cap(lineText(c))

    private fun lineText(c: Conversation): String {
        val shown = c.lines.takeLast(MAX_LINES)
        val n = c.lines.size
        if (n == 1) return readOne(clean(c.last), shown.single().spoken)
        val cut = if (shown.size < n) " The last ${shown.size}:" else ""
        return if (c.isGroup) {
            "${groupLabel(c.title!!)}: $n new messages.$cut " + shown.joinToString(" ") { "${senderOf(it.message)}: ${sentence(it.spoken)}" }
        } else {
            val head = "${senderOf(c.last)} sent $n messages${if (cut.isEmpty()) ":" else ", the last ${shown.size}:"}"
            head + " " + shown.joinToString(" ") { sentence(it.spoken) }
        }
    }

    private suspend fun block(c: Conversation): Block {
        val joined = allText(c)
        if (!Brevity.isLong(joined)) return Block(Brevity.cap(lineText(c)), null)
        val summary = summarize(joined)
        val lead = when {
            c.lines.size == 1 -> "${whoShort(clean(c.last))} sent a long message"
            c.isGroup -> groupHeader(c).trimEnd('.')
            else -> "${senderOf(c.last)} sent ${c.lines.size} messages"
        }
        val said = if (summary != null) {
            "$lead about $summary."
        } else {
            val source = if (c.isGroup) "${senderOf(c.first)}: ${Brevity.excerpt(c.lines.first().spoken.text)}" else Brevity.excerpt(joined)
            "$lead${if (c.isGroup) "." else ":"} $source…and more."
        }
        return Block(said, fullText(c))
    }

    private fun groupHeader(c: Conversation): String =
        "${groupLabel(c.title!!)}: ${c.lines.size} new messages, from ${joinNames(c.senders)}."

    private fun allText(c: Conversation): String = c.lines.joinToString(" ") { it.spoken.text }

    private fun actionOf(c: Conversation) = ActionSummary(Phrases.who(clean(c.last)), ActionKind.READ_MESSAGES)

    // ---------------------------------------------------------------- summarising

    private suspend fun summarize(text: String): String? = try {
        withTimeoutOrNull(summaryBudgetMillis) { summarizer.summarize(text.take(Brevity.MAX_SUMMARY_INPUT_CHARS)) }
            ?.let { Brevity.sanitizeSummary(it) }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Throwable) {
        null
    }

    // ---------------------------------------------------------------- helpers

    private fun group(messages: List<IncomingMessage>, newestFirst: Boolean): List<Conversation> {
        val byId = LinkedHashMap<String, MutableList<Line>>()
        val newest = HashMap<String, Int>()
        messages.forEachIndexed { index, m ->
            val spoken = SpeechText.clean(m.text, m.sender)
            byId.getOrPut(conversationId(m)) { ArrayList() } += Line(m, spoken)
            newest[conversationId(m)] = index
        }
        val ordered = if (newestFirst) byId.entries.sortedByDescending { newest[it.key] } else byId.entries.toList()
        return ordered.map { Conversation(it.value) }
    }

    private fun conversationId(m: IncomingMessage): String =
        m.conversationId ?: "${m.app}|${(m.conversationTitle ?: m.sender).lowercase()}"

    /** The message with its names cleaned of emoji, ready for the existing phrase builders. */
    private fun clean(m: IncomingMessage): IncomingMessage =
        m.copy(sender = SpeechText.name(m.sender), conversationTitle = m.conversationTitle?.let { SpeechText.name(it) }?.takeIf { it.isNotBlank() })

    private fun readOne(m: IncomingMessage, spoken: Spoken): String =
        if (spoken.sent) "${Phrases.who(m)} sent ${spoken.text}." else "${Phrases.who(m)} says: ${spoken.text}"

    private fun whoShort(m: IncomingMessage): String {
        val sender = m.sender.ifBlank { m.conversationTitle ?: "Someone" }
        val group = m.conversationTitle?.takeIf { it.isNotBlank() && !it.equals(sender, ignoreCase = true) }
        return if (group != null) "$sender in $group" else sender
    }

    companion object {
        /** Conversations read per breath in "read my messages", before "There are more. Keep going?". */
        const val MAX_CONVERSATIONS = 3

        /** Most messages of one conversation spoken at once. */
        const val MAX_LINES = 5

        const val ASK_ALL_ONE = "Want me to read it all?"
        const val ASK_ALL_MANY = "Want me to read them all?"
        const val THERE_ARE_MORE = "There are more. Keep going?"

        private fun senderOf(m: IncomingMessage): String = SpeechText.name(m.sender).ifBlank { "Someone" }

        /** A group's name for speech: "Family" becomes "Family group", "Work chat" stays. */
        fun groupLabel(title: String): String {
            val last = title.trim().substringAfterLast(' ').lowercase()
            return if (last in GROUP_WORDS) title.trim() else "${title.trim()} group"
        }

        private val GROUP_WORDS = setOf("group", "chat", "team", "crew", "gang", "squad", "club")

        /** "Rahul", "Rahul and Priya", "Rahul, Priya and Mum", "Rahul, Priya, Mum and 2 others". */
        fun joinNames(names: List<String>): String {
            val unique = names.distinctBy { it.lowercase() }
            return when {
                unique.size <= 1 -> unique.firstOrNull().orEmpty()
                unique.size == 2 -> "${unique[0]} and ${unique[1]}"
                unique.size == 3 -> "${unique[0]}, ${unique[1]} and ${unique[2]}"
                else -> "${unique[0]}, ${unique[1]}, ${unique[2]} and ${unique.size - 3} ${if (unique.size - 3 == 1) "other" else "others"}"
            }
        }

        /** A message as a sentence of its own, so "a. b. c." does not run together. */
        private fun sentence(s: Spoken): String {
            val t = s.text.trim()
            return if (t.isEmpty() || t.last() in ".!?…") t else "$t."
        }
    }
}
