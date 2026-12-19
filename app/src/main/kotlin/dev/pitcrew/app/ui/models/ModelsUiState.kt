package dev.pitcrew.app.ui.models

import androidx.compose.runtime.Immutable
import dev.pitcrew.app.ui.format.LanguageSummary
import dev.pitcrew.app.ui.onboarding.StarterDownload
import dev.pitcrew.core.ModelSlot

/**
 * Everything the Models tab shows, already grouped by crew slot with display-ready text.
 *
 * @property isLoading True until the repository has emitted its first catalogue and device reading.
 * @property freeStorage Free device storage, for example "12.4 GB".
 * @property slots The three main crew members (listener, thinker, voice) that have at least one model, in crew order.
 * @property support The crew that works behind the scenes, shown in a collapsed section.
 * @property recommended How far the recommended crew is from installed, for the banner on top.
 */
@Immutable
data class ModelsUiState(
    val isLoading: Boolean = false,
    val freeStorage: String = "",
    val slots: List<SlotUi> = emptyList(),
    val support: SupportCrewUi = SupportCrewUi(),
    val recommended: RecommendedCrewUi = RecommendedCrewUi(),
) {
    companion object {
        val Loading = ModelsUiState(isLoading = true)
    }
}

/**
 * The support crew: the voice detector and whatever hears the wake phrase.
 *
 * @property voiceDetector the voice detector slot, or null when the catalogue has none.
 * @property wakePhrase Moonshine base as the wake phrase's listener, shown as its own row. It is the same model as
 * the listener entry, not a second download, so deleting it from either place turns the wake phrase off.
 */
@Immutable
data class SupportCrewUi(
    val voiceDetector: SlotUi? = null,
    val wakePhrase: ModelItem? = null,
)

/**
 * The recommended crew's progress, for the banner.
 *
 * @property download nothing started, in progress, done or failed, with sizes.
 * @property totalSize what the whole crew weighs, for example "915 MB".
 * @property toRequest ids still to ask for when the user taps "Download recommended crew".
 */
@Immutable
data class RecommendedCrewUi(
    val download: StarterDownload = StarterDownload.Done,
    val totalSize: String = "",
    val toRequest: List<String> = emptyList(),
)

/**
 * One crew slot and its models.
 *
 * @property installed Installed models, the default first.
 * @property available Models that are not installed: downloadable, in progress or failed.
 * @property usedStorage Disk space taken by [installed], for example "142 MB".
 * @property onDuty Name of the installed default, the model the crew uses, or null when none is installed.
 */
@Immutable
data class SlotUi(
    val slot: ModelSlot,
    val installed: List<ModelItem>,
    val available: List<ModelItem>,
    val usedStorage: String,
    val onDuty: String? = null,
)

/**
 * A model row.
 *
 * @property size Size on disk for an installed model, download size otherwise.
 * @property requiredRam Set when the device has less RAM than the model needs, for example "2 GB".
 */
@Immutable
data class ModelItem(
    val id: String,
    val name: String,
    val description: String,
    val size: String,
    val quantization: String,
    val isDefault: Boolean,
    val requiredRam: String?,
    val status: ModelStatus,
    val details: ModelDetails,
)

/**
 * The facts behind a row, shown when it is expanded.
 *
 * @property license Licence name exactly as the manifest gives it.
 * @property licenseUrl Link to the licence text, if the manifest has one.
 * @property languages The supported languages, summarised.
 * @property ramNeed RAM the manifest recommends, for example "1.6 GB".
 */
@Immutable
data class ModelDetails(
    val license: String,
    val licenseUrl: String?,
    val languages: LanguageSummary,
    val ramNeed: String,
)

/** Where a [ModelItem] is in its install lifecycle, with progress text already formatted. */
sealed interface ModelStatus {
    data object Available : ModelStatus

    data object Queued : ModelStatus

    /**
     * @property fraction Progress in 0..1 for the progress bar.
     * @property percent For example "34%".
     * @property bytes For example "120 / 806 MB".
     */
    data class Downloading(val fraction: Float, val percent: String, val bytes: String) : ModelStatus

    data object Verifying : ModelStatus

    data object Extracting : ModelStatus

    data object Installed : ModelStatus

    data class Failed(val message: String) : ModelStatus
}
