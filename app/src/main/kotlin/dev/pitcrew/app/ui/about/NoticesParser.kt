package dev.pitcrew.app.ui.about

/** A piece of the notices file, ready to lay out. */
sealed interface NoticeBlock {
    data class Heading(val level: Int, val text: String) : NoticeBlock

    data class Paragraph(val text: String) : NoticeBlock

    /** One table row: the first column as a [title] and the rest as labelled [fields]. */
    data class Entry(val title: String, val fields: List<Pair<String, String>>) : NoticeBlock
}

/**
 * Turns the small subset of Markdown that THIRD_PARTY_NOTICES.md uses (headings, paragraphs, bullets and
 * pipe tables) into blocks. Inline marks are removed rather than styled: backticks, bold and links
 * show as their text. Unknown lines become paragraphs, so a change to the file never hides content.
 */
fun parseNotices(markdown: String): List<NoticeBlock> {
    val blocks = mutableListOf<NoticeBlock>()
    val paragraph = StringBuilder()
    fun flush() {
        if (paragraph.isNotBlank()) blocks += NoticeBlock.Paragraph(paragraph.toString().trim())
        paragraph.clear()
    }

    val lines = markdown.lines()
    var i = 0
    while (i < lines.size) {
        val line = lines[i].trim()
        when {
            line.isEmpty() -> flush()
            line.startsWith("#") -> {
                flush()
                val level = line.takeWhile { it == '#' }.length
                blocks += NoticeBlock.Heading(level, cleanInline(line.drop(level).trim()))
            }
            line.startsWith("|") -> {
                flush()
                val headers = cells(line)
                i++
                if (i < lines.size && lines[i].trim().isSeparatorRow()) i++
                while (i < lines.size && lines[i].trim().startsWith("|")) {
                    val row = cells(lines[i].trim())
                    if (row.isNotEmpty()) {
                        val fields = headers.drop(1).zip(row.drop(1)).filter { (_, value) -> value.isNotBlank() }
                        blocks += NoticeBlock.Entry(row.first(), fields)
                    }
                    i++
                }
                continue
            }
            line.startsWith("- ") -> {
                flush()
                blocks += NoticeBlock.Paragraph("• " + cleanInline(line.drop(2)))
            }
            else -> {
                if (paragraph.isNotEmpty()) paragraph.append(' ')
                paragraph.append(cleanInline(line))
            }
        }
        i++
    }
    flush()
    return blocks
}

private fun String.isSeparatorRow() = startsWith("|") && all { it == '|' || it == '-' || it == ':' || it == ' ' }

private fun cells(line: String): List<String> =
    line.trim().trim('|').split('|').map { cleanInline(it.trim()) }

private val Link = Regex("""\[([^\]]+)]\(([^)]+)\)""")

private fun cleanInline(text: String): String = text
    .replace(Link) { it.groupValues[1] }
    .replace("`", "")
    .replace("**", "")
