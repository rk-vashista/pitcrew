package dev.pitcrew.models

/**
 * A catalogue entry together with its on-device status.
 *
 * @property entry The model as described by the manifest.
 * @property install Current install lifecycle state.
 * @property isDefault Whether this is the default model for its slot.
 */
public data class ModelState(
    val entry: ModelEntry,
    val install: InstallState,
    val isDefault: Boolean,
)
