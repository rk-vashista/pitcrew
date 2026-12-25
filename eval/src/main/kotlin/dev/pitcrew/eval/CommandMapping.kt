package dev.pitcrew.driving.router

import dev.pitcrew.core.intent.Intent
import dev.pitcrew.core.intent.RouterContext
import dev.pitcrew.runtime.llama.FunctionCall
import dev.pitcrew.runtime.llama.FunctionDeclaration
import dev.pitcrew.runtime.llama.FunctionExample
import dev.pitcrew.runtime.llama.FunctionGemmaPrompt
import dev.pitcrew.runtime.llama.FunctionParameter

/**
 * Kept for the evaluation only: the app routed with this until rules alone measured better (eval/README.md).
 *
 * The language model's two ways of naming an [Intent]: as a FunctionGemma function call, or as one line
 * of a tiny text grammar for chat models. Both parse strictly: anything unexpected is [Intent.FreeForm].
 */
internal object CommandMapping {
    /**
     * The functions FunctionGemma may call. Measured on the 270M model, accuracy falls as the list grows
     * (about 8 correct in 24 with 15 functions, about 12 with 7), so this is the few things rules cannot
     * enumerate and words the driver might use: media, messages, calls, the time. `reply`, `send_message`,
     * `repeat_last` and `help` are left out on purpose: they need free text or are caught by rules, and
     * `help` was where the model dumped everything it did not understand. [fromCall] still maps them, and
     * the older `media_*` names, in case a model volunteers one.
     *
     * Names read like the words a driver says, and each description ends with a few of those words in
     * brackets, because this model matches words far better than it follows a description. Every token
     * here is evaluated once per session ([functionPrefix] is cached), not per request.
     */
    val declarations: List<FunctionDeclaration> = listOf(
        FunctionDeclaration(
            "read_messages", "Read new messages (texted, pinged, inbox, what did I miss)",
            listOf(FunctionParameter("from", "Sender name", required = false)),
        ),
        FunctionDeclaration(
            "play_music", "Play a song, artist or genre (put on, throw on)",
            listOf(FunctionParameter("query", "What to play")),
        ),
        FunctionDeclaration("pause_music", "Pause or mute the music (hush, quiet, shush)"),
        FunctionDeclaration("next_song", "Skip to the next song (skip, something else, tired of this song)"),
        FunctionDeclaration("previous_song", "Go back to the previous song"),
        FunctionDeclaration("continue_music", "Resume the music (keep going, unpause)"),
        FunctionDeclaration("answer_call", "Answer the call"),
        FunctionDeclaration("reject_call", "Decline the call"),
        FunctionDeclaration("current_time", "Say the time"),
        FunctionDeclaration("stop_driving", "End driving mode"),
        FunctionDeclaration("answer_question", "Anything else: questions, small talk"),
    )

    /**
     * Said in the developer turn, with [examples]. Written for a model that, asked for a function it
     * cannot find, would rather apologise ("I cannot assist ...") than guess.
     */
    const val FUNCTION_INSTRUCTION = "Always call one function that fits, even for casual wording. Never apologize or explain."

    /** One worked example per function, in the model's own call syntax. Kept free of the phrasings the tests use. */
    val examples: List<FunctionExample> = listOf(
        FunctionExample("shush the radio", FunctionCall("pause_music", emptyMap())),
        FunctionExample("skip this one", FunctionCall("next_song", emptyMap())),
        FunctionExample("did anyone text me", FunctionCall("read_messages", emptyMap())),
        FunctionExample("put on some Arijit Singh", FunctionCall("play_music", mapOf("query" to "Arijit Singh"))),
        FunctionExample("what's the capital of Spain", FunctionCall("answer_question", emptyMap())),
    )

    /**
     * The developer turn: instruction, [examples] and [declarations]. The same text on every request, so the
     * reasoner keeps it cached ([dev.pitcrew.core.GenerationOptions.cachePrefix]) and each request only
     * evaluates its own few tokens. Changing anything above changes this text, which discards the cache.
     */
    val functionPrefix: String by lazy { FunctionGemmaPrompt.buildPrefix(declarations, FUNCTION_INSTRUCTION, examples) }

    /** The whole prompt for [utterance]: [functionPrefix], then the request with the call already begun. */
    fun functionPrompt(utterance: String): String = functionPrefix + FunctionGemmaPrompt.userTurn(utterance, primeCall = true)

    /** Words that, said by the driver, mean "my messages". Reading them out is harmless if the guess is wrong. */
    private val messageWords = Regex("""\b(?:messages?|texts?|texted|texting|pinged|pings?|inbox|whatsapps?|dms?)\b""", RegexOption.IGNORE_CASE)

