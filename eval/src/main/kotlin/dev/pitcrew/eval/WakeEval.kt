package dev.pitcrew.eval

import dev.pitcrew.core.wake.WakeMatcher
import java.io.File

/**
 * Scores wake policies on the bursts and keyword detections `eval/audio/run_wake.py` produced, with the app's own
 * [WakeMatcher]. A positive stream is a hit when the policy fires on a burst (or detection) overlapping the phrase. Every
 * firing on a negative stream is a false wake; firings within [COOLDOWN] seconds of each other count once.
 */
object WakeEval {
    private const val COOLDOWN = 1.5

    private class Stream(val id: String, val split: String, val kind: String, val source: String, val phrase: String, val condition: String, val start: Double, val end: Double, val seconds: Double)
    private class Burst(val start: Double, val end: Double, val closed: Double, val moonshine: String, val parakeet: String)
    private class Detection(val time: Double, val phrase: String)

    /** One firing: the moment, and the audio it spans, for matching against a positive's phrase window. */
    private class Event(val time: Double, val from: Double, val to: Double)

    private class Input(val bursts: List<Burst>, val detections: Map<String, List<Detection>>)

    private fun interface Policy {
        fun events(input: Input, phrase: String): List<Event>
    }

    private var second = 0
    private var judged = 0

    private fun burstPolicy(sensitivity: Float, decide: (WakeMatcher, Burst) -> Boolean) = Policy { input, phrase ->
        val matcher = WakeMatcher(phrase, sensitivity)
        input.bursts.filter { decide(matcher, it) }.map { Event(it.closed, it.start, it.end) }
    }

    private fun moonshine(m: WakeMatcher, b: Burst) = m.match(b.moonshine) != null

    /** Moonshine's match stands alone when it is near exact; a borderline one needs Parakeet's too. */
    private fun vetoed(m: WakeMatcher, b: Burst, sure: Float): Boolean {
        val e = m.evaluate(b.moonshine)
        judged++
        if (e.match == null) return false
        if (e.bestScore >= sure) return true
        second++
        return m.match(b.parakeet) != null
    }

    /** [vetoed], and a near miss by Moonshine (within [reach] of the threshold) may be rescued by a Parakeet match. */
    private fun vetoedAndRescued(m: WakeMatcher, b: Burst, sure: Float, reach: Float): Boolean {
        val e = m.evaluate(b.moonshine)
        if (e.match != null) return vetoed(m, b, sure)
        judged++
        if (e.bestScore < e.threshold - reach) return false
        second++
        return m.match(b.parakeet) != null
    }

    private fun kws(name: String) = Policy { input, phrase ->
        input.detections[name].orEmpty().filter { it.phrase == phrase }.map { Event(it.time, it.time - 1.5, it.time) }
    }

    /** A keyword detection stands only if a speech model, listening to the same audio, comes near the phrase. */
    private fun kwsVerified(name: String, sensitivity: Float, both: Boolean) = Policy { input, phrase ->
        val matcher = WakeMatcher(phrase, sensitivity)
        input.detections[name].orEmpty().filter { it.phrase == phrase }.mapNotNull { d ->
            val near = input.bursts.filter { d.time >= it.start && d.time <= it.end + 1.5 }
            val ok = near.any { matcher.match(it.moonshine) != null || (both && matcher.match(it.parakeet) != null) }
            if (ok) Event(d.time, d.time - 1.5, d.time) else null
        }
    }

    private fun dedupe(events: List<Event>): List<Event> {
        val out = ArrayList<Event>()
        for (e in events.sortedBy { it.time }) if (out.isEmpty() || e.time - out.last().time > COOLDOWN) out += e
        return out
    }

