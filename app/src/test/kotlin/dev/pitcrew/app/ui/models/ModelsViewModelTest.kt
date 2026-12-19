package dev.pitcrew.app.ui.models

import dev.pitcrew.app.data.FakeModelRepository
import dev.pitcrew.core.ModelSlot
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

private const val WHISPER_BASE = "whisper-base-f16"
private const val WHISPER_TINY = "whisper-tiny-en-q5"
private const val FLAKY = "qwen2.5-1.5b-instruct-q4"

@OptIn(ExperimentalCoroutinesApi::class)
class ModelsViewModelTest {
    @get:Rule
    val mainDispatcher = MainDispatcherRule()

    private fun TestScope.newViewModel(flakyIds: Set<String> = emptySet()): ModelsViewModel {
        val repository = FakeModelRepository(scope = backgroundScope, flakyIds = flakyIds)
        val viewModel = ModelsViewModel(repository)
        backgroundScope.launch { viewModel.uiState.collect {} }
        runCurrent()
        return viewModel
    }

    /** Runs the fake's simulated downloads to completion; they live in `backgroundScope`, which `advanceUntilIdle` ignores. */
    private fun TestScope.finishDownloads() {
        advanceTimeBy(10_000)
        runCurrent()
    }

    private fun ModelsUiState.item(id: String): ModelItem =
        slots.flatMap { it.installed + it.available }.first { it.id == id }

    private fun ModelsUiState.slot(slot: ModelSlot) = slots.first { it.slot == slot }

    @Test
    fun `groups the sample catalogue by crew slot`() = runTest {
        val state = newViewModel().uiState.value

        assertFalse(state.isLoading)
        assertEquals(
            listOf(ModelSlot.LISTENER, ModelSlot.THINKER, ModelSlot.VOICE, ModelSlot.VAD, ModelSlot.WAKE),
            state.slots.map { it.slot },
        )
        state.slots.forEach { slot ->
            assertEquals(1, slot.installed.size)
            assertTrue(slot.installed.single().isDefault)
        }
        assertEquals("75 MB", state.slot(ModelSlot.LISTENER).usedStorage)
        assertEquals("11.0 GB", state.freeStorage)
    }

    @Test
    fun `flags the model that needs more ram than the sample device`() = runTest {
        val state = newViewModel().uiState.value
        assertEquals("10 GB", state.item("llama-3.1-8b-instruct-q4").requiredRam)
        assertEquals(null, state.item(WHISPER_BASE).requiredRam)
    }

    @Test
    fun `download walks through queued, downloading and installed`() = runTest {
        val viewModel = newViewModel()

        viewModel.download(WHISPER_BASE)
        runCurrent()
        assertEquals(ModelStatus.Queued, viewModel.uiState.value.item(WHISPER_BASE).status)

        advanceTimeBy(1_001)
        runCurrent()
        val downloading = viewModel.uiState.value.item(WHISPER_BASE).status as ModelStatus.Downloading
        assertEquals("15%", downloading.percent)
        assertEquals("21 / 142 MB", downloading.bytes)

        finishDownloads()
        val state = viewModel.uiState.value
        assertEquals(ModelStatus.Installed, state.item(WHISPER_BASE).status)
        assertFalse(state.item(WHISPER_BASE).isDefault)
        assertEquals(2, state.slot(ModelSlot.LISTENER).installed.size)
        assertEquals("217 MB", state.slot(ModelSlot.LISTENER).usedStorage)
    }

    @Test
    fun `cancel returns a downloading model to available`() = runTest {
        val viewModel = newViewModel()

        viewModel.download(WHISPER_BASE)
        advanceTimeBy(1_001)
        viewModel.cancel(WHISPER_BASE)
        finishDownloads()

        assertEquals(ModelStatus.Available, viewModel.uiState.value.item(WHISPER_BASE).status)
    }

    @Test
    fun `a failed download can be retried`() = runTest {
        val viewModel = newViewModel(flakyIds = setOf(FLAKY))

        viewModel.download(FLAKY)
        finishDownloads()
        assertTrue(viewModel.uiState.value.item(FLAKY).status is ModelStatus.Failed)

        viewModel.retry(FLAKY)
        finishDownloads()
        assertEquals(ModelStatus.Installed, viewModel.uiState.value.item(FLAKY).status)
    }

    @Test
    fun `set default moves the default within the slot`() = runTest {
        val viewModel = newViewModel()
        viewModel.download(WHISPER_BASE)
        finishDownloads()

        viewModel.setDefault(WHISPER_BASE)

        val slot = viewModel.uiState.value.slot(ModelSlot.LISTENER)
        assertEquals(listOf(WHISPER_BASE, WHISPER_TINY), slot.installed.map { it.id })
        assertEquals(listOf(true, false), slot.installed.map { it.isDefault })
    }

    @Test
    fun `delete removes an installed model and its default flag`() = runTest {
        val viewModel = newViewModel()

        viewModel.delete(WHISPER_TINY)

        val slot = viewModel.uiState.value.slot(ModelSlot.LISTENER)
        assertTrue(slot.installed.isEmpty())
        assertEquals("0 B", slot.usedStorage)
        assertEquals(ModelStatus.Available, viewModel.uiState.value.item(WHISPER_TINY).status)
        assertFalse(viewModel.uiState.value.item(WHISPER_TINY).isDefault)
    }
}
