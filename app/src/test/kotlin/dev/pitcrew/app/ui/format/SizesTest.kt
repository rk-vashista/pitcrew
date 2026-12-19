package dev.pitcrew.app.ui.format

import org.junit.Assert.assertEquals
import org.junit.Test

class SizesTest {
    @Test
    fun `formats bytes, kilobytes and megabytes as whole numbers`() {
        assertEquals("0 B", formatSize(0))
        assertEquals("999 B", formatSize(999))
        assertEquals("1 kB", formatSize(1_000))
        assertEquals("512 kB", formatSize(512_000))
        assertEquals("1 MB", formatSize(1_000_000))
        assertEquals("142 MB", formatSize(141_600_000))
        assertEquals("806 MB", formatSize(806_300_000))
    }

    @Test
    fun `formats gigabytes with one decimal`() {
        assertEquals("1.0 GB", formatSize(1_000_000_000))
        assertEquals("1.6 GB", formatSize(1_600_000_000))
        assertEquals("12.4 GB", formatSize(12_449_000_000))
    }

    @Test
    fun `rounds up into the next unit instead of showing 1000`() {
        assertEquals("1 MB", formatSize(999_600))
        assertEquals("1.0 GB", formatSize(999_600_000))
        assertEquals("999 MB", formatSize(999_400_000))
    }

    @Test
    fun `treats negative sizes as zero`() {
        assertEquals("0 B", formatSize(-5))
    }

    @Test
    fun `formats progress in the unit of the total`() {
        assertEquals("120 / 806 MB", formatProgress(120_000_000, 806_000_000))
        assertEquals("0.4 / 1.6 GB", formatProgress(400_000_000, 1_600_000_000))
        assertEquals("0 / 75 MB", formatProgress(0, 75_000_000))
    }

    @Test
    fun `clamps progress to the total`() {
        assertEquals("806 / 806 MB", formatProgress(900_000_000, 806_000_000))
        assertEquals("0 / 0 B", formatProgress(10, 0))
    }

    @Test
    fun `formats ram requirements`() {
        assertEquals("512 MB", formatRamMb(512))
        assertEquals("2 GB", formatRamMb(2_048))
        assertEquals("3.5 GB", formatRamMb(3_500))
        assertEquals("8 GB", formatRamMb(8_000))
    }

    @Test
    fun `progress fraction and percent are clamped and rounded down`() {
        assertEquals(0f, progressFraction(0, 0), 0f)
        assertEquals(0.5f, progressFraction(50, 100), 0f)
        assertEquals(1f, progressFraction(200, 100), 0f)
        assertEquals("34%", formatPercent(344, 1_000))
        assertEquals("0%", formatPercent(0, 0))
        assertEquals("100%", formatPercent(1_000, 1_000))
    }
}
