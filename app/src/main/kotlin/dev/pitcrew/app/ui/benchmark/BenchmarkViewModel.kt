package dev.pitcrew.app.ui.benchmark

import android.os.Build
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import dev.pitcrew.app.benchmark.AndroidBenchmarkEngine
import dev.pitcrew.app.benchmark.BatteryTemperatureReader
import dev.pitcrew.app.benchmark.BenchSlot
import dev.pitcrew.app.benchmark.BenchmarkEngine
import dev.pitcrew.app.benchmark.BenchmarkResult
import dev.pitcrew.app.benchmark.BenchmarkStore
import dev.pitcrew.app.benchmark.FileBenchmarkStore
import dev.pitcrew.app.benchmark.TemperatureReader
import dev.pitcrew.app.benchmark.isTooHot
import dev.pitcrew.app.di.AppContainer
import dev.pitcrew.models.ModelRepository
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

private const val STOP_TIMEOUT_MILLIS = 5_000L

/**
 * Runs benchmarks one model at a time, only when the user asks, and only while the phone is cool.
 * Leaving the screen for good cancels a run, and every model is released afterwards.
 */
class BenchmarkViewModel(
    private val repository: ModelRepository,
    private val engine: BenchmarkEngine,
    private val store: BenchmarkStore,
    private val temperature: TemperatureReader,
    private val device: String,
    private val clock: () -> Long = System::currentTimeMillis,
) : ViewModel() {
    private val results = MutableStateFlow<Map<String, BenchmarkResult>>(emptyMap())
    private val queue = MutableStateFlow<List<String>>(emptyList())
    private val current = MutableStateFlow<RunProgress?>(null)
    private val currentId = MutableStateFlow<String?>(null)
    private val message = MutableStateFlow<BenchMessage?>(null)
    private var job: Job? = null

    init {
        viewModelScope.launch { results.value = store.loadAll() }
    }

    val uiState: StateFlow<BenchmarkUiState> = combine(
        repository.models,
        results,
        queue,
        currentId,
        combine(current, message, ::Pair),
    ) { models, saved, waiting, running, (progress, note) ->
        BenchmarkUiState(
            device = device,
            sections = buildBenchSections(models, saved, queued = waiting.toSet(), running = running),
            progress = progress,
            message = note,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), BenchmarkUiState(device = device))

    /** Measures every installed model, listeners first. */
    fun runAll() = run(uiState.value.sections.flatMap { section -> section.rows.map { it.id } })

    /** Measures one model. */
    fun run(id: String) = run(listOf(id))

    private fun run(ids: List<String>) {
        if (job?.isActive == true || ids.isEmpty()) return
        message.value = null
        queue.value = ids
        job = viewModelScope.launch {
            try {
                runQueue(ids)
            } finally {
                queue.value = emptyList()
                current.value = null
                currentId.value = null
            }
        }
    }

    private suspend fun runQueue(ids: List<String>) {
        val catalogue = repository.models.first().associateBy { it.entry.id }
        for ((index, id) in ids.withIndex()) {
            val reading = temperature.celsius()
            if (isTooHot(reading)) {
                message.value = BenchMessage.TooHot(formatCelsius(checkNotNull(reading)))
                return
            }
            val model = catalogue[id] ?: continue
            val slot = BenchSlot.of(model.entry.slot) ?: continue
            val name = model.entry.name
            queue.update { it - id }
            currentId.value = id
            current.value = RunProgress(name, index + 1, ids.size)
            val dir: File = repository.modelDir(id) ?: continue
            try {
                val measured = engine.measure(slot, dir)
                val result = BenchmarkResult(
                    modelId = id,
                    modelName = name,
                    slot = slot,
                    device = device,
                    timestampMillis = clock(),
                    loadMs = measured.loadMs,
                    audioSeconds = measured.audioSeconds,
                    transcribeMs = measured.transcribeMs,
                    synthesizeMs = measured.synthesizeMs,
                    promptTokens = measured.promptTokens,
                    generatedTokens = measured.generatedTokens,
                    prefillMs = measured.prefillMs,
                    decodeMs = measured.decodeMs,
                )
                store.save(result)
                results.update { it + (id to result) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // The reason can be a native failure with a path in it. The screen only needs to say which model.
                message.value = BenchMessage.Failed(name)
                return
            }
        }
        message.value = BenchMessage.Finished
    }

    /** Stops the current run. The model being measured is released before the run ends. */
    fun cancel() {
        val running = job?.takeIf { it.isActive } ?: return
        running.cancel()
        message.value = BenchMessage.Cancelled
    }

    fun dismissMessage() {
        message.value = null
    }

    override fun onCleared() {
        job?.cancel()
    }

    companion object {
        fun factory(container: AppContainer) = viewModelFactory {
            initializer {
                val device = "${Build.MANUFACTURER} ${Build.MODEL}".replaceFirstChar { it.uppercase() }
                BenchmarkViewModel(
                    repository = container.modelRepository,
                    engine = AndroidBenchmarkEngine(container.appContext),
                    store = FileBenchmarkStore(File(container.appContext.filesDir, "benchmarks"), device),
                    temperature = BatteryTemperatureReader(container.appContext),
                    device = device,
                )
            }
        }
    }
}
