package dev.pitcrew.core.wake

/**
 * Where the wake phrase was found in a transcript.
 *
 * @property score how close the match is, `0..1`, where 1 is every word spelled as the phrase.
 * @property command what was said after the phrase in the same breath, as transcribed, or empty.
 * @property leadingWords how many words came before the phrase.
 * @property endIndex index in [text] just after the last character of the phrase.
 */
public data class WakeMatch(
    val score: Float,
    val command: String,
    val leadingWords: Int,
    val endIndex: Int,
)

/**
 * Decides whether a speech-to-text transcript contains the wake phrase. Recognisers do not spell a
 * made-up name the same way twice ("Pitcrew", "pit crew", "pick crew", "Pete crew"), so the match is
 * tolerant instead of exact:
 *
 * - case and punctuation are ignored, and the transcript is cut into words;
 * - the phrase and the transcript are aligned word by word, where one phrase word may match two
 *   spoken words ("pitcrew" as "pit crew") and two phrase words may match one ("pit crew" as "pitcrew");
 * - a pair of words is as similar as the better of two measures: edit similarity of the letters, and
 *   edit similarity of a consonant skeleton, which is blind to vowel spelling and to look-alike
 *   spellings of one sound ("c" and "k", "ph" and "f");
 * - the phrase must start within [maxLeadingWords] words, so "so I told him hey pitcrew" is not a wake.
 *
 * The acceptance threshold comes from the user's sensitivity setting, see [thresholdFor].
 *
 * @param phrase the wake phrase, already valid per [WakePhrase].
 * @param sensitivity `0..1`, higher accepts looser matches and so also more false wakes.
 */
public class WakeMatcher(phrase: String, sensitivity: Float = 0.5f, private val maxLeadingWords: Int = 2) {
    private val phraseWords: List<String> = WakePhrase.words(phrase).map { it.lowercase() }
    private val threshold: Float = thresholdFor(sensitivity)

    init {
        require(phraseWords.size >= 2) { "A wake phrase needs at least two words" }
    }

    /** The first match in [text], or null. */
    public fun match(text: String): WakeMatch? {
        val heard = TOKEN.findAll(text).map { Token(it.value.lowercase(), it.range.first, it.range.last + 1) }.toList()
        if (heard.isEmpty()) return null
        var best: Candidate? = null
        for (start in 0..minOf(maxLeadingWords, heard.size - 1)) {
            val c = align(heard, start) ?: continue
            if (best == null || c.score > best.score) best = c
            if (c.score >= EXACT) break
        }
        val found = best ?: return null
        val last = heard[found.endToken - 1]
        val rest = text.substring(last.end).trimStart { !it.isLetterOrDigit() }.trim()
        return WakeMatch(found.score, rest, found.startToken, last.end)
    }

    private data class Token(val word: String, val start: Int, val end: Int)

    private data class Candidate(val score: Float, val startToken: Int, val endToken: Int)

    /** Best alignment of the whole phrase starting exactly at [start], or null if no alignment is good enough. */
    private fun align(heard: List<Token>, start: Int): Candidate? {
        val n = phraseWords.size
        // best[a][b]: the best (summed weighted similarity, total weight) matching the first a phrase words to heard[start until start+b].
        val unreachable = -1f
        val sum = Array(n + 1) { FloatArray(MAX_SPAN * n + 2) { unreachable } }
        val weight = Array(n + 1) { FloatArray(MAX_SPAN * n + 2) }
        val minGroup = Array(n + 1) { FloatArray(MAX_SPAN * n + 2) }
        val span = heard.size - start
        sum[0][0] = 0f
        minGroup[0][0] = 1f
        var result: Candidate? = null
        for (a in 0 until n) {
            for (b in 0..minOf(span, MAX_SPAN * n)) {
                if (sum[a][b] < 0f) continue
                for (da in 1..MAX_SPAN) {
                    if (a + da > n) break
                    for (db in 1..MAX_SPAN) {
                        if (b + db > span) break
                        val said = (0 until db).joinToString("") { heard[start + b + it].word }
                        val want = (0 until da).joinToString("") { phraseWords[a + it] }
                        val sim = similarity(want, said)
                        val w = want.length.toFloat()
                        val total = sum[a][b] + sim * w
                        val ww = weight[a][b] + w
                        val worst = minOf(minGroup[a][b], sim)
                        val avgNew = total / ww
                        val avgOld = if (sum[a + da][b + db] < 0f) -1f else sum[a + da][b + db] / weight[a + da][b + db]
                        if (avgNew > avgOld) {
                            sum[a + da][b + db] = total
                            weight[a + da][b + db] = ww
                            minGroup[a + da][b + db] = worst
                        }
                    }
                }
            }
        }
        for (b in 1..minOf(span, MAX_SPAN * n)) {
            if (sum[n][b] < 0f) continue
            val score = sum[n][b] / weight[n][b]
            if (score >= threshold && minGroup[n][b] >= threshold - GROUP_SLACK && (result == null || score > result.score)) {
                result = Candidate(score, start, start + b)
            }
        }
        return result
    }