    /** What both models wrote for each positive Moonshine missed, and for each negative it woke on, for tuning on development. */
    private fun dump(file: File, streams: List<Stream>, bursts: Map<String, List<Burst>>, sensitivity: Float) {
        val rows = ArrayList<List<String>>()
        for (phrase in streams.filter { it.kind == "pos" }.map { it.phrase }.distinct()) {
            val m = WakeMatcher(phrase, sensitivity)
            for (st in streams) {
                if (st.kind == "pos" && st.phrase != phrase) continue
                val here = bursts[st.id].orEmpty()
                if (st.kind == "pos") {
                    val near = here.filter { it.start < st.end + 0.3 && it.end > st.start }
                    if (near.none { m.match(it.moonshine) != null }) {
                        val best = near.maxByOrNull { m.evaluate(it.moonshine).bestScore }
                        rows += listOf("miss", phrase, st.id, best?.let { "%.2f".format(m.evaluate(it.moonshine).bestScore) }.orEmpty(), best?.moonshine.orEmpty(), best?.parakeet.orEmpty())
                    }
                } else {
                    for (b in here.filter { m.match(it.moonshine) != null }) rows += listOf("false", phrase, st.id, "%.2f".format(m.evaluate(b.moonshine).bestScore), b.moonshine, b.parakeet)
                }
            }
        }
        Tsv.write(file, listOf("kind", "phrase", "stream", "score", "moonshine", "parakeet"), rows)
    }

    private fun records(file: String) = Tsv.read(File(file)).records()

