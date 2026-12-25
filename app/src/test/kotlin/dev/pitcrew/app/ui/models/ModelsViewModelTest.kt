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

private const val PARAKEET = "parakeet-tdt-0.6b-v2-int8"
private const val MOONSHINE = "moonshine-base-en"
private const val FLAKY = "piper-en-us-lessac-medium"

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
            listOf(ModelSlot.LISTENER, ModelSlot.THINKER, ModelSlot.VOICE),
            state.slots.map { it.slot },
        )
        (state.slots + checkNotNull(state.support.voiceDetector)).forEach { slot ->
            assertEquals(1, slot.installed.size)
            assertTrue(slot.installed.single().isDefault)
        }
        assertEquals("111 MB", state.slot(ModelSlot.LISTENER).usedStorage)
        assertEquals("11.0 GB", state.freeStorage)
    }

    @Test
    fun `no sample model needs more ram than the sample device`() = runTest {
        val state = newViewModel().uiState.value
        assertEquals(null, state.item(PARAKEET).requiredRam)
    }

    @Test
    fun `download walks through queued, downloading and installed`() = runTest {
        val viewModel = newViewModel()

        viewModel.download(PARAKEET)
        runCurrent()
        assertEquals(ModelStatus.Queued, viewModel.uiState.value.item(PARAKEET).status)

        advanceTimeBy(1_001)
        runCurrent()
        val downloading = viewModel.uiState.value.item(PARAKEET).status as ModelStatus.Downloading
        assertEquals("15%", downloading.percent)
        assertEquals("99 / 661 MB", downloading.bytes)

        finishDownloads()
        val state = viewModel.uiState.value
        assertEquals(ModelStatus.Installed, state.item(PARAKEET).status)
        assertFalse(state.item(PARAKEET).isDefault)
        assertEquals(2, state.slot(ModelSlot.LISTENER).installed.size)
        assertEquals("772 MB", state.slot(ModelSlot.LISTENER).usedStorage)
    }

    @Test
    fun `cancel returns a downloading model to available`() = runTest {
        val viewModel = newViewModel()

        viewModel.download(PARAKEET)
        advanceTimeBy(1_001)
        viewModel.cancel(PARAKEET)
        finishDownloads()

        assertEquals(ModelStatus.Available, viewModel.uiState.value.item(PARAKEET).status)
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
        viewModel.download(PARAKEET)
        finishDownloads()

        viewModel.setDefault(PARAKEET)

        val slot = viewModel.uiState.value.slot(ModelSlot.LISTENER)
        assertEquals(listOf(PARAKEET, MOONSHINE), slot.installed.map { it.id })
        assertEquals(listOf(true, false), slot.installed.map { it.isDefault })
    }

    @Test
    fun `delete removes an installed model and its default flag`() = runTest {
        val viewModel = newViewModel()

        viewModel.delete(MOONSHINE)

        val slot = viewModel.uiState.value.slot(ModelSlot.LISTENER)
        assertTrue(slot.installed.isEmpty())
        assertEquals("0 B", slot.usedStorage)
        assertEquals(ModelStatus.Available, viewModel.uiState.value.item(MOONSHINE).status)
        assertFalse(viewModel.uiState.value.item(MOONSHINE).isDefault)
    }
}
