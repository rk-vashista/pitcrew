package dev.pitcrew.models

/** Where a model is in its install lifecycle. */
public sealed interface InstallState {
    /** Not on the device. */
    public data object NotInstalled : InstallState

    /** Download requested but not started yet. */
    public data object Queued : InstallState

    /** Files are being downloaded. [totalBytes] is the sum over all files of the model. */
    public data class Downloading(val downloadedBytes: Long, val totalBytes: Long) : InstallState

    /** Downloaded files are being checked against their SHA-256. */
    public data object Verifying : InstallState

    /** Archives are being extracted into the model directory. */
    public data object Extracting : InstallState

    /** Ready to use. [sizeOnDiskBytes] is the space the installed model occupies. */
    public data class Installed(val sizeOnDiskBytes: Long) : InstallState

    /** The install failed; [message] is suitable for showing to the user. */
    public data class Failed(val message: String) : InstallState
}
