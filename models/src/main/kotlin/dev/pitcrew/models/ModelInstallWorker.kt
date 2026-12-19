package dev.pitcrew.models

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.sample
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.serialization.json.Json

private const val PROGRESS_INTERVAL_MS = 250L
private const val NOTIFICATION_INTERVAL_MS = 1000L

/**
 * Runs the install of one model in the background; a thin adapter between WorkManager and
 * [ModelInstaller].
 *
 * Stalls and dropped connections are retried inside the install ([FileFetcher]). If that runs out
 * the work asks WorkManager to try again later, with backoff and the network constraint, for a few
 * runs before it reports a failure; see [toOutcome].
 *
 * Being stopped by the system (for example when the network drops) is not a failure: partial files
 * stay on disk and the next run resumes them. Discarding them is [WorkManagerModelDownloader.cancel]'s job.
 *
 * The install holds the model's [ModelLocks] lock, so a run that starts while a stopped one is still
 * winding down waits for it instead of working on the same files.
 */
internal class ModelInstallWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    private val entry: ModelEntry by lazy {
        Json.decodeFromString(ModelEntry.serializer(), checkNotNull(inputData.getString(KEY_ENTRY)))
    }
    private val notification = DownloadNotification(context)

    override suspend fun getForegroundInfo(): ForegroundInfo = foregroundInfo(initialState())

    @OptIn(FlowPreview::class)
    override suspend fun doWork(): Result = coroutineScope {
        val graph = ModelsGraph(applicationContext)
        val state = MutableStateFlow<InstallState>(initialState())
        // Promoting to a foreground service can be refused (for example when started from the
        // background); the download still works without it, only less protected from being killed.
        val foreground = promote(state.value)
        setProgress(state.value.toProgressData())
        val progress = launch { state.sample(PROGRESS_INTERVAL_MS).collect { setProgress(it.toProgressData()) } }
        val notifications = if (foreground) {
            launch { state.sample(NOTIFICATION_INTERVAL_MS).collect { promote(it) } }
        } else {
            null
        }
        try {
            runInterruptible(Dispatchers.IO) {
                ModelLocks.withLock(entry.id) { graph.installer.install(entry) { state.value = it } }
            }
            graph.defaults.setIfAbsent(entry.slot, entry.id)
            Result.success()
        } catch (e: IOException) {
            // Class and message only: enough to tell a stall from a reset, nothing that identifies the user.
            Log.w(TAG, "Install of ${entry.id} failed on run $runAttemptCount: ${e.javaClass.name}: ${e.message}")
            when (val outcome = e.toOutcome(runAttemptCount, hasNetwork())) {
                InstallOutcome.Retry -> Result.retry()
                is InstallOutcome.Fail -> Result.failure(failureData(outcome.message))
            }
        } finally {
            progress.cancel()
            notifications?.cancel()
        }
    }

    /** Whether the device has an active network that claims to reach the internet. Assumed so when unknown. */
    private fun hasNetwork(): Boolean = try {
        val manager = applicationContext.getSystemService(ConnectivityManager::class.java)
        manager == null ||
            manager.getNetworkCapabilities(manager.activeNetwork)
                ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
    } catch (e: SecurityException) {
        true
    }

    private fun initialState() = InstallState.Downloading(0, entry.totalSizeBytes)

    private fun foregroundInfo(state: InstallState) = notification.foregroundInfo(entry.id, entry.name, state)

    private suspend fun promote(state: InstallState): Boolean = try {
        setForeground(foregroundInfo(state))
        true
    } catch (e: IllegalStateException) {
        false
    } catch (e: SecurityException) {
        false
    }

    internal companion object {
        const val KEY_ENTRY = "entry"
        const val TAG = "ModelInstall"
    }
}
