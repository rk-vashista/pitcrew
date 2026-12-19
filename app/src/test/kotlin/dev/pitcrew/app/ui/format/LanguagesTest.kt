package dev.pitcrew.app.ui.format

import org.junit.Assert.assertEquals
import org.junit.Test

class LanguagesTest {
    @Test
    fun `names one language`() = assertEquals("English", formatLanguages(listOf("en")))

    @Test
    fun `keeps the region when the tag has one`() = assertEquals("English (United States)", formatLanguages(listOf("en-US")))

    @Test
    fun `lists up to three and counts the rest`() {
        assertEquals(
            "English, Chinese, French and 10 more",
            formatLanguages(listOf("en", "zh", "fr", "es", "pt", "de", "it", "ru", "ja", "ko", "vi", "th", "ar")),
        )
    }

    @Test
    fun `no listed language means any`() = assertEquals("Any language", formatLanguages(emptyList()))
}
