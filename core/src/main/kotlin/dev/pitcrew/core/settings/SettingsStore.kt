package dev.pitcrew.core.settings

import kotlinx.coroutines.flow.StateFlow

/** Holds the user's [PitcrewSettings] and keeps them across app restarts. */
public interface SettingsStore {
    /** The current settings. Never empty: a fresh install holds the defaults. */
    public val settings: StateFlow<PitcrewSettings>

    /**
     * Replaces the settings with the result of [transform], applied to the latest value.
     *
     * Calls are applied one at a time, so concurrent updates do not overwrite each other. If
     * [transform] throws, for example because it builds an out-of-range [PitcrewSettings], nothing
     * changes and the exception reaches the caller.
     */
    public suspend fun update(transform: (PitcrewSettings) -> PitcrewSettings)
}
