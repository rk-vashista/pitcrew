package dev.pitcrew.models

import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.workDataOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json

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
    override fun enqueue(entry: ModelEntry) {
        entry.validate()
        val request = OneTimeWorkRequestBuilder<ModelInstallWorker>()
            .setInputData(workDataOf(ModelInstallWorker.KEY_ENTRY to Json.encodeToString(ModelEntry.serializer(), entry)))
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .build()
        workManager.enqueueUniqueWork(workName(entry.id), ExistingWorkPolicy.KEEP, request)
    }

    override fun cancel(id: String) {
        val cancelled = workManager.cancelUniqueWork(workName(id))
        // Only once WorkManager has stopped the work is it safe to remove what it left behind.
        // Pruning drops the finished records, so a failed install does not show as failed forever.
        cancelled.result.addListener(
            {
                store.discardIncomplete(id)
                workManager.pruneWork()
            },
            Dispatchers.IO.asExecutor(),
        )
    }

    override fun progress(id: String): Flow<InstallState> =
        workManager.getWorkInfosForUniqueWorkFlow(workName(id))
            .map { records -> stateOf(id, records) }
            .flowOn(Dispatchers.IO)

    private fun stateOf(id: String, records: List<WorkInfo>): InstallState {
        store.installedSizeBytes(id)?.let { return InstallState.Installed(it) }
        val record = records.firstOrNull { !it.state.isFinished } ?: records.firstOrNull()
        return record?.toInstallState() ?: InstallState.NotInstalled
    }

    private fun workName(id: String) = "install-model-$id"
}
