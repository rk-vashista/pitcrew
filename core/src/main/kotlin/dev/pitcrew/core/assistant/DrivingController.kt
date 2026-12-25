package dev.pitcrew.core.assistant

import kotlinx.coroutines.flow.StateFlow

/** Owns the driving session lifecycle. One per process. */
public interface DrivingController {
    /** The live assistant session. Usable for text/debug even when not driving. */
    public val session: AssistantSession

    /** True while a driving session (foreground service, mic, wake word) is running. */
    public val active: StateFlow<Boolean>

    /**
     * True from the moment a start was accepted until the session is live or the start failed. Then [active] is still false,
     * the models are loading (see [AssistantSession.crewStatus]) and [startDriving] is ignored. Cleared on every failure.
     */
    public val starting: StateFlow<Boolean>

    /** True while a phone call is in progress ([dev.pitcrew.core.tools.CallPhase.OFFHOOK]) during a driving session. Pitcrew neither speaks nor listens then. */
    public val callInProgress: StateFlow<Boolean>

    /**
     * Ends the call in progress (the End call button and notification action). Does nothing when no call is in progress. A failure
     * shows on [AssistantSession.state] as an error. There is no voice command for it: the call owns the microphone.
     */
    public fun endCall()

    /** Starts driving mode. Must be called while the app is visible or from a user-initiated entry point (notification action, tile), because Android forbids starting the microphone from the background. */
    public fun startDriving()

    /** Stops driving mode, releases the mic, and unloads models if memory is needed. */
    public fun stopDriving()
}
