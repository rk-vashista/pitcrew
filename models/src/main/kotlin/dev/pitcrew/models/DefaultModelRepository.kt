package dev.pitcrew.models

import dev.pitcrew.core.ModelSlot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import java.io.File

/** Combines the manifest, what is on disk, the downloader's progress and the chosen defaults. */
internal class DefaultModelRepository(
    private val manifest: ModelManifest,
    private val store: ModelStore,
    private val defaults: ModelDefaults,
    private val downloader: ModelDownloader,
    private val capabilities: DeviceCapabilities,
) : ModelRepository {
    /** Bumped by changes that the downloader's progress flows cannot see, such as a new default. */
    private val localChanges = MutableStateFlow(0)

    @OptIn(ExperimentalCoroutinesApi::class)
    override val models: Flow<List<ModelState>> = localChanges.flatMapLatest {
        combine(manifest.models.map { entry -> stateOf(entry) }) { it.toList() }
    }.flowOn(Dispatchers.IO)

    override val device: Flow<DeviceInfo> = models
        .map { states -> states.filter { it.install is InstallState.Installed }.map { it.entry.id } }
        .distinctUntilChanged()
        .map { capabilities.current() }
        .flowOn(Dispatchers.IO)

    override suspend fun download(id: String) {
        val entry = entryOf(id)
        if (withContext(Dispatchers.IO) { store.installedSizeBytes(id) } == null) downloader.enqueue(entry)
    }

    override suspend fun cancel(id: String) {
        entryOf(id)
        downloader.cancel(id)
    }

    override suspend fun delete(id: String) {
        val entry = entryOf(id)
        downloader.cancel(id)
        // Waits for an install that is still winding down; the lock is blocking, so stay off Main.
        runInterruptible(Dispatchers.IO) { ModelLocks.withLock(id) { store.delete(id) } }
        defaults.clear(entry.slot, id)
        localChanges.update { it + 1 }
    }

    override suspend fun setDefault(id: String) {
        val entry = entryOf(id)
        if (withContext(Dispatchers.IO) { store.installedSizeBytes(id) } == null) return
        defaults.set(entry.slot, id)
        localChanges.update { it + 1 }
    }

    override suspend fun modelDir(id: String): File? {
        entryOf(id)
        return withContext(Dispatchers.IO) { if (store.installedSizeBytes(id) != null) store.modelDir(id) else null }
    }

    override suspend fun defaultModel(slot: ModelSlot): ModelEntry? = withContext(Dispatchers.IO) {
        val id = defaults.get(slot) ?: return@withContext null
        manifest.models.firstOrNull { it.id == id && it.slot == slot && store.installedSizeBytes(id) != null }
    }

    private fun stateOf(entry: ModelEntry): Flow<ModelState> = downloader.progress(entry.id).map { install ->
        ModelState(entry, install, isDefault = install is InstallState.Installed && defaults.get(entry.slot) == entry.id)
    }

    private fun entryOf(id: String): ModelEntry =
        manifest.models.firstOrNull { it.id == id } ?: throw IllegalArgumentException("Unknown model id: $id")
}