    public companion object {
        private val TOKEN = Regex("\\p{L}+")
        private const val MAX_SPAN = 2
        private const val EXACT = 0.999f
        private const val GROUP_SLACK = 0.12f

        /** Acceptance threshold for [sensitivity]: 0 wants a near-exact match (0.92), 1 accepts 0.65, 0.5 is 0.79. */
        public fun thresholdFor(sensitivity: Float): Float {
            val s = if (sensitivity.isNaN()) 0.5f else sensitivity.coerceIn(0f, 1f)
            return 0.92f - 0.27f * s
        }

        /** How alike two lowercase letter strings sound and look, `0..1`. */
        internal fun similarity(a: String, b: String): Float {
            if (a == b) return 1f
            val letters = editSimilarity(a, b)
            val ka = Phonetic.skeleton(a)
            val kb = Phonetic.skeleton(b)
            val skeleton = if (ka.isEmpty() || kb.isEmpty()) 0f else editSimilarity(ka, kb)
            // A skeleton drops the vowels, so it is trusted a little less than letters that really agree.
            return maxOf(letters, skeleton * SKELETON_TRUST)
        }

        private const val SKELETON_TRUST = 0.95f

        internal fun editSimilarity(a: String, b: String): Float {
            if (a == b) return 1f
            val longest = maxOf(a.length, b.length)
            return 1f - levenshtein(a, b).toFloat() / longest
        }

        internal fun levenshtein(a: String, b: String): Int {
            var previous = IntArray(b.length + 1) { it }
            for (i in 1..a.length) {
                val current = IntArray(b.length + 1)
                current[0] = i
                for (j in 1..b.length) {
                    val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                    current[j] = minOf(previous[j] + 1, current[j - 1] + 1, previous[j - 1] + cost)
                }
                previous = current
            }
            return previous[b.length]
        }
    }
}

/** A consonant skeleton: roughly how a word sounds with the vowels and the spelling variants removed. */
internal object Phonetic {
    fun skeleton(word: String): String {
        var w = word.lowercase().filter { it.isLetter() }
        if (w.isEmpty()) return ""
        for ((from, to) in REPLACEMENTS) w = w.replace(from, to)
        // c before e, i, y is soft ("s"), otherwise hard ("k").
        val sb = StringBuilder()
        for (i in w.indices) {
            val c = w[i]
            val next = w.getOrNull(i + 1)
            sb.append(
                when (c) {
                    'c' -> if (next == 'e' || next == 'i' || next == 'y') 's' else 'k'
                    'q' -> 'k'
                    'z' -> 's'
                    else -> c
                },
            )
        }
        val mapped = sb.toString()
        val out = StringBuilder()
        for ((i, c) in mapped.withIndex()) {
            val vowel = c in "aeiouy"
            // A "w" that closes a vowel ("crew", "now") is part of the vowel sound.
            if (c == 'w' && i > 0 && mapped[i - 1] in "aeiou") continue
            // A leading vowel is kept ("ok", "okay") so that "ok" is not the empty word; later vowels are dropped.
            if (vowel && i > 0) continue
            if (vowel) {
                out.append('a') // all leading vowels sound alike enough
            } else if (out.isEmpty() || out.last() != c) {
                out.append(c)
            }
        }
        // "okay" (a-k-a-y) ends up as "ak"; trailing vowels were dropped above.
        return out.toString()
    }

    private val REPLACEMENTS = listOf(
        "ph" to "f", "ck" to "k", "wh" to "w", "kn" to "n", "wr" to "r", "gh" to "", "tch" to "t", "x" to "ks",
        "dg" to "j", "sh" to "x", "ch" to "x", "th" to "t",
    )
}
