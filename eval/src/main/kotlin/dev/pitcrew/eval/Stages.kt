package dev.pitcrew.eval

import dev.pitcrew.core.intent.CallReply
import dev.pitcrew.core.intent.CommandText
import dev.pitcrew.core.intent.Intent
import dev.pitcrew.core.intent.RouterContext
import dev.pitcrew.core.intent.RulesIntentRouter
import dev.pitcrew.driving.router.CommandMapping
import dev.pitcrew.runtime.llama.FunctionGemmaPrompt
import java.io.File

/** One utterance to route. */
data class Row(val id: String, val split: String, val family: String, val category: String, val context: String, val expected: String, val slots: String, val text: String)

enum class Source { RULES, CLASSIFIER, MODEL }

/** What a candidate did: nothing, or an [intent] from [source]. [note] and [confidence] are for the details file. */
sealed interface Verdict {
    data class Abstain(val note: String = "") : Verdict
    data class Act(val intent: Intent, val source: Source, val confidence: Float = 1f, val note: String = "") : Verdict
}

/** A second opinion on what the rules did not settle. */
interface Stage2 {
    val name: String
    fun decide(row: Row, command: String, context: RouterContext): Verdict
}

/** The wake phrase the session strips from the front of a command. */
const val WAKE_PHRASE = "Ok Buddy"

/**
 * The production order, as in `CompositeIntentRouter`: rules first, then [stage2] when the rules are not confident
 * (below 0.7, or no command). With [keepWeakHunch] a weak rules guess stands when the second stage has nothing, as it
 * does in the app today.
 */
class Chain(val rules: RulesIntentRouter, val stage2: Stage2?, val keepWeakHunch: Boolean = true, val label: String = "rules" + (stage2?.let { "+" + it.name } ?: "")) {
    fun decide(row: Row, text: String, context: RouterContext): Verdict {
        val command = CommandText.strip(text, WAKE_PHRASE)
        if (command.isEmpty()) return Verdict.Abstain("only the wake phrase")
        if (context.incomingCall != null) return ringing(text, command, context)
        val fast = rules.match(command, context)
        if (fast.confidence >= 0.7f && fast.intent !is Intent.FreeForm) return Verdict.Act(fast.intent, Source.RULES, fast.confidence)
        val slow = stage2?.decide(row, command, context) ?: Verdict.Abstain()
        if (slow is Verdict.Act) return slow
        if (keepWeakHunch && fast.intent !is Intent.FreeForm) return Verdict.Act(fast.intent, Source.RULES, fast.confidence, "weak rules hunch")
        return slow
    }

    /** While a call rings the session reads only answer or decline (`handleRingingReply`): CallReply, then the rules. */
    private fun ringing(text: String, command: String, context: RouterContext): Verdict {
        val reply = CallReply.parse(text, WAKE_PHRASE)
        if (reply == CallReply.ANSWER) return Verdict.Act(Intent.AnswerCall, Source.RULES, note = "call reply")
        if (reply == CallReply.DECLINE) return Verdict.Act(Intent.RejectCall, Source.RULES, note = "call reply")
        val peek = rules.match(command, context)
        val call = peek.intent == Intent.AnswerCall || peek.intent == Intent.RejectCall
        return if (call && peek.confidence >= 0.7f) Verdict.Act(peek.intent, Source.RULES) else Verdict.Abstain("ringing")
    }
}

/** FunctionGemma as the app runs it: the primed call, greedy, then `CommandMapping.fromCall` and `gate`. */
class FunctionGemmaStage(private val llm: LlmClient, private val minProbability: Double = 0.0, override val name: String = "functiongemma") : Stage2 {
    override fun decide(row: Row, command: String, context: RouterContext): Verdict {
        val done = llm.complete(CommandMapping.functionPrompt(command), 48, FunctionGemmaPrompt.stopStrings)
        val text = done.text.let { if (it.startsWith(FunctionGemmaPrompt.CALL_PRIMER)) it else FunctionGemmaPrompt.CALL_PRIMER + it }
        val call = FunctionGemmaPrompt.parseCalls(text).firstOrNull() ?: return Verdict.Abstain("no call: $text")
        // The probability of the function name: every token up to the opening brace.
        var p = 1.0
        var seen = ""
        for ((tok, prob) in done.tokenProbs) {
            if (seen.contains('{')) break
            seen += tok
            p *= prob
        }
        val mapped = CommandMapping.fromCall(call, command)
        val gated = CommandMapping.gate(mapped, command, context)
        val note = "${call.name}${call.arguments} p=%.2f".format(p)
        if (gated is Intent.FreeForm) return Verdict.Abstain(note)
        if (p < minProbability) return Verdict.Abstain("$note below $minProbability")
        return Verdict.Act(gated, Source.MODEL, p.toFloat(), note)
    }
}

/** A Python-side classifier's answers, read from a file of `command <tab> label <tab> score <tab> margin`. */
class PrecomputedStage(file: File, private val minScore: Double, private val minMargin: Double, override val name: String) : Stage2 {
    private data class Answer(val label: String, val score: Double, val margin: Double)

    private val answers: Map<String, Answer> = Tsv.read(file).rows.associate { it[0] to Answer(it[1], it[2].toDouble(), it[3].toDouble()) }

    override fun decide(row: Row, command: String, context: RouterContext): Verdict {
        val a = answers[command] ?: return Verdict.Abstain("no answer")
        if (a.label == "none" || a.score < minScore || a.margin < minMargin) return Verdict.Abstain("${a.label} %.2f/%.2f".format(a.score, a.margin))
        val intent = intentOfWord(a.label) ?: return Verdict.Abstain("${a.label}: needs slots")
        return Verdict.Act(CommandMapping.gate(intent, command, context), Source.CLASSIFIER, a.score.toFloat(), "${a.label} %.2f/%.2f".format(a.score, a.margin))
    }
}
