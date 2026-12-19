package dev.pitcrew.app.ui.models

import dev.pitcrew.app.ui.format.summarizeLanguages
import dev.pitcrew.app.ui.format.formatPercent
import dev.pitcrew.app.ui.format.formatProgress
import dev.pitcrew.app.ui.format.formatRamMb
import dev.pitcrew.app.ui.format.formatSize
import dev.pitcrew.app.ui.format.progressFraction
import dev.pitcrew.core.ModelSlot
import dev.pitcrew.models.DeviceInfo
import dev.pitcrew.models.InstallState
import dev.pitcrew.models.ModelState

private const val BYTES_PER_MB = 1_000_000L

/**
 * Groups [models] by crew slot and formats them for display.
 *
 * Slots follow the declaration order of [ModelSlot] and are omitted when the catalogue has no
 * model for them. Installed models list the default first, then by name. Available models list
 * smallest download first, then by name, so the order does not change as downloads progress.
 */
fun buildModelsUiState(models: List<ModelState>, device: DeviceInfo): ModelsUiState {
    val bySlot = models.groupBy { it.entry.slot }
    val slots = ModelSlot.entries.mapNotNull { slot ->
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
    return ModelsUiState(freeStorage = formatSize(device.freeStorageBytes), slots = slots)
}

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
