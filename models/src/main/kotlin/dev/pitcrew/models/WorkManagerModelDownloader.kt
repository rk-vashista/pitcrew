package dev.pitcrew.models

import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.workDataOf
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.Json

private const val RETRY_BACKOFF_SECONDS = 30L

/**
 * A [ModelDownloader] that runs each install as unique, expedited WorkManager work.
 *
 * What is on disk is authoritative: a model with its installed marker is [InstallState.Installed]
 * whatever the work records say, since those outlive deletions.
 */
internal class WorkManagerModelDownloader(
    private val workManager: WorkManager,
    private val store: ModelStore,
) : ModelDownloader {
    private val dismissed = MutableStateFlow<Set<UUID>>(emptySet())

    override fun enqueue(entry: ModelEntry) {
        entry.validate()
        val request = OneTimeWorkRequestBuilder<ModelInstallWorker>()
            .setInputData(workDataOf(ModelInstallWorker.KEY_ENTRY to Json.encodeToString(ModelEntry.serializer(), entry)))
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, RETRY_BACKOFF_SECONDS, TimeUnit.SECONDS)
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .build()
        workManager.enqueueUniqueWork(workName(entry.id), ExistingWorkPolicy.KEEP, request)
    }

    override fun cancel(id: String) {
        val name = workName(id)
        workManager.cancelUniqueWork(name).result.addListener(
            {
                // The cancellation is recorded as soon as WorkManager has told the worker to stop,
                // which can be before it has. Waiting for the model's lock waits for it to let go.
                ModelLocks.withLock(id) { store.discardIncomplete(id) }
                dismissFinishedRecords(name)
            },
            Dispatchers.IO.asExecutor(),
        )
    }

    override fun progress(id: String): Flow<InstallState> =
        combine(workManager.getWorkInfosForUniqueWorkFlow(workName(id)), dismissed) { records, hidden ->
            store.installedSizeBytes(id)?.let { InstallState.Installed(it) } ?: installStateOf(records, hidden)
        }
            .distinctUntilChanged()
            .flowOn(Dispatchers.IO)

    /**
     * Stops showing a failed or cancelled install, such as a failure that lingers from before a
     * retry that was then cancelled. Work records cannot be removed one model at a time (only all
     * at once), so they are remembered instead; a new attempt is a new record and shows again.
     * Lost when the process dies, which at worst brings an old failure back.
     */
    private fun dismissFinishedRecords(name: String) {
        val finished = workManager.getWorkInfosForUniqueWork(name).get().filter { it.state.isFinished }
        dismissed.update { it + finished.map(WorkInfo::id) }
    }

    private fun workName(id: String) = "install-model-$id"
}
