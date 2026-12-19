package dev.pitcrew.app.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Test

class SettingsFormatTest {
    @Test
    fun `labels`() {
        assertEquals("50%", formatSensitivity(0.5f))
        assertEquals("1.00×", formatSpeechRate(1f))
        assertEquals("0.70×", formatSpeechRate(0.7f))
        assertEquals("6 s", formatSeconds(6))
    }

    @Test
    fun `sliders snap to tidy values`() {
        assertEquals(1.25f, snapSpeechRate(1.2312f), 0.0001f)
        assertEquals(0.7f, snapSpeechRate(0.6999f), 0.0001f)
        assertEquals(0.55f, snapSensitivity(0.5512f), 0.0001f)
    }
}
