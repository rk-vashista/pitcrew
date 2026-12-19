package dev.pitcrew.models

import dev.pitcrew.core.ModelSlot
import java.io.File

/**
 * What [RetiredModels.cleanUp] did, for the log and for tests.
 *
 * @property deleted ids of the model directories that were removed.
 * @property freedBytes how much disk space they held.
 * @property clearedDefaults slots whose stored default pointed at a model that is no longer in the catalogue.
 * @property promoted slots that got another installed model as their default in place of a cleared one.
 */
internal data class RetiredReport(
    val deleted: List<String>,
    val freedBytes: Long,
    val clearedDefaults: List<ModelSlot>,
    val promoted: Map<ModelSlot, String>,
)

/**
 * Removes models that an older version of the app installed and the current catalogue no longer offers
 * (for example Whisper tiny or Moonshine tiny). They would otherwise sit on disk, unlisted and
 * unreachable, and a stored default that points at one would stop the replacement from ever becoming
 * the default.
 *
 * Only directories directly under the models root whose name is not a catalogue id are deleted, so a
 * partial download of a current model is left to the downloader. Defaults that name an unknown model are
 * cleared; a slot that lost its default gets an installed catalogue model of that slot, if there is one.
 */
internal object RetiredModels {
    fun cleanUp(
        root: File,
        manifest: ModelManifest,
        store: ModelStore,
        defaults: ModelDefaults,
        log: (String) -> Unit = {},
    ): RetiredReport {
        val known = manifest.models.map { it.id }.toSet()
        val deleted = ArrayList<String>()
        var freed = 0L
        for (dir in root.listFiles { f -> f.isDirectory }.orEmpty().sortedBy { it.name }) {
            if (dir.name in known) continue
            val size = dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
            if (dir.deleteRecursively()) {
                deleted += dir.name
                freed += size
                log("removed retired model ${dir.name}, freed $size bytes")
            } else {
                log("could not remove retired model ${dir.name}")
            }
        }
        val cleared = defaults.clearUnknown(known)
        cleared.forEach { log("cleared the default for ${it.name.lowercase()}: it named a retired model") }
        val promoted = LinkedHashMap<ModelSlot, String>()
        for (slot in cleared) {
            if (slot !in ModelSlot.entries) continue
            val replacement = manifest.models.firstOrNull { it.slot == slot && store.installedSizeBytes(it.id) != null } ?: continue
            defaults.setIfAbsent(slot, replacement.id) // automatic, so the recommended listener can still take over
            promoted[slot] = replacement.id
            log("${replacement.id} is now the default ${slot.name.lowercase()}")
        }
        return RetiredReport(deleted, freed, cleared, promoted)
    }
}
