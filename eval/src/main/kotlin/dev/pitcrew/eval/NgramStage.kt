package dev.pitcrew.eval

import dev.pitcrew.core.intent.RouterContext
import dev.pitcrew.driving.router.CommandMapping
import java.io.File
import kotlin.math.ln
import kotlin.math.sqrt

/** A nearest-neighbour classifier over character n-grams and words, TF-IDF weighted, against a bank of example phrases. */
class NgramClassifier(examples: List<Pair<String, String>>) {
    data class Answer(val label: String, val score: Float, val margin: Float)

    private val documents = examples.map { features(it.second) }
    private val idf: Map<String, Float> = HashMap<String, Float>().also { out ->
        val seen = HashMap<String, Int>()
        for (d in documents) for (k in d.keys) seen.merge(k, 1, Int::plus)
        for ((k, n) in seen) out[k] = ln((1f + documents.size) / (1f + n)) + 1f
    }
    private val vectors = examples.indices.map { examples[it].first to weigh(documents[it]) }

    private fun features(text: String): Map<String, Int> {
        val words = text.lowercase().replace(Regex("[^a-z0-9' ]+"), " ").split(' ').filter { it.isNotEmpty() }
        val out = HashMap<String, Int>()
        for (w in words) {
            out.merge("w:$w", 2, Int::plus)
            val padded = " $w "
            for (n in 3..4) for (i in 0..padded.length - n) out.merge(padded.substring(i, i + n), 1, Int::plus)
        }
        for ((a, b) in words.zipWithNext()) out.merge("b:$a $b", 2, Int::plus)
        return out
    }

    private fun weigh(f: Map<String, Int>): Map<String, Float> {
        val unknown = ln(1f + documents.size) + 1f
        val v = f.mapValues { (k, n) -> n * (idf[k] ?: unknown) }
        val norm = sqrt(v.values.fold(0f) { s, x -> s + x * x })
        return if (norm == 0f) v else v.mapValues { it.value / norm }
    }

    fun classify(text: String): Answer {
        val q = weigh(features(text))
        val best = HashMap<String, Float>()
        for ((label, v) in vectors) {
            var dot = 0f
            for ((k, x) in q) dot += x * (v[k] ?: 0f)
            if (dot > (best[label] ?: -1f)) best[label] = dot
        }
        val ranked = best.entries.sortedByDescending { it.value }
        return Answer(ranked[0].key, ranked[0].value, ranked[0].value - (ranked.getOrNull(1)?.value ?: 0f))
    }

    companion object {
        fun bank(file: File) = NgramClassifier(Tsv.read(file).rows.map { it[0] to it[1] })
    }
}

class NgramStage(private val classifier: NgramClassifier, private val minScore: Float, private val minMargin: Float, override val name: String) : Stage2 {
    override fun decide(row: Row, command: String, context: RouterContext): Verdict {
        val a = classifier.classify(command)
        val note = "${a.label} %.2f/%.2f".format(a.score, a.margin)
        if (a.label == "none" || a.score < minScore || a.margin < minMargin) return Verdict.Abstain(note)
        val intent = intentOfWord(a.label) ?: return Verdict.Abstain(note)
        val gated = CommandMapping.gate(intent, command, context)
        return if (gated is dev.pitcrew.core.intent.Intent.FreeForm) Verdict.Abstain("$note gated") else Verdict.Act(gated, Source.CLASSIFIER, a.score, note)
    }
}
