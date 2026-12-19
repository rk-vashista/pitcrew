package dev.pitcrew.app.ui.benchmark

import java.time.ZoneId
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test

class BenchmarkFormatTest {
    @Test
    fun `real-time factor has two decimals and a speedup`() {
        assertEquals("0.11", formatRtf(0.1134))
        assertEquals("9.1×", formatSpeedup(0.11))
        assertEquals("16.7×", formatSpeedup(0.06))
    }

    @Test
    fun `an unmeasurable value reads n-a`() {
        assertEquals("n/a", formatRtf(null))
        assertEquals("n/a", formatSpeedup(0.0))
        assertEquals("n/a", formatTokensPerSecond(null))
        assertEquals("n/a", formatTokensPerSecond(0.0))
    }

    @Test
    fun `token rates drop the decimal above a hundred`() {
        assertEquals("13.2", formatTokensPerSecond(13.24))
        assertEquals("205", formatTokensPerSecond(204.6))
    }

    @Test
    fun `load time switches from milliseconds to seconds`() {
        assertEquals("640 ms", formatLoadTime(640))
        assertEquals("1.2 s", formatLoadTime(1_240))
        assertEquals("1.0 s", formatLoadTime(1_000))
    }

    @Test
    fun `the date shows day, month, year and time`() {
        // 2026-12-19T16:40:00Z
        val millis = 1_797_698_400_000L
        assertEquals("19 Dec 2026, 16:40", formatMeasuredAt(millis, ZoneId.of("UTC"), Locale.ENGLISH))
    }

    @Test
    fun `temperature has one decimal`() = assertEquals("41.2", formatCelsius(41.2f))
}
