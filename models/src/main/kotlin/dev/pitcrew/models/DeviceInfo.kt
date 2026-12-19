package dev.pitcrew.models

/**
 * Resources of the device, used to warn about models that will not fit.
 *
 * @property totalRamBytes Total physical memory.
 * @property freeStorageBytes Storage currently available for model downloads.
 */
public data class DeviceInfo(
    val totalRamBytes: Long,
    val freeStorageBytes: Long,
)

/** Reads the current [DeviceInfo]. */
public interface DeviceCapabilities {
    /** Takes a fresh reading; free storage changes as models are installed and removed. */
    public fun current(): DeviceInfo
}
