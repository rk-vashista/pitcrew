package dev.pitcrew.eval

import dev.pitcrew.core.intent.RulesIntentRouter
import java.io.File
import kotlin.system.exitProcess

private fun usage(): Nothing {
    System.err.println(
        """
        usage: eval commands  --data eval/commands --split dev|heldout|all [--texts file.tsv] [--out dir]
                              [--fg URL [--fg-min P,P]] [--gemma URL [--gemma-min P,P]]
                              [--bank eval/commands/bank.tsv --ngram score/margin,...] [--clf name=file:score:margin]...
               eval dump --data eval/commands --texts file.tsv          (the commands a second stage would be given)
               eval callreplies --data eval/commands --split dev|heldout|all [--texts file.tsv]
               eval wake ...                                  (see WakeEval)
        """.trimIndent(),
    )
    exitProcess(2)
}

/** `--flag value` pairs; a flag may repeat. */
fun parseArgs(args: List<String>): Map<String, List<String>> {
    val out = LinkedHashMap<String, MutableList<String>>()
    var i = 0
    while (i < args.size) {
        require(args[i].startsWith("--")) { "unexpected ${args[i]}" }
        out.getOrPut(args[i].removePrefix("--")) { ArrayList() } += args.getOrElse(i + 1) { "" }
        i += 2
    }
    return out
}

fun main(argv: Array<String>) {
    if (argv.isEmpty()) usage()
    val mode = argv[0]
    val a = parseArgs(argv.drop(1))
    fun one(k: String) = a[k]?.firstOrNull()
    when (mode) {
        "commands" -> {
            val split = one("split") ?: "all"
            val rows = CommandEval.rows(File(one("data") ?: "eval/commands", "commands.tsv"), split)
            val texts = one("texts")?.let { f -> Tsv.read(File(f)).rows.groupBy({ it[0] }, { it.getOrElse(1) { "" } }) } ?: emptyMap()
            val rules = RulesIntentRouter()
            val chains = ArrayList<Chain>()
            chains += Chain(rules, null)
            fun thresholds(k: String) = one(k)?.split(',')?.map { it.toDouble() } ?: listOf(0.0)
            one("fg")?.let { url ->
                val llm = LlmClient(url)
                for (m in thresholds("fg-min")) chains += Chain(rules, FunctionGemmaStage(llm, m, name = if (m > 0) "functiongemma>=$m" else "functiongemma"))
            }
            one("gemma")?.let { url ->
                val llm = LlmClient(url)
                for (m in thresholds("gemma-min")) chains += Chain(rules, GemmaStage(llm, m, name = if (m > 0) "gemma1b>=$m" else "gemma1b-grammar"))
            }
            one("bank")?.let { file ->
                val classifier = NgramClassifier.bank(File(file))
                for (spec in one("ngram")!!.split(',')) {
                    val (score, margin) = spec.split('/')
                    chains += Chain(rules, NgramStage(classifier, score.toFloat(), margin.toFloat(), "ngram $spec"))
                }
            }
            for (spec in a["clf"].orEmpty()) {
                val (name, rest) = spec.split('=', limit = 2)
                val (file, score, margin) = rest.split(':')
                chains += Chain(rules, PrecomputedStage(File(file), score.toDouble(), margin.toDouble(), name))
            }
            println("Split: $split, ${rows.size} utterances${if (texts.isNotEmpty()) ", heard as in ${one("texts")}" else ""}\n")
            println(CommandEval.header())
            val all = chains.map { c -> c to CommandEval.run(c, rows, texts) }
            for ((c, rs) in all) println(CommandEval.line(CommandEval.Summary(c.label, rs)))
            println()
            for ((c, rs) in all) {
                println(CommandEval.byCategory(c.label, rs))
                one("out")?.let { CommandEval.writeDetails(File(it, "details-${c.label.replace(Regex("[^A-Za-z0-9.>=+-]"), "_")}-$split.tsv"), rs) }
            }
        }
        "dump" -> {
            val rows = CommandEval.rows(File(one("data") ?: "eval/commands", "commands.tsv"), one("split") ?: "all")
            val texts = one("texts")?.let { f -> Tsv.read(File(f)).rows.groupBy({ it[0] }, { it.getOrElse(1) { "" } }) } ?: emptyMap()
            rows.flatMap { r -> if (texts.isEmpty()) listOf(r.text) else texts[r.id].orEmpty() }
                .map { dev.pitcrew.core.intent.CommandText.strip(it, WAKE_PHRASE) }.filter { it.isNotEmpty() }.distinct().forEach(::println)
        }
        "callreplies" -> {
            val split = one("split") ?: "all"
            val rows = CommandEval.rows(File(one("data") ?: "eval/commands", "callreplies.tsv"), split)
            val texts = one("texts")?.let { f -> Tsv.read(File(f)).rows.groupBy({ it[0] }, { it.getOrElse(1) { "" } }) } ?: emptyMap()
            val rs = CommandEval.callReplies(rows, texts)
            println(CommandEval.header())
            println(CommandEval.line(CommandEval.Summary("CallReply", rs)))
            println()
            println(CommandEval.byCategory("CallReply", rs))
            for (r in rs.filter { it.wrong || it.outcome == Outcome.MISSED }) println("${r.row.id} ${r.outcome} expected=${r.row.expected} heard=\"${r.text}\"")
        }
        "wake" -> WakeEval.run(a)
        else -> usage()
    }
}