    fun run(args: Map<String, List<String>>) {
        fun one(k: String) = args[k]?.firstOrNull()
        val audio = File(one("audio") ?: error("--audio <dir holding wake/>"))
        val split = one("split") ?: "dev"
        val streams = records(File(audio, "wake/streams.tsv").path).filter { it["split"] == split }.map {
            val bytes = File(audio, it["path"]!!).length()
            Stream(it["id"]!!, it["split"]!!, it["kind"]!!, it["source"]!!, it["phrase"].orEmpty(), it["condition"].orEmpty(),
                it["start"]?.toDoubleOrNull() ?: 0.0, it["end"]?.toDoubleOrNull() ?: 0.0, (bytes - 44) / 32000.0)
        }
        val bursts = records(File(audio, "wake/bursts.tsv").path).groupBy { it["stream"]!! }.mapValues { (_, rows) ->
            rows.map { Burst(it["start"]!!.toDouble(), it["end"]!!.toDouble(), it["closed"]!!.toDouble(), it["moonshine"].orEmpty(), it["parakeet"].orEmpty()) }
        }
        val detections = HashMap<String, HashMap<String, MutableList<Detection>>>()
        val kwsNames = ArrayList<String>()
        for (spec in args["kws"].orEmpty()) {
            val (name, file) = spec.split('=', limit = 2)
            kwsNames += name
            for (r in records(file)) detections.getOrPut(r["stream"]!!) { HashMap() }.getOrPut(name) { ArrayList() } += Detection(r["time"]!!.toDouble(), r["phrase"]!!)
        }
        val s = one("sensitivity")?.toFloat() ?: 0.5f
        val policies = LinkedHashMap<String, Policy>()
        policies["moonshine (today)"] = burstPolicy(s) { m, b -> moonshine(m, b) }
        policies["parakeet alone"] = burstPolicy(s) { m, b -> m.match(b.parakeet) != null }
        policies["moonshine, parakeet vetoes <0.95"] = burstPolicy(s) { m, b -> vetoed(m, b, 0.95f) }
        policies["moonshine, parakeet vetoes all"] = burstPolicy(s) { m, b -> vetoed(m, b, 1.01f) }
        policies["veto <0.95 + rescue 0.15"] = burstPolicy(s) { m, b -> vetoedAndRescued(m, b, 0.95f, 0.15f) }
        policies["veto all + rescue 0.15"] = burstPolicy(s) { m, b -> vetoedAndRescued(m, b, 1.01f, 0.15f) }
        policies["veto <0.95 + rescue 0.35"] = burstPolicy(s) { m, b -> vetoedAndRescued(m, b, 0.95f, 0.35f) }
        policies["moonshine + rescue 0.35"] = burstPolicy(s) { m, b -> vetoedAndRescued(m, b, 0f, 0.35f) }
        policies["moonshine + rescue 0.5"] = burstPolicy(s) { m, b -> vetoedAndRescued(m, b, 0f, 0.5f) }
        policies["either model"] = burstPolicy(s) { m, b -> moonshine(m, b) || m.match(b.parakeet) != null }
        for (name in kwsNames) {
            policies["kws $name"] = kws(name)
            policies["kws $name + moonshine"] = kwsVerified(name, minOf(1f, s + 0.5f), both = false)
            policies["kws $name + either asr"] = kwsVerified(name, minOf(1f, s + 0.5f), both = true)
        }

        val only = args["policy"].orEmpty()
        val phrases = streams.filter { it.kind == "pos" }.map { it.phrase }.distinct()
        val negatives = streams.filter { it.kind == "neg" && it.source != "decoy" }
        val decoys = streams.filter { it.source == "decoy" }
        val hours = negatives.sumOf { it.seconds } / 3600
        one("dump")?.let { phraseFile -> dump(File(phraseFile), streams, bursts, s) }
        println("Split $split, sensitivity $s: ${streams.count { it.kind == "pos" }} positive clips, %.2f h of negative audio, ${decoys.size} decoy clips.\n".format(hours))

        val conditions = streams.filter { it.kind == "pos" }.map { it.source }.distinct().sorted()
        val sources = negatives.map { it.source }.distinct().sorted()
        println("| policy | hit rate (95% CI) | false wakes/h | decoys fired | ${phrases.joinToString(" | ") { "$it: hit, FA/h" }} |")
        println("|---|---|---|---|${phrases.joinToString("") { "---|" }}")
        val byCondition = StringBuilder("| policy | ${conditions.joinToString(" | ")} |\n|---|${conditions.joinToString("") { "---|" }}\n")
        val bySource = StringBuilder("| false wakes/h by source (all phrases) | ${sources.joinToString(" | ")} |\n|---|${sources.joinToString("") { "---|" }}\n")
        val cost = StringBuilder()
        for ((name, policy) in policies) {
            if (only.isNotEmpty() && name !in only) continue
            second = 0
            judged = 0
            var hits = 0
            var total = 0
            var falseTotal = 0
            var decoyFired = 0
            var decoyTotal = 0
            val perPhrase = ArrayList<String>()
            val condHits = HashMap<String, Int>()
            val condTotal = HashMap<String, Int>()
            val sourceFalse = HashMap<String, Int>()
            for (phrase in phrases) {
                var h = 0
                var n = 0
                var f = 0
                for (st in streams) {
                    if (st.kind == "pos" && st.phrase != phrase) continue
                    val events = dedupe(policy.events(Input(bursts[st.id].orEmpty(), detections[st.id].orEmpty()), phrase))
                    if (st.kind == "pos") {
                        n++
                        condTotal.merge(st.source, 1, Int::plus)
                        if (events.any { it.from < st.end + 0.3 && it.to > st.start }) {
                            h++
                            condHits.merge(st.source, 1, Int::plus)
                        }
                    } else if (st.source == "decoy") {
                        decoyTotal++
                        if (events.isNotEmpty()) decoyFired++
                    } else {
                        f += events.size
                        sourceFalse.merge(st.source, events.size, Int::plus)
                    }
                }
                hits += h
                total += n
                falseTotal += f
                perPhrase += "${pct(h, n)}, ${"%.2f".format(f / hours)}"
            }
            println("| $name | ${pct(hits, total)} (${wilson(hits, total)}), n=$total | ${"%.2f".format(falseTotal / hours / phrases.size)} | ${pct(decoyFired, decoyTotal)} | ${perPhrase.joinToString(" | ")} |")
            byCondition.appendLine("| $name | ${conditions.joinToString(" | ") { pct(condHits[it] ?: 0, condTotal[it] ?: 0) }} |")
            val sourceHours = negatives.groupBy { it.source }.mapValues { (_, v) -> v.sumOf { it.seconds } / 3600 }
            bySource.appendLine("| $name | ${sources.joinToString(" | ") { "%.2f".format((sourceFalse[it] ?: 0) / sourceHours.getValue(it) / phrases.size) }} |")
            if (judged > 0) cost.appendLine("$name: Parakeet runs on $second of $judged burst judgements (${pct(second, judged)})")
        }
        println()
        println(byCondition)
        println(bySource)
        println("Negative hours by source: " + negatives.groupBy { it.source }.mapValues { (_, v) -> "%.2f".format(v.sumOf { it.seconds } / 3600) })
        println()
        println(cost)
    }
}
