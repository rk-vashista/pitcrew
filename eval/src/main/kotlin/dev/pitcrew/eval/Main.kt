package dev.pitcrew.eval

import dev.pitcrew.core.intent.RulesIntentRouter
import java.io.File
import kotlin.system.exitProcess

private fun usage(): Nothing {
    System.err.println(
        """
        usage: eval commands  --data eval/commands --split dev|heldout|all [--texts file.tsv] [--out dir]
                              [--fg URL] [--fg-min P] [--clf name=file:score:margin]...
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
            one("fg")?.let { url ->
                val fgMin = one("fg-min")?.toDouble() ?: 0.0
                chains += Chain(rules, FunctionGemmaStage(LlmClient(url), fgMin, name = if (fgMin > 0) "functiongemma>=$fgMin" else "functiongemma"))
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