    /**
     * What the model writes for an argument it has nothing for: it copies the parameter's description or
     * a bare placeholder. Seen on a Pixel: `read_messages{from:"sender name"}` for "has anybody pinged me".
     */
    private val placeholders = setOf(
        "sender name", "sender", "name", "contact", "person", "who", "anyone", "anybody", "everyone", "none", "null", "n/a", "unknown",
        "what to play", "query", "song", "music", "a song", "some music", "something", "anything",
    )

    /** "This track", "that one": a way of pointing at the current song, which no catalogue search can find. */
    private val pointingAtThisSong = Regex("""^(?:this|that|the current|the)(?: (?:song|track|tune|one|music))?$""", RegexOption.IGNORE_CASE)

    /** A "song" that is really the driver's complaint about the current one ("awful"): a skip, not a search. */
    private val complaint = Regex("""^(?:awful|terrible|boring|bad|horrible|annoying|the worst|too loud|too slow|sucks?|rubbish|trash)$""", RegexOption.IGNORE_CASE)

    private val dislike = Regex("""\b(?:sick|tired|bored) of\b|\b(?:awful|terrible|boring|sucks?|hate|something else|something different|another|different)\b""", RegexOption.IGNORE_CASE)

    /** A "song" the model invented because the driver asked for another one: that is a skip, not a search. */
    private val anotherOne = Regex(
        """^(?:some ?thing|another|different|other|new|a different|something else|anything)(?: (?:song|one|track|tune|music|else|different|new|instead))*$""",
        RegexOption.IGNORE_CASE,
    )

    /** What has to be true of an utterance for the model to be believed that it means "end driving mode". */
    private val endsDriving = Regex("""\b(?:driving|drive|pitcrew|pit crew|session|assistant)\b""", RegexOption.IGNORE_CASE)

    /**
     * Rules out what the model can only guess. With the call primed it cannot decline, so for "stop" or "I'm
     * home" it will name something: a call can only be answered or declined while one rings, and driving mode
     * is only ended by words that are about it ("stop driving", never "stop" or "please stop talking").
     * Everything else it names is harmless to get wrong (a skip, the time, reading messages out).
     */
    fun gate(intent: Intent, original: String, context: RouterContext): Intent = when (intent) {
        Intent.AnswerCall, Intent.RejectCall -> if (context.incomingCall != null) intent else Intent.FreeForm(original)
        Intent.Stop -> if (endsDriving.containsMatchIn(original)) intent else Intent.FreeForm(original)
        else -> intent
    }

    /** Names the model has been seen to use for what [declarations] spell otherwise, plus the functions left out of it. */
    fun fromCall(call: FunctionCall, original: String): Intent {
        val a = call.arguments
        fun arg(name: String) = a[name]?.trim()?.takeIf { it.isNotEmpty() && it.lowercase() !in placeholders }
        // Near misses, applied only where the driver's own words make the guess safe: `help` or an
        // unknown name for an utterance that mentions messages is a request to read them.
        fun nearMiss(): Intent = if (messageWords.containsMatchIn(original)) Intent.ReadMessages() else Intent.FreeForm(original)
        return when (call.name) {
            "read_messages" -> Intent.ReadMessages(arg("from"))
            "reply" -> Intent.Reply(arg("text").orEmpty(), arg("to"))
            "send_message" -> arg("contact")?.let { Intent.SendMessage(it, arg("text").orEmpty()) } ?: Intent.FreeForm(original)
            "play_music" -> when (val query = arg("query")) {
                null -> Intent.MediaPlay
                else -> when {
                    anotherOne.matches(query) || complaint.matches(query) -> Intent.MediaNext
                    // "Play this track" is "carry on"; the same words next to a complaint are "skip it".
                    pointingAtThisSong.matches(query) -> if (dislike.containsMatchIn(original)) Intent.MediaNext else Intent.MediaPlay
                    else -> Intent.MediaPlayQuery(query)
                }
            }
            "continue_music", "media_play" -> Intent.MediaPlay
            "pause_music", "media_pause" -> Intent.MediaPause
            "next_song", "media_next" -> Intent.MediaNext
            "previous_song", "media_previous" -> Intent.MediaPrevious
            "answer_call" -> Intent.AnswerCall
            "reject_call" -> Intent.RejectCall
            "current_time" -> Intent.WhatTime
            "stop_driving" -> Intent.Stop
            "repeat_last" -> Intent.Repeat
            "help" -> if (messageWords.containsMatchIn(original)) Intent.ReadMessages() else Intent.Help
            "answer_question", "other_request" -> Intent.FreeForm(original)
            else -> nearMiss()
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
