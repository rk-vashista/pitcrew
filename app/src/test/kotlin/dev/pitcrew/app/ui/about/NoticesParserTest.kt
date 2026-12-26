package dev.pitcrew.app.ui.about

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NoticesParserTest {
    @Test
    fun `headings, paragraphs and table rows become blocks`() {
        val blocks = parseNotices(
            """
            # Title

            First line
            second line.

            ## Libs

            | Component | Version | Licence |
            |---|---|---|
            | **OkHttp** | 5.5.1 | Apache-2.0 |
            | Kotlin | | `Apache-2.0` |

            - a bullet with [a link](https://example.org)
            """.trimIndent(),
        )

        assertEquals(
            listOf(
                NoticeBlock.Heading(1, "Title"),
                NoticeBlock.Paragraph("First line second line."),
                NoticeBlock.Heading(2, "Libs"),
                NoticeBlock.Entry("OkHttp", listOf("Version" to "5.5.1", "Licence" to "Apache-2.0")),
                NoticeBlock.Entry("Kotlin", listOf("Licence" to "Apache-2.0")),
                NoticeBlock.Paragraph("• a bullet with a link"),
            ),
            blocks,
        )
    }

    @Test
    fun `the real notices file parses to a heading and entries for every component table`() {
        val blocks = parseNotices(File("../THIRD_PARTY_NOTICES.md").readText())

        assertTrue(blocks.first() is NoticeBlock.Heading)
        assertTrue(blocks.filterIsInstance<NoticeBlock.Entry>().size > 10)
        assertTrue(blocks.filterIsInstance<NoticeBlock.Entry>().any { it.title.contains("llama.cpp") })
    }

    @Test
    fun `the real notices file says the benchmark clip is synthetic and how it was made`() {
        val clip = parseNotices(File("../THIRD_PARTY_NOTICES.md").readText())
            .filterIsInstance<NoticeBlock.Entry>()
            .single { it.title.contains("sample.wav") }

        assertTrue(clip.fields.first { it.first == "Licence" }.second.contains("Synthetic speech"))
        assertTrue(clip.fields.any { it.second.contains("Kokoro") && it.second.contains("Apache-2.0") })
    }
}
