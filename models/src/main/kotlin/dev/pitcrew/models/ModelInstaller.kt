package dev.pitcrew.models

/**
 * Brings one [ModelEntry] from the network onto disk: downloads and verifies every file, unpacks
 * archives, and finally marks the model installed. Blocking; call it off the main thread.
 */
internal class ModelInstaller(
    private val store: ModelStore,
    private val fetcher: FileFetcher,
) {
    /** Installs [entry], reporting each state change to [onState]. Throws [java.io.IOException] on failure. */
    fun install(entry: ModelEntry, onState: (InstallState) -> Unit) {
        val total = entry.totalSizeBytes
        var finishedBytes = 0L
        for (file in entry.files) {
            val listener = object : FetchListener {
                override fun onProgress(bytesOnDisk: Long) = onState(InstallState.Downloading(finishedBytes + bytesOnDisk, total))
                override fun onVerifying() = onState(InstallState.Verifying)
            }
            fetcher.fetch(file, store.fileFor(entry.id, file), listener)
            finishedBytes += file.sizeBytes
        }
        for (file in entry.files.filter { it.archive == ArchiveType.TAR_BZ2 }) {
            onState(InstallState.Extracting)
            val archive = store.fileFor(entry.id, file)
            TarBz2Extractor.extractInto(archive, store.modelDir(entry.id))
            archive.delete()
        }
        store.markInstalled(entry.id)
    }
}
