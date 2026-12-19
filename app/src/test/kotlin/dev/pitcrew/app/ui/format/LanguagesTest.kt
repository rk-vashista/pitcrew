package dev.pitcrew.app.ui.format

import org.junit.Assert.assertEquals
import org.junit.Test

class LanguagesTest {
    @Test
    fun `names one language`() = assertEquals(LanguageSummary(listOf("English"), 0), summarizeLanguages(listOf("en")))

    @Test
    fun `keeps the region when the tag has one`() =
        assertEquals(listOf("English (United States)"), summarizeLanguages(listOf("en-US")).names)

    @Test
    fun `lists up to three and counts the rest`() {
        val summary = summarizeLanguages(listOf("en", "zh", "fr", "es", "pt", "de", "it", "ru", "ja", "ko", "vi", "th", "ar"))
        assertEquals(listOf("English", "Chinese", "French"), summary.names)
        assertEquals(10, summary.more)
    }

    @Test
    fun `no listed language is an empty summary`() = assertEquals(LanguageSummary(emptyList(), 0), summarizeLanguages(emptyList()))
}
