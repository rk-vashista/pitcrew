package dev.pitcrew.core.intent

import dev.pitcrew.core.tools.IncomingCall
import dev.pitcrew.core.tools.IncomingMessage
import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The held-out half of the command text set (eval/commands), routed as the session routes it, with floors at the measured
 * result. These are regression limits, not tuning targets: rules are changed against the development half only, and
 * `./gradlew :eval:run` (eval/README.md) prints the full tables.
 */
class HeldOutCommandsTest {
    private class Row(val context: String, val expected: String, val slots: String, val text: String)

    private fun heldOut(name: String): List<Row> {
        val lines = File("../eval/commands/$name").readLines().filter { it.isNotBlank() }
        val header = lines.first().split('\t')
        return lines.drop(1).map { line -> header.zip(line.split('\t')).toMap() }
            .filter { it["split"] == "heldout" }
            .map { Row(it.getValue("context"), it.getValue("expected"), it["slots"].orEmpty(), it.getValue("text")) }
    }

    private fun context(flags: String): RouterContext {
        val f = flags.split(',').toSet()
        val message = IncomingMessage("k", "com.whatsapp", "WhatsApp", "Rahul", null, "are you coming", 0L, true)
        return RouterContext(
            incomingCall = if ("ring" in f) IncomingCall("+919876543210", "Rahul") else null,
            lastMessageRead = if ("unread" in f) message else null,
            unreadCount = if ("unread" in f) 3 else 0,
            mediaPlaying = "media" in f,
        )
    }

    private fun name(intent: Intent): String? = when (intent) {
        is Intent.ReadMessages -> "read_messages"
        is Intent.Reply -> "reply"
        is Intent.SendMessage -> "send_message"
        Intent.MediaPlay -> "play"
        Intent.MediaPause -> "pause"
        Intent.MediaNext -> "next"
        Intent.MediaPrevious -> "previous"
        is Intent.MediaPlayQuery -> "play_query"
        is Intent.Volume -> mapOf(VolumeChange.UP to "volume_up", VolumeChange.DOWN to "volume_down", VolumeChange.MUTE to "mute", VolumeChange.UNMUTE to "unmute")[intent.change]
        Intent.AnswerCall -> "answer"
        Intent.RejectCall -> "reject"
        Intent.WhatTime -> "time"
        Intent.Stop -> "stop_driving"
        Intent.Repeat -> "repeat"
        Intent.Help -> "help"
        is Intent.FreeForm -> null
    }

    private fun slots(intent: Intent): Map<String, String> = when (intent) {
        is Intent.ReadMessages -> intent.from?.let { mapOf("from" to it) }.orEmpty()
        is Intent.Reply -> mapOf("to" to intent.to.orEmpty(), "text" to intent.text)
        is Intent.SendMessage -> mapOf("contact" to intent.contact, "text" to intent.text)
        is Intent.MediaPlayQuery -> mapOf("query" to intent.query)
        else -> emptyMap()
    }

    private fun norm(s: String) = s.lowercase().filter { it.isLetterOrDigit() }

    private fun sameSlots(label: String, actual: Map<String, String>): Boolean {
        val expected = label.split(';').filter { '=' in it }.associate { it.substringBefore('=').trim() to it.substringAfter('=').trim() }
        return (expected.keys + actual.keys).all { norm(expected[it].orEmpty()) == norm(actual[it].orEmpty()) }
    }

    private val rules = RulesIntentRouter()

    /** What the session would do with [text]: while a call rings, only an answer or a decline. */
    private fun route(text: String, context: RouterContext): Intent? {
        val command = CommandText.strip(text, "Ok Buddy")
        if (command.isEmpty()) return null
        val intent = rules.match(command, context).intent.takeIf { it !is Intent.FreeForm }
        if (context.incomingCall != null) {
            return when (CallReply.parse(text, "Ok Buddy")) {
                CallReply.ANSWER -> Intent.AnswerCall
                CallReply.DECLINE -> Intent.RejectCall
                CallReply.UNKNOWN -> intent?.takeIf { (it == Intent.AnswerCall || it == Intent.RejectCall) && rules.match(command, context).confidence >= 0.7f }
            }
        }
        // Answering or declining with no call does nothing.
        return intent?.takeIf { it != Intent.AnswerCall && it != Intent.RejectCall }
    }

    private fun score(rows: List<Row>, decide: (Row) -> Intent?): Pair<Int, List<String>> {
        var correct = 0
        val wrong = ArrayList<String>()
        for (row in rows) {
            val intent = decide(row)
            when {
                intent == null -> if (row.expected == "none") correct++
                name(intent) == row.expected && sameSlots(row.slots, slots(intent)) -> correct++
                else -> wrong += "\"${row.text}\" -> $intent"
            }
        }
        return correct to wrong
    }

    @Test
    fun `held-out commands keep their measured accuracy and wrong actions`() {
        val rows = heldOut("commands.tsv")
        val (correct, wrong) = score(rows) { route(it.text, context(it.context)) }

        assertTrue("$correct of ${rows.size} correct, floor $COMMANDS_CORRECT", correct >= COMMANDS_CORRECT)
        assertTrue("wrong actions: $wrong", wrong.size <= COMMANDS_WRONG)
    }

    @Test
    fun `held-out call replies never answer or decline the wrong way`() {
        val rows = heldOut("callreplies.tsv")
        val (correct, wrong) = score(rows) {
            when (CallReply.parse(it.text, "Ok Buddy")) {
                CallReply.ANSWER -> Intent.AnswerCall
                CallReply.DECLINE -> Intent.RejectCall
                CallReply.UNKNOWN -> null
            }
        }

        assertTrue("$correct of ${rows.size} correct, floor $REPLIES_CORRECT", correct >= REPLIES_CORRECT)
        assertTrue("wrong actions: $wrong", wrong.isEmpty())
    }

    private companion object {
        const val COMMANDS_CORRECT = 164
        const val COMMANDS_WRONG = 1
        const val REPLIES_CORRECT = 40
    }
}
