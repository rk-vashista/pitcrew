package dev.pitcrew.app.data

import dev.pitcrew.core.ModelSlot
import dev.pitcrew.models.DeviceInfo
import dev.pitcrew.models.InstallState
import dev.pitcrew.models.ModelEntry
import dev.pitcrew.models.ModelRepository
import dev.pitcrew.models.ModelState
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

private const val DOWNLOAD_STEPS = 20
private const val FAILURE_STEP = 12
private const val VERIFY_STEPS = 3
private const val FAILURE_MESSAGE = "Connection lost. Check your network and try again."

/**
 * An in-memory [ModelRepository] for tests. It never touches the network or the disk.
 *
 * A download walks through Queued, then Downloading in [DOWNLOAD_STEPS] steps, then Verifying,
 * then Installed, pausing [stepDelayMillis] between steps (about 5 s with the default). Models
 * in [flakyIds] fail once partway through their first download so the failure and retry UI can
 * be exercised. The simulation runs in [scope], so a test can pass a virtual-time scope.
 *
 * @param seed The catalogue and its initial states.
 * @param baseDevice Device resources with nothing installed; free storage shrinks as models install.
 * @param scope Where simulated downloads run.
 * @param stepDelayMillis Pause between simulated progress steps.
 * @param flakyIds Ids of models whose first download fails.
 */
internal class FakeModelRepository(
    seed: List<ModelState> = SampleModelStates,
    private val baseDevice: DeviceInfo = SampleDevice,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    private val stepDelayMillis: Long = 250L,
    private val flakyIds: Set<String> = emptySet(),
) : ModelRepository {
    private val states = MutableStateFlow(seed)
    private val jobs = ConcurrentHashMap<String, Job>()
    private val alreadyFailed = ConcurrentHashMap.newKeySet<String>()

    override val models: Flow<List<ModelState>> = states

    override val device: Flow<DeviceInfo> = states.map { list ->
        val usedBytes = list.sumOf { (it.install as? InstallState.Installed)?.sizeOnDiskBytes ?: 0L }
        baseDevice.copy(freeStorageBytes = (baseDevice.freeStorageBytes - usedBytes).coerceAtLeast(0L))
    }

    override suspend fun download(id: String) {
        requireKnown(id)
        var started = false
        states.update { list ->
            started = false
            list.map { state ->
                if (state.entry.id == id && state.install.canStartDownload) {
                    started = true
                    state.copy(install = InstallState.Queued)
                } else {
                    state
                }
            }
        }
        if (started) jobs[id] = scope.launch { simulateDownload(id) }
    }

    override suspend fun cancel(id: String) {
        requireKnown(id)
        jobs.remove(id)?.cancel()
        updateInProgress(id, InstallState.NotInstalled)
    }

    override suspend fun delete(id: String) {
        requireKnown(id)
        states.update { list ->
            list.map { state ->
                if (state.entry.id == id && state.install is InstallState.Installed) {
                    state.copy(install = InstallState.NotInstalled, isDefault = false)
                } else {
                    state
                }
            }
        }
    }

    override suspend fun setDefault(id: String) {
        val target = requireKnown(id)
        require(target.install is InstallState.Installed) { "Model $id is not installed" }
        states.update { list ->
            list.map { state ->
                if (state.entry.slot == target.entry.slot) state.copy(isDefault = state.entry.id == id) else state
            }
        }
    }

    override suspend fun modelDir(id: String): File? =
        if (requireKnown(id).install is InstallState.Installed) File("/fake/models/$id") else null

    override suspend fun defaultModel(slot: ModelSlot): ModelEntry? = states.value
        .firstOrNull { it.entry.slot == slot && it.isDefault && it.install is InstallState.Installed }
        ?.entry

    private fun requireKnown(id: String): ModelState =
        requireNotNull(states.value.firstOrNull { it.entry.id == id }) { "Unknown model: $id" }

    private suspend fun simulateDownload(id: String) {
        val totalBytes = requireKnown(id).entry.totalSizeBytes
        delay(stepDelayMillis)
        for (step in 0..DOWNLOAD_STEPS) {
            if (id in flakyIds && step == FAILURE_STEP && alreadyFailed.add(id)) {
                updateInProgress(id, InstallState.Failed(FAILURE_MESSAGE))
                return
            }
            updateInProgress(id, InstallState.Downloading(totalBytes * step / DOWNLOAD_STEPS, totalBytes))
            delay(stepDelayMillis)
        }
        updateInProgress(id, InstallState.Verifying)
        delay(stepDelayMillis * VERIFY_STEPS)
        updateInProgress(id, InstallState.Installed(totalBytes))
    }

    /** Applies [next] unless the model was cancelled or deleted in the meantime. */
    private fun updateInProgress(id: String, next: InstallState) {
        states.update { list ->
            list.map { state ->
                if (state.entry.id == id && state.install.isInProgress) state.copy(install = next) else state
            }
        }
    }
}

private val InstallState.isInProgress: Boolean
    get() = this is InstallState.Queued ||
        this is InstallState.Downloading ||
        this is InstallState.Verifying ||
        this is InstallState.Extracting

private val InstallState.canStartDownload: Boolean
    get() = this is InstallState.NotInstalled || this is InstallState.Failed
