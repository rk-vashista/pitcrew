package dev.pitcrew.app.ui.benchmark

import dev.pitcrew.app.benchmark.BenchSlot
import dev.pitcrew.app.benchmark.BenchmarkEngine
import dev.pitcrew.app.benchmark.BenchmarkResult
import dev.pitcrew.app.benchmark.BenchmarkStore
import dev.pitcrew.app.benchmark.Measurement
import dev.pitcrew.app.benchmark.TemperatureReader
import dev.pitcrew.app.data.FakeModelRepository
import dev.pitcrew.app.data.SampleDevice
import dev.pitcrew.app.data.SampleStarterStates
import dev.pitcrew.app.ui.models.MainDispatcherRule
import dev.pitcrew.models.InstallState
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

private class MemoryStore : BenchmarkStore {
    val saved = mutableMapOf<String, BenchmarkResult>()
    override suspend fun loadAll() = saved.toMap()
    override suspend fun save(result: BenchmarkResult) { saved[result.modelId] = result }
}

private class FakeEngine : BenchmarkEngine {
    val measured = mutableListOf<String>()
    var gate: CompletableDeferred<Unit>? = null
    var released = 0
    var failWith: Exception? = null

    override suspend fun measure(slot: BenchSlot, modelDir: File): Measurement {
        measured += modelDir.name
        try {
            gate?.await()
            failWith?.let { throw it }
            return when (slot) {
                BenchSlot.LISTENER -> Measurement(loadMs = 700, audioSeconds = 6.625, transcribeMs = 700.0)
                BenchSlot.THINKER -> Measurement(1_000, promptTokens = 20, generatedTokens = 64, prefillMs = 500.0, decodeMs = 4_000.0)
                BenchSlot.VOICE -> Measurement(loadMs = 1_300, audioSeconds = 10.0, synthesizeMs = 800.0)
            }
        } finally {
            released++
        }
    }
}

private class FixedTemperature(var celsius: Float?) : TemperatureReader {
    override fun celsius() = celsius
}

@OptIn(ExperimentalCoroutinesApi::class)
class BenchmarkViewModelTest {
    @get:Rule
    val mainDispatcher = MainDispatcherRule()

    private class Rig(val viewModel: BenchmarkViewModel, val engine: FakeEngine, val store: MemoryStore, val temperature: FixedTemperature)

    private fun TestScope.rig(installed: Set<String>): Rig {
        val states = SampleStarterStates.map { if (it.entry.id in installed) it.copy(install = InstallState.Installed(1_000_000)) else it }
        val engine = FakeEngine()
        val store = MemoryStore()
        val temperature = FixedTemperature(30f)
        val viewModel = BenchmarkViewModel(
            repository = FakeModelRepository(states, SampleDevice, scope = backgroundScope),
            engine = engine,
            store = store,
            temperature = temperature,
            device = "Google Pixel 9a",
            clock = { 42L },
        )
        backgroundScope.launch { viewModel.uiState.collect {} }
        runCurrent()
        return Rig(viewModel, engine, store, temperature)
    }

    private val crew = setOf("moonshine-base-en", "parakeet-tdt-0.6b-v2-int8", "functiongemma-270m-it-q4km", "piper-en-us-amy-medium")

    @Test
    fun `only installed listeners, thinkers and voices are listed`() = runTest {
        val rig = rig(crew + "silero-vad")
        val slots = rig.viewModel.uiState.value.sections.map { it.slot to it.rows.map { row -> row.id } }

        assertEquals(
            listOf(
                BenchSlot.LISTENER to listOf("moonshine-base-en", "parakeet-tdt-0.6b-v2-int8"),
                BenchSlot.THINKER to listOf("functiongemma-270m-it-q4km"),
                BenchSlot.VOICE to listOf("piper-en-us-amy-medium"),
            ),
            slots,
        )
    }

    @Test
    fun `nothing runs until asked`() = runTest {
        val rig = rig(crew)
        runCurrent()
        assertTrue(rig.engine.measured.isEmpty())
        assertFalse(rig.viewModel.uiState.value.running)
    }

    @Test
    fun `running one model measures and saves it`() = runTest {
        val rig = rig(crew)
        rig.viewModel.run("moonshine-base-en")
        runCurrent()

        assertEquals(listOf("moonshine-base-en"), rig.engine.measured)
        val saved = rig.store.saved.getValue("moonshine-base-en")
        assertEquals(42L, saved.timestampMillis)
        assertEquals("Google Pixel 9a", saved.device)
        val row = rig.viewModel.uiState.value.sections.first().rows.first { it.id == "moonshine-base-en" }
        assertTrue(row.result is ResultUi.Listener)
        assertEquals(BenchMessage.Finished, rig.viewModel.uiState.value.message)
    }

