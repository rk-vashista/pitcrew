package dev.pitcrew.app.ui.benchmark

import dev.pitcrew.app.benchmark.BenchSlot
import dev.pitcrew.app.benchmark.BenchmarkResult
import dev.pitcrew.app.data.SampleStarterStates
import dev.pitcrew.models.InstallState
import java.time.ZoneId
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BenchmarkMapperTest {
    private val installed = SampleStarterStates.map { it.copy(install = InstallState.Installed(124_000_000)) }

    private fun listener(id: String, transcribeMs: Double) =
        BenchmarkResult(id, id, BenchSlot.LISTENER, "Pixel", 0L, 700, 6.0, transcribeMs)

    @Test
    fun `the fastest listener gets a full bar and others are relative to it`() {
        val sections = buildBenchSections(
            installed,
            mapOf("moonshine-tiny-en" to listener("moonshine-tiny-en", 400.0), "whisper-tiny-en" to listener("whisper-tiny-en", 800.0)),
            zone = ZoneId.of("UTC"),
            locale = Locale.ENGLISH,
        )
        val rows = sections.first { it.slot == BenchSlot.LISTENER }.rows.associateBy { it.id }

        assertEquals(1f, (rows.getValue("moonshine-tiny-en").result as ResultUi.Listener).bar, 0.001f)
        assertEquals(0.5f, (rows.getValue("whisper-tiny-en").result as ResultUi.Listener).bar, 0.001f)
    }

    @Test
    fun `models without a result show none, and queued and running states carry through`() {
        val sections = buildBenchSections(installed, emptyMap(), queued = setOf("whisper-tiny-en"), running = "moonshine-tiny-en")
        val rows = sections.first { it.slot == BenchSlot.LISTENER }.rows.associateBy { it.id }

        assertEquals(RowState.Running, rows.getValue("moonshine-tiny-en").state)
        assertEquals(RowState.Queued, rows.getValue("whisper-tiny-en").state)
        assertTrue(rows.values.all { it.result == null })
    }

    @Test
    fun `a thinker that made one token shows n-a for decode`() {
        val result = BenchmarkResult("gemma-3-1b-it-q4km", "Gemma", BenchSlot.THINKER, "Pixel", 0L, 1_000, null, null, 20, 1, 500.0, 10.0)
        val rows = buildBenchSections(installed, mapOf(result.modelId to result)).first { it.slot == BenchSlot.THINKER }.rows
        val ui = rows.first { it.id == result.modelId }.result as ResultUi.Thinker

        assertEquals("n/a", ui.decode)
        assertEquals("40.0", ui.prefill)
        assertEquals(0f, ui.bar, 0f)
    }

    @Test
    fun `voice detector and wake word are not benchmarked`() {
        val slots = buildBenchSections(installed, emptyMap()).map { it.slot }
        assertEquals(listOf(BenchSlot.LISTENER, BenchSlot.THINKER, BenchSlot.VOICE), slots)
    }
}
