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
            mapOf("moonshine-base-en" to listener("moonshine-base-en", 400.0), "parakeet-tdt-0.6b-v2-int8" to listener("parakeet-tdt-0.6b-v2-int8", 800.0)),
            zone = ZoneId.of("UTC"),
            locale = Locale.ENGLISH,
        )
        val rows = sections.first { it.slot == BenchSlot.LISTENER }.rows.associateBy { it.id }

        assertEquals(1f, (rows.getValue("moonshine-base-en").result as ResultUi.Listener).bar, 0.001f)
        assertEquals(0.5f, (rows.getValue("parakeet-tdt-0.6b-v2-int8").result as ResultUi.Listener).bar, 0.001f)
    }

    @Test
    fun `models without a result show none, and queued and running states carry through`() {
        val sections = buildBenchSections(installed, emptyMap(), queued = setOf("parakeet-tdt-0.6b-v2-int8"), running = "moonshine-base-en")
        val rows = sections.first { it.slot == BenchSlot.LISTENER }.rows.associateBy { it.id }

        assertEquals(RowState.Running, rows.getValue("moonshine-base-en").state)
        assertEquals(RowState.Queued, rows.getValue("parakeet-tdt-0.6b-v2-int8").state)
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

    private fun voice(id: String, synthesizeMs: Double?) =
        BenchmarkResult(id, id, BenchSlot.VOICE, "Pixel", 0L, 1_300, audioSeconds = 10.0, synthesizeMs = synthesizeMs)

    @Test
    fun `a voice shows its real-time factor and speedup, and the fastest voice gets the full bar`() {
        val amy = SampleStarterStates.first { it.entry.slot == dev.pitcrew.core.ModelSlot.VOICE }.copy(install = InstallState.Installed(1))
        val lessac = amy.copy(entry = amy.entry.copy(id = "piper-lessac", name = "Piper Lessac"))
        val models = listOf(amy, lessac)
        val (fast, slow) = models
        val sections = buildBenchSections(
            models,
            mapOf(fast.entry.id to voice(fast.entry.id, 800.0), slow.entry.id to voice(slow.entry.id, 1_600.0)),
            zone = ZoneId.of("UTC"),
            locale = Locale.ENGLISH,
        )
        val rows = sections.first { it.slot == BenchSlot.VOICE }.rows.associateBy { it.id }
        val fastUi = rows.getValue(fast.entry.id).result as ResultUi.Voice
        val slowUi = rows.getValue(slow.entry.id).result as ResultUi.Voice

        assertEquals("0.08", fastUi.realTimeFactor)
        assertEquals("12.5×", fastUi.speedup)
        assertEquals("1.3 s", fastUi.loadTime)
        assertEquals(1f, fastUi.bar, 0.001f)
        assertEquals("0.16", slowUi.realTimeFactor)
        assertEquals(0.5f, slowUi.bar, 0.001f)
    }

    @Test
    fun `a voice saved before synthesis was timed shows n-a`() {
        val models = SampleStarterStates.filter { it.entry.slot == dev.pitcrew.core.ModelSlot.VOICE }.map { it.copy(install = InstallState.Installed(1)) }
        val old = BenchmarkResult(models.first().entry.id, "Piper", BenchSlot.VOICE, "Pixel", 0L, 1_300)
        val ui = buildBenchSections(models, mapOf(old.modelId to old)).first { it.slot == BenchSlot.VOICE }.rows.first().result as ResultUi.Voice

        assertEquals("n/a", ui.realTimeFactor)
        assertEquals("n/a", ui.speedup)
        assertEquals(0f, ui.bar, 0f)
        assertEquals("1.3 s", ui.loadTime)
    }

    @Test
    fun `voice detector and wake word are not benchmarked`() {
        val slots = buildBenchSections(installed, emptyMap()).map { it.slot }
        assertEquals(listOf(BenchSlot.LISTENER, BenchSlot.THINKER, BenchSlot.VOICE), slots)
    }
}
