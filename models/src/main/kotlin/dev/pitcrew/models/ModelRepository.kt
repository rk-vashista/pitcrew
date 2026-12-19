package dev.pitcrew.models

import dev.pitcrew.core.ModelSlot
import kotlinx.coroutines.flow.Flow
import java.io.File

/**
 * The single entry point the UI uses to browse and manage models.
 *
 * Operations are fire-and-observe: they change state, and the result shows up on [models].
 * Failures are reported as [InstallState.Failed], not thrown, except for unknown ids.
 */
public interface ModelRepository {
    /** Every catalogue model with its current state, re-emitted whenever any of them changes. */
    public val models: Flow<List<ModelState>>

    /** Device resources, re-emitted when free storage changes. */
    public val device: Flow<DeviceInfo>

    /** Starts installing the model [id]. No-op if it is already queued, downloading or installed. */
    public suspend fun download(id: String)

    /** Aborts an in-progress install of [id] and discards its partial files. */
    public suspend fun cancel(id: String)

    /**
     * Removes the installed model [id] from disk. Clears its default status if it had it. Waits for
     * any install of [id] that is still stopping before it deletes the files.
     */
    public suspend fun delete(id: String)

    /** Makes the installed model [id] the default for its slot, replacing the previous default. */
    public suspend fun setDefault(id: String)

    /**
     * The install directory of the model [id], or null unless it is fully installed (a partial or
     * in-progress install has no usable directory). Throws [IllegalArgumentException] for an unknown id.
     */
    public suspend fun modelDir(id: String): File?

    /** The installed default model for [slot], or null if none is chosen or the chosen one is not installed. */
    public suspend fun defaultModel(slot: ModelSlot): ModelEntry?
}
