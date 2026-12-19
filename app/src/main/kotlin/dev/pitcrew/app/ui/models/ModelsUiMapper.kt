package dev.pitcrew.app.ui.models

import dev.pitcrew.app.ui.format.summarizeLanguages
import dev.pitcrew.app.ui.format.formatPercent
import dev.pitcrew.app.ui.format.formatProgress
import dev.pitcrew.app.ui.format.formatRamMb
import dev.pitcrew.app.ui.format.formatSize
import dev.pitcrew.app.ui.format.progressFraction
import dev.pitcrew.app.ui.onboarding.buildStarterCrew
import dev.pitcrew.core.ModelSlot
import dev.pitcrew.models.CrewModels
import dev.pitcrew.models.DeviceInfo
import dev.pitcrew.models.InstallState
import dev.pitcrew.models.ModelState

private const val BYTES_PER_MB = 1_000_000L

/**
 * Groups [models] by crew slot and formats them for display. Listener, thinker and voice lead; the voice detector
 * and the wake phrase's listener go to the support crew.
 *
 * Slots follow the declaration order of [ModelSlot] and are omitted when the catalogue has no
 * model for them. Installed models list the default first, then by name. Available models list
 * smallest download first, then by name, so the order does not change as downloads progress.
 */
fun buildModelsUiState(models: List<ModelState>, device: DeviceInfo): ModelsUiState {
    val bySlot = models.groupBy { it.entry.slot }
    val all = ModelSlot.entries.mapNotNull { slot ->
        val inSlot = bySlot[slot] ?: return@mapNotNull null
        val (installed, available) = inSlot.partition { it.install is InstallState.Installed }
        SlotUi(
            slot = slot,
            installed = installed
                .sortedWith(
                    compareByDescending<ModelState> { it.isDefault }
                        .thenBy(String.CASE_INSENSITIVE_ORDER) { it.entry.name }
                        .thenBy { it.entry.id },
                )
                .map { it.toItem(device) },
            available = available
                .sortedWith(
                    compareBy<ModelState> { it.entry.totalSizeBytes }
                        .thenBy(String.CASE_INSENSITIVE_ORDER) { it.entry.name }
                        .thenBy { it.entry.id },
                )
                .map { it.toItem(device) },
            usedStorage = formatSize(installed.sumOf { it.sizeOnDisk }),
            onDuty = installed.firstOrNull { it.isDefault }?.entry?.name,
        )
    }
    val starter = buildStarterCrew(models)
    return ModelsUiState(
        freeStorage = formatSize(device.freeStorageBytes),
        slots = all.filter { it.slot in MainSlots },
        support = SupportCrewUi(
            voiceDetector = all.firstOrNull { it.slot == ModelSlot.VAD },
            wakePhrase = models.firstOrNull { it.entry.id == CrewModels.WAKE_DETECTOR }?.toItem(device),
        ),
        recommended = RecommendedCrewUi(starter.download, starter.totalSize, starter.toRequest),
    )
}

/** The crew members the Crew screen leads with. The rest is the support crew. */
private val MainSlots = setOf(ModelSlot.LISTENER, ModelSlot.THINKER, ModelSlot.VOICE)

private val ModelState.sizeOnDisk: Long
    get() = (install as? InstallState.Installed)?.sizeOnDiskBytes ?: 0L

private fun ModelState.toItem(device: DeviceInfo) = ModelItem(
    id = entry.id,
    name = entry.name,
    description = entry.description,
    size = formatSize(if (install is InstallState.Installed) sizeOnDisk else entry.totalSizeBytes),
    quantization = entry.quantization,
    isDefault = isDefault,
    requiredRam = formatRamMb(entry.minRamMb).takeIf { entry.minRamMb.toLong() * BYTES_PER_MB > device.totalRamBytes },
    status = install.toStatus(),
    details = ModelDetails(
        license = entry.license,
        licenseUrl = entry.licenseUrl,
        languages = summarizeLanguages(entry.languages),
        ramNeed = formatRamMb(entry.minRamMb),
    ),
)

private fun InstallState.toStatus(): ModelStatus = when (this) {
    InstallState.NotInstalled -> ModelStatus.Available
    InstallState.Queued -> ModelStatus.Queued
    is InstallState.Downloading -> ModelStatus.Downloading(
        fraction = progressFraction(downloadedBytes, totalBytes),
        percent = formatPercent(downloadedBytes, totalBytes),
        bytes = formatProgress(downloadedBytes, totalBytes),
    )
    InstallState.Verifying -> ModelStatus.Verifying
    InstallState.Extracting -> ModelStatus.Extracting
    is InstallState.Installed -> ModelStatus.Installed
    is InstallState.Failed -> ModelStatus.Failed(message)
}
