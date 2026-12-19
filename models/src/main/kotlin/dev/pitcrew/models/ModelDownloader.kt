package dev.pitcrew.models

import kotlinx.coroutines.flow.Flow

/**
 * Downloads, verifies and unpacks models in the background.
 *
 * Implementations keep working when the app is not in the foreground.
 */
public interface ModelDownloader {
    /** Schedules the install of [entry]. Re-enqueueing an in-progress install has no effect. */
    public fun enqueue(entry: ModelEntry)

    /**
     * Cancels the install of the model [id] and discards its partial files, and stops reporting a
     * failed install of it. Other models are unaffected. Returns before the files are gone; a
     * [enqueue] made straight afterwards waits for the cancelled install to wind down first.
     */
    public fun cancel(id: String)

    /**
     * Observes the install of the model [id]. Emits the current state first, then every change
     * ([InstallState.Queued] through [InstallState.Installed] or [InstallState.Failed]).
     */
    public fun progress(id: String): Flow<InstallState>
}
