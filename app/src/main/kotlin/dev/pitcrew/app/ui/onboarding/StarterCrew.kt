package dev.pitcrew.app.ui.onboarding

import androidx.compose.runtime.Immutable
import dev.pitcrew.app.ui.format.formatSize
import dev.pitcrew.app.ui.format.progressFraction
import dev.pitcrew.core.ModelSlot
import dev.pitcrew.models.CrewModels
import dev.pitcrew.models.InstallState
import dev.pitcrew.models.ModelState

/** One model of the starter set, ready to show. */
@Immutable
data class StarterItem(
    val id: String,
    val slot: ModelSlot,
    val name: String,
    val description: String,
    val size: String,
    val installed: Boolean,
)

/** How the starter set's downloads are going, as one summary. */
sealed interface StarterDownload {
    /** Nothing started. [remaining] is what a download would fetch, for example "462 MB". */
    data class Idle(val remaining: String) : StarterDownload

    /** At least one model is queued or downloading. [fraction] covers the whole set. */
    data class InProgress(val fraction: Float, val percent: Int, val done: Int, val total: Int) : StarterDownload

    /** Every model of the set is installed. */
    data object Done : StarterDownload

    /** Nothing is running and [message] says why the last attempt stopped. */
    data class Failed(val message: String, val remaining: String) : StarterDownload
}

/**
 * The recommended crew: its models and a single [download] summary. Which listener leads is decided by
 * [CrewModels.DEFAULT_LISTENER]; the rest is fixed.
 *
 * @property items the recommended models, in download order, with the listener first.
 * @property toRequest ids that still need a download request: not installed and not already running.
 */
@Immutable
data class StarterCrew(
    val items: List<StarterItem>,
    val download: StarterDownload,
    val toRequest: List<String>,
    /** The download size of the whole set, for example "915 MB", whatever is installed already. */
    val totalSize: String = "",
) {
    companion object {
        val Empty = StarterCrew(items = emptyList(), download = StarterDownload.Idle(remaining = formatSize(0)), toRequest = emptyList())
    }
}

/** Builds the recommended crew from the catalogue. Models missing from the manifest are left out. */
fun buildStarterCrew(models: List<ModelState>): StarterCrew {
    val byId = models.associateBy { it.entry.id }
    val chosen = CrewModels.Recommended.mapNotNull { byId[it] }

    val remainingBytes = chosen.filter { it.install !is InstallState.Installed }.sumOf { it.entry.totalSizeBytes }
    val inFlight = chosen.any { it.install.isRunning() }
    val failure = chosen.firstNotNullOfOrNull { (it.install as? InstallState.Failed)?.message }
    val totalBytes = chosen.sumOf { it.entry.totalSizeBytes }
    val doneBytes = chosen.sumOf { it.install.bytesDone(it.entry.totalSizeBytes) }
    val download = when {
        chosen.isNotEmpty() && chosen.all { it.install is InstallState.Installed } -> StarterDownload.Done
        inFlight -> {
            val fraction = progressFraction(doneBytes, totalBytes)
            StarterDownload.InProgress(
                fraction = fraction,
                percent = (fraction * 100).toInt(),
                done = chosen.count { it.install is InstallState.Installed },
                total = chosen.size,
            )
        }
        failure != null -> StarterDownload.Failed(failure, formatSize(remainingBytes))
        else -> StarterDownload.Idle(formatSize(remainingBytes))
    }

    return StarterCrew(
        items = chosen.map {
            StarterItem(
                id = it.entry.id,
                slot = it.entry.slot,
                name = it.entry.name,
                description = it.entry.description,
                size = formatSize(it.entry.totalSizeBytes),
                installed = it.install is InstallState.Installed,
            )
        },
        download = download,
        toRequest = chosen.filter { it.install.canStart() }.map { it.entry.id },
        totalSize = formatSize(totalBytes),
    )
}

private fun InstallState.isRunning(): Boolean = when (this) {
    InstallState.Queued, is InstallState.Downloading, InstallState.Verifying, InstallState.Extracting -> true
    else -> false
}

private fun InstallState.canStart(): Boolean = this == InstallState.NotInstalled || this is InstallState.Failed

private fun InstallState.bytesDone(totalBytes: Long): Long = when (this) {
    is InstallState.Installed, InstallState.Verifying, InstallState.Extracting -> totalBytes
    is InstallState.Downloading -> downloadedBytes.coerceIn(0L, totalBytes)
    else -> 0L
}
