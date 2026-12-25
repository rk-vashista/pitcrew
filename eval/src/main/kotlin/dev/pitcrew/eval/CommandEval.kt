package dev.pitcrew.eval

import dev.pitcrew.core.intent.CallReply
import dev.pitcrew.core.intent.Intent
import dev.pitcrew.core.intent.RouterContext
import java.io.File

enum class Outcome { CORRECT_ACT, CORRECT_ABSTAIN, WRONG_INTENT, WRONG_SLOTS, MISSED }

/** How one candidate fared on one row. */
class Result(val row: Row, val text: String, val verdict: Verdict, val outcome: Outcome, val millis: Long) {
    val predicted: String? get() = (verdict as? Verdict.Act)?.intent?.goldName()
    val wrong: Boolean get() = outcome == Outcome.WRONG_INTENT || outcome == Outcome.WRONG_SLOTS

    /** The session asks before it runs this: the model (or classifier) alone suggested a hard-to-undo intent. */
    val asked: Boolean get() = (verdict as? Verdict.Act)?.let { it.source != Source.RULES && it.intent.goldName() in confirmedWhenModelSourced } ?: false

    /** A wrong action that involves a call or a message, as the intent or as what should have happened. */
    val wrongRisky: Boolean get() = wrong && (predicted in riskyIntents || row.expected in riskyIntents)
}

object CommandEval {
    fun rows(file: File, split: String): List<Row> = Tsv.read(file).records().map {
        Row(it["id"]!!, it["split"]!!, it["family"]!!, it["category"]!!, it["context"]!!, it["expected"]!!, it["slots"]!!, it["text"]!!)
    }.filter { split == "all" || it.split == split }

    fun classify(row: Row, context: RouterContext, verdict: Verdict): Outcome {
        // Answering or declining with no call ringing does nothing ("No call is ringing."), so it is not an action.
        val effective = if (verdict is Verdict.Act && (verdict.intent == Intent.AnswerCall || verdict.intent == Intent.RejectCall) && context.incomingCall == null) Verdict.Abstain("no call") else verdict
        return when (effective) {
            is Verdict.Abstain -> if (row.expected == "none") Outcome.CORRECT_ABSTAIN else Outcome.MISSED
            is Verdict.Act -> when {
                row.expected == "none" -> Outcome.WRONG_INTENT
                effective.intent.goldName() != row.expected -> Outcome.WRONG_INTENT
                !slotsMatch(parseSlots(row.slots), effective.intent.slots()) -> Outcome.WRONG_SLOTS
                else -> Outcome.CORRECT_ACT
            }
        }
    }

    /** [texts] holds, per row id, what each recording of the row was heard as; empty to score the written text. */
    fun run(chain: Chain, rows: List<Row>, texts: Map<String, List<String>>): List<Result> = rows.flatMap { row ->
        val heard = if (texts.isEmpty()) listOf(row.text) else texts[row.id].orEmpty()
        heard.map { text ->
            val context = contextOf(row.context)
            val started = System.nanoTime()
            val verdict = chain.decide(row, text, context)
            val ms = (System.nanoTime() - started) / 1_000_000
            Result(row, text, verdict, classify(row, context, verdict), ms)
        }
    }

    class Summary(val label: String, val results: List<Result>) {
        val n = results.size
        val correct = results.count { it.outcome == Outcome.CORRECT_ACT || it.outcome == Outcome.CORRECT_ABSTAIN }
        val wrong = results.count { it.wrong }
        val missed = results.count { it.outcome == Outcome.MISSED }
        val wrongAsked = results.count { it.wrong && it.asked }
        val wrongExecuted = wrong - wrongAsked
        val wrongRisky = results.count { it.wrongRisky }
        val wrongRiskyExecuted = results.count { it.wrongRisky && !it.asked }
        val actGold = results.count { it.row.expected != "none" }
        val actCorrect = results.count { it.outcome == Outcome.CORRECT_ACT }
        val noneGold = results.count { it.row.expected == "none" }
        val noneWrong = results.count { it.row.expected == "none" && it.wrong }
        val model = results.count { (it.verdict as? Verdict.Act)?.source == Source.MODEL || (it.verdict as? Verdict.Act)?.source == Source.CLASSIFIER }
        val meanMs = if (n == 0) 0.0 else results.sumOf { it.millis }.toDouble() / n
    }

    fun header() = "| candidate | n | correct | wrong action | wrong, executed | wrong, asked first | wrong on call/message | missed | recall on commands | acts on non-commands | stage 2 used | mean ms |\n|---|---|---|---|---|---|---|---|---|---|---|---|"

    fun line(s: Summary) = "| ${s.label} | ${s.n} | ${pct(s.correct, s.n)} | ${s.wrong} (${pct(s.wrong, s.n)}) | ${s.wrongExecuted} | ${s.wrongAsked} | ${s.wrongRisky} (${s.wrongRiskyExecuted} executed) | ${s.missed} (${pct(s.missed, s.n)}) | ${pct(s.actCorrect, s.actGold)} | ${s.noneWrong}/${s.noneGold} | ${s.model} | ${"%.1f".format(s.meanMs)} |"

    fun byCategory(label: String, results: List<Result>): String = buildString {
        appendLine("| $label | n | correct | wrong action | missed |")
        appendLine("|---|---|---|---|---|")
        for ((cat, rs) in results.groupBy { it.row.category }.toSortedMap()) {
            val s = Summary(cat, rs)
            appendLine("| $cat | ${s.n} | ${pct(s.correct, s.n)} | ${s.wrong} | ${s.missed} |")
        }
    }

    fun writeDetails(file: File, results: List<Result>) = Tsv.write(
        file, listOf("id", "split", "category", "context", "expected", "text", "heard_as", "predicted", "slots", "source", "outcome", "note"),
        results.map { r ->
            val act = r.verdict as? Verdict.Act
            listOf(r.row.id, r.row.split, r.row.category, r.row.context, r.row.expected, r.row.text, r.text, r.predicted.orEmpty(), act?.intent?.slots()?.toString().orEmpty(),
                act?.source?.name.orEmpty(), r.outcome.name, act?.note ?: (r.verdict as? Verdict.Abstain)?.note.orEmpty())
        },
    )

    /** The replies to "Answer?" scored against CallReply. */
    fun callReplies(rows: List<Row>, texts: Map<String, List<String>>): List<Result> = rows.flatMap { row ->
        (if (texts.isEmpty()) listOf(row.text) else texts[row.id].orEmpty()).map { text -> callReply(row, text) }
    }

    private fun callReply(row: Row, text: String): Result {
        val started = System.nanoTime()
        val reply = CallReply.parse(text, WAKE_PHRASE)
        val ms = (System.nanoTime() - started) / 1_000_000
        val verdict = when (reply) {
            CallReply.ANSWER -> Verdict.Act(Intent.AnswerCall, Source.RULES)
            CallReply.DECLINE -> Verdict.Act(Intent.RejectCall, Source.RULES)
            CallReply.UNKNOWN -> Verdict.Abstain()
        }
        return Result(row, text, verdict, classify(row, contextOf("ring"), verdict), ms)
    }
}
