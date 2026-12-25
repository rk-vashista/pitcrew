package dev.pitcrew.eval

import java.io.File

/** A header row and the rows after it, read from a tab-separated file. */
class Table(val header: List<String>, val rows: List<List<String>>) {
    fun records(): List<Map<String, String>> = rows.map { r -> header.indices.associate { header[it] to r.getOrElse(it) { "" } } }
}

object Tsv {
    fun read(file: File): Table {
        val lines = file.readLines().filter { it.isNotBlank() }
        val header = lines.first().split('\t')
        return Table(header, lines.drop(1).map { it.split('\t') })
    }

    fun write(file: File, header: List<String>, rows: List<List<String>>) {
        file.parentFile?.mkdirs()
        file.writeText((listOf(header) + rows).joinToString("\n") { r -> r.joinToString("\t") { it.replace('\t', ' ').replace('\n', ' ') } } + "\n")
    }
}

fun pct(n: Int, d: Int): String = if (d == 0) "n/a" else "%.1f%%".format(100.0 * n / d)

/** Wilson score interval at 95%, as "lo-hi%". */
fun wilson(k: Int, n: Int): String {
    if (n == 0) return "n/a"
    val z = 1.96
    val p = k.toDouble() / n
    val denom = 1 + z * z / n
    val centre = (p + z * z / (2 * n)) / denom
    val half = z * Math.sqrt(p * (1 - p) / n + z * z / (4.0 * n * n)) / denom
    return "%.1f-%.1f%%".format(100 * (centre - half), 100 * (centre + half))
}