    @Test
    fun `a voice is saved with its synthesis time and shows a real-time factor`() = runTest {
        val rig = rig(crew)
        rig.viewModel.run("piper-en-us-amy-medium")
        runCurrent()

        val saved = rig.store.saved.getValue("piper-en-us-amy-medium")
        assertEquals(800.0, saved.synthesizeMs!!, 0.0)
        assertEquals(0.08, saved.realTimeFactor!!, 0.0001)
        val voice = rig.viewModel.uiState.value.sections.first { it.slot == BenchSlot.VOICE }.rows.single().result as ResultUi.Voice
        assertEquals("0.08", voice.realTimeFactor)
        assertEquals("12.5×", voice.speedup)
    }

    @Test
    fun `run all goes through the models one at a time in crew order`() = runTest {
        val rig = rig(crew)
        rig.viewModel.runAll()
        runCurrent()

        assertEquals(
            listOf("moonshine-base-en", "parakeet-tdt-0.6b-v2-int8", "functiongemma-270m-it-q4km", "piper-en-us-amy-medium"),
            rig.engine.measured,
        )
        assertEquals(4, rig.engine.released)
    }

    @Test
    fun `a warm phone is refused with a message and nothing is loaded`() = runTest {
        val rig = rig(crew)
        rig.temperature.celsius = 41.2f
        rig.viewModel.run("moonshine-base-en")
        runCurrent()

        assertEquals(BenchMessage.TooHot("41.2"), rig.viewModel.uiState.value.message)
        assertTrue(rig.engine.measured.isEmpty())
        assertFalse(rig.viewModel.uiState.value.running)
    }

    @Test
    fun `the temperature is checked before every model`() = runTest {
        val rig = rig(crew)
        rig.engine.gate = CompletableDeferred()
        rig.viewModel.runAll()
        runCurrent()
        rig.temperature.celsius = 45f
        rig.engine.gate!!.complete(Unit)
        runCurrent()

        assertEquals(1, rig.engine.measured.size)
        assertTrue(rig.viewModel.uiState.value.message is BenchMessage.TooHot)
    }

    @Test
    fun `cancel stops the run and releases the model`() = runTest {
        val rig = rig(crew)
        rig.engine.gate = CompletableDeferred()
        rig.viewModel.runAll()
        runCurrent()
        assertTrue(rig.viewModel.uiState.value.running)
        assertEquals(RunProgress("Moonshine base (English)", 1, 4), rig.viewModel.uiState.value.progress)

        rig.viewModel.cancel()
        runCurrent()

        assertFalse(rig.viewModel.uiState.value.running)
        assertEquals(1, rig.engine.released)
        assertEquals(1, rig.engine.measured.size)
        assertEquals(BenchMessage.Cancelled, rig.viewModel.uiState.value.message)
        assertTrue(rig.store.saved.isEmpty())
    }

    @Test
    fun `a second run is ignored while one is going`() = runTest {
        val rig = rig(crew)
        rig.engine.gate = CompletableDeferred()
        rig.viewModel.run("moonshine-base-en")
        runCurrent()
        rig.viewModel.run("parakeet-tdt-0.6b-v2-int8")
        runCurrent()

        assertEquals(listOf("moonshine-base-en"), rig.engine.measured)
    }

    @Test
    fun `a failing model reports its name and releases`() = runTest {
        val rig = rig(crew)
        rig.engine.failWith = IllegalStateException("/data/secret/path failed")
        rig.viewModel.run("moonshine-base-en")
        runCurrent()

        assertEquals(BenchMessage.Failed("Moonshine base (English)"), rig.viewModel.uiState.value.message)
        assertEquals(1, rig.engine.released)
        assertNull(rig.store.saved["moonshine-base-en"])
    }

    @Test
    fun `earlier results load from the store`() = runTest {
        val store = MemoryStore().apply {
            saved["moonshine-base-en"] = BenchmarkResult("moonshine-base-en", "Moonshine", BenchSlot.LISTENER, "Google Pixel 9a", 1L, 700, 6.625, 700.0)
        }
        val states = SampleStarterStates.map { if (it.entry.id == "moonshine-base-en") it.copy(install = InstallState.Installed(1)) else it }
        val viewModel = BenchmarkViewModel(FakeModelRepository(states, SampleDevice, scope = backgroundScope), FakeEngine(), store, FixedTemperature(30f), "Google Pixel 9a")
        backgroundScope.launch { viewModel.uiState.collect {} }
        runCurrent()

        assertNotNull(viewModel.uiState.value.sections.first().rows.single().result)
    }
}
