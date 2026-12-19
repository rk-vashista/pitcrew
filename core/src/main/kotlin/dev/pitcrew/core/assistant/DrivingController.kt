package dev.pitcrew.core.assistant

import kotlinx.coroutines.flow.StateFlow

/** Owns the driving session lifecycle. One per process. */
public interface DrivingController {
    /** The live assistant session. Usable for text/debug even when not driving. */
    public val session: AssistantSession

    /** True while a driving session (foreground service, mic, wake word) is running. */
    public val active: StateFlow<Boolean>

    /** Starts driving mode. Must be called while the app is visible or from a user-initiated entry point (notification action, tile), because Android forbids starting the microphone from the background. */
    public fun startDriving()

    /** Stops driving mode, releases the mic, and unloads models if memory is needed. */
    public fun stopDriving()
}
