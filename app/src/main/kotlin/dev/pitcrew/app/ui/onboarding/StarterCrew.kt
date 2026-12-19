package dev.pitcrew.app.ui.onboarding

import androidx.compose.runtime.Immutable
import dev.pitcrew.app.ui.format.formatSize
import dev.pitcrew.app.ui.format.progressFraction
import dev.pitcrew.core.ModelSlot
import dev.pitcrew.models.InstallState
import dev.pitcrew.models.ModelState

/** Ids of the models onboarding recommends. They must exist in the bundled manifest. */
internal object StarterIds {
    const val MOONSHINE = "moonshine-tiny-en"
    const val WHISPER = "whisper-tiny-en"
    const val FUNCTION_GEMMA = "functiongemma-270m-it-q4km"
    const val GEMMA = "gemma-3-1b-it-q4km"
    const val PIPER_AMY = "piper-en-us-amy-medium"
    const val SILERO = "silero-vad"
    const val WAKE_WORD = "kws-zipformer-gigaspeech-3.3m-int8"

    /** The two listeners the user can choose between. The first is the recommended one. */
    val Listeners = listOf(MOONSHINE, WHISPER)
}

/** What the user picked on the crew step. */
data class StarterSelection(
    val listenerId: String = StarterIds.MOONSHINE,
    val smarterThinker: Boolean = false,
)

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
 * The recommended crew for the current [StarterSelection]: its models, one list per optional
 * choice, and a single [download] summary.
 *
 * @property listenerOptions the listeners to choose between, with the selected one first.
 * @property smarterThinker the optional Gemma upgrade, or null when the manifest lacks it.
 */
@Immutable
data class StarterCrew(
    val items: List<StarterItem>,
    val listenerOptions: List<StarterItem>,
    val smarterThinker: StarterItem?,
    val selection: StarterSelection,
    val download: StarterDownload,
    /** Ids that still need a download request: not installed and not already running. */
    val toRequest: List<String>,
) {
    companion object {
        val Empty = StarterCrew(
            items = emptyList(),
            listenerOptions = emptyList(),
            smarterThinker = null,
            selection = StarterSelection(),
            download = StarterDownload.Idle(remaining = formatSize(0)),
            toRequest = emptyList(),
        )
    }
}

/** Builds the starter crew from the catalogue. Models missing from the manifest are left out. */
fun buildStarterCrew(models: List<ModelState>, selection: StarterSelection): StarterCrew {
    val byId = models.associateBy { it.entry.id }
    fun item(id: String): StarterItem? = byId[id]?.let {
        StarterItem(
            id = id,
            slot = it.entry.slot,
            name = it.entry.name,
            description = it.entry.description,
            size = formatSize(it.entry.totalSizeBytes),
            installed = it.install is InstallState.Installed,
        )
    }

    val chosenIds = buildList {
        add(selection.listenerId)
        add(StarterIds.FUNCTION_GEMMA)
        if (selection.smarterThinker) add(StarterIds.GEMMA)
        add(StarterIds.PIPER_AMY)
        add(StarterIds.SILERO)
        add(StarterIds.WAKE_WORD)
    }.filter { it in byId }
    val chosen = chosenIds.map { byId.getValue(it) }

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
        items = chosenIds.mapNotNull(::item),
        listenerOptions = StarterIds.Listeners.mapNotNull(::item)
            .sortedByDescending { it.id == selection.listenerId },
        smarterThinker = item(StarterIds.GEMMA),
        selection = selection,
        download = download,
        toRequest = chosen.filter { it.install.canStart() }.map { it.entry.id },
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
