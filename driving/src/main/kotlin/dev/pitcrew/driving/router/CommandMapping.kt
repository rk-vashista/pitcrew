package dev.pitcrew.driving.router

import dev.pitcrew.core.intent.Intent
import dev.pitcrew.runtime.llama.FunctionCall
import dev.pitcrew.runtime.llama.FunctionDeclaration
import dev.pitcrew.runtime.llama.FunctionParameter

/**
 * The language model's two ways of naming an [Intent]: as a FunctionGemma function call, or as one line
 * of a tiny text grammar for chat models. Both parse strictly: anything unexpected is [Intent.FreeForm].
 */
internal object CommandMapping {
    /** The functions FunctionGemma may call. Descriptions are kept to a few words because every token is prefill time. */
    val declarations: List<FunctionDeclaration> = listOf(
        FunctionDeclaration("read_messages", "Read new messages aloud", listOf(FunctionParameter("from", "Sender name", required = false))),
        FunctionDeclaration(
            "reply", "Reply to the last message",
            listOf(FunctionParameter("text", "What to say"), FunctionParameter("to", "Person to reply to", required = false)),
        ),
        FunctionDeclaration(
            "send_message", "Send a new message",
            listOf(FunctionParameter("contact", "Who to message"), FunctionParameter("text", "What to say")),
        ),
        FunctionDeclaration("play_music", "Play a song, artist or genre", listOf(FunctionParameter("query", "What to play"))),
        FunctionDeclaration("media_play", "Resume playback"),
        FunctionDeclaration("media_pause", "Pause or stop the music"),
        FunctionDeclaration("media_next", "Next song"),
        FunctionDeclaration("media_previous", "Previous song"),
        FunctionDeclaration("answer_call", "Answer the phone call"),
        FunctionDeclaration("reject_call", "Decline the phone call"),
        FunctionDeclaration("current_time", "Tell the time"),
        FunctionDeclaration("stop_driving", "End driving mode"),
        FunctionDeclaration("repeat_last", "Say the last thing again"),
        FunctionDeclaration("help", "Say what you can do"),
        FunctionDeclaration("other_request", "Anything else: questions, chat"),
    )

    const val FUNCTION_SYSTEM = "You route a driver's spoken request. Call exactly one function."

    fun fromCall(call: FunctionCall, original: String): Intent {
        val a = call.arguments
        fun arg(name: String) = a[name]?.trim()?.takeIf { it.isNotEmpty() }
        return when (call.name) {
            "read_messages" -> Intent.ReadMessages(arg("from"))
            "reply" -> Intent.Reply(arg("text").orEmpty(), arg("to"))
            "send_message" -> arg("contact")?.let { Intent.SendMessage(it, arg("text").orEmpty()) } ?: Intent.FreeForm(original)
            "play_music" -> arg("query")?.let { Intent.MediaPlayQuery(it) } ?: Intent.MediaPlay
            "media_play" -> Intent.MediaPlay
            "media_pause" -> Intent.MediaPause
            "media_next" -> Intent.MediaNext
            "media_previous" -> Intent.MediaPrevious
            "answer_call" -> Intent.AnswerCall
            "reject_call" -> Intent.RejectCall
            "current_time" -> Intent.WhatTime
            "stop_driving" -> Intent.Stop
            "repeat_last" -> Intent.Repeat
            "help" -> Intent.Help
            else -> Intent.FreeForm(original)
        }
    }

    const val GRAMMAR_SYSTEM = "Turn the user's request into exactly one line and nothing else. Lines:\n" +
        "read_messages | read_messages: NAME | reply: TEXT | reply_to: NAME | TEXT | send_message: NAME | TEXT | " +
        "play | pause | next | previous | play_query: QUERY | answer | reject | time | stop_driving | repeat | help | other"

    private val line = Regex("""^([a-z_]+)\s*(?::\s*(.+))?$""")

    /** Parses one grammar line, as in `reply_to: Rahul | I'm late`. */
    fun fromLine(output: String, original: String): Intent {
        val first = output.lineSequence().map { it.trim().trim('`') }.firstOrNull { it.isNotEmpty() } ?: return Intent.FreeForm(original)
        // Only the command word is case-insensitive; the argument keeps the model's spelling.
        val colon = first.indexOf(':').takeIf { it > 0 } ?: first.length
        val m = line.matchEntire(first.take(colon).lowercase() + first.drop(colon)) ?: return Intent.FreeForm(original)
        val name = m.groupValues[1]
        val rest = m.groupValues[2].trim().takeIf { it.isNotEmpty() }
        fun two(): Pair<String, String>? = rest?.split('|', limit = 2)?.takeIf { it.size == 2 }?.let { it[0].trim() to it[1].trim() }
        return when (name) {
            "read_messages" -> Intent.ReadMessages(rest)
            "reply" -> rest?.let { Intent.Reply(it) } ?: Intent.FreeForm(original)
            "reply_to" -> two()?.let { (who, text) -> Intent.Reply(text, who) } ?: Intent.FreeForm(original)
            "send_message" -> two()?.let { (who, text) -> Intent.SendMessage(who, text) } ?: Intent.FreeForm(original)
            "play" -> Intent.MediaPlay
            "pause" -> Intent.MediaPause
            "next" -> Intent.MediaNext
            "previous" -> Intent.MediaPrevious
            "play_query" -> rest?.let { Intent.MediaPlayQuery(it) } ?: Intent.FreeForm(original)
            "answer" -> Intent.AnswerCall
            "reject" -> Intent.RejectCall
            "time" -> Intent.WhatTime
            "stop_driving" -> Intent.Stop
            "repeat" -> Intent.Repeat
            "help" -> Intent.Help
            else -> Intent.FreeForm(original)
        }
    }
}
