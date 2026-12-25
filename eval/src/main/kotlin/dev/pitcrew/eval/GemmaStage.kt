package dev.pitcrew.eval

import dev.pitcrew.core.intent.Intent
import dev.pitcrew.core.intent.RouterContext
import dev.pitcrew.driving.router.CommandMapping

/** Gemma 3 1B held to one line of a small grammar, with an explicit `unknown`. */
class GemmaStage(private val llm: LlmClient, private val minProbability: Double = 0.0, override val name: String = "gemma1b-grammar") : Stage2 {
    override fun decide(row: Row, command: String, context: RouterContext): Verdict {
        val prompt = "<bos><start_of_turn>user\n$INSTRUCTION\nRequest: ${command.replace("<", " ")}<end_of_turn>\n<start_of_turn>model\n"
        val done = llm.complete(prompt, 24, listOf("<end_of_turn>"), GRAMMAR)
        val line = done.text.trim().lineSequence().firstOrNull().orEmpty()
        val p = done.tokenProbs.fold(1.0) { a, t -> a * t.second }
        val word = line.substringBefore(':').trim()
        val arg = line.substringAfter(':', "").trim().takeIf { it.isNotEmpty() }
        val note = "$line p=%.2f".format(p)
        val intent = intentOfWord(word, arg) ?: return Verdict.Abstain(note)
        // A query the driver did not say is an invention.
        if (intent is Intent.MediaPlayQuery && !command.lowercase().contains(intent.query.lowercase())) return Verdict.Abstain("$note invented")
        val gated = CommandMapping.gate(intent, command, context)
        if (gated is Intent.FreeForm) return Verdict.Abstain("$note gated")
        if (p < minProbability) return Verdict.Abstain("$note below $minProbability")
        return Verdict.Act(gated, Source.MODEL, p.toFloat(), note)
    }

    companion object {
        val INSTRUCTION = """
            You sort what a car driver said into one command. Answer with exactly one word from the list. Answer unknown when the
            words are not a request to the assistant: conversation, questions, things you cannot do (calls, navigation, alarms), or
            unclear speech. When in doubt answer unknown.
            Commands: pause, play, next, previous, volume_up, volume_down, mute, unmute, time, read_messages, answer, reject,
            repeat, help, stop_driving, unknown, play_query: what to play.
            Examples:
            "kill the radio" = pause
            "I want some songs" = play
            "give me a different one" = next
            "the one before this" = previous
            "can't hear it" = volume_up
            "not so loud" = volume_down
            "who has texted me" = read_messages
            "put on some Lata Mangeshkar" = play_query: Lata Mangeshkar
            "call my brother" = unknown
            "we should stop for lunch" = unknown
            "he was telling me about that song" = unknown
            "what's the capital of Spain" = unknown
        """.trimIndent()

        val GRAMMAR = """
            root ::= "pause" | "play" | "next" | "previous" | "volume_up" | "volume_down" | "mute" | "unmute" | "time" | "read_messages" | "answer" | "reject" | "repeat" | "help" | "stop_driving" | "unknown" | "play_query: " [a-zA-Z0-9' ]+
        """.trimIndent()
    }
}
