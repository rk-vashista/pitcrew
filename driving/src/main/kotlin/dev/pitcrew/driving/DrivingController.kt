package dev.pitcrew.driving

import android.content.Context
import dev.pitcrew.core.assistant.DrivingController
import dev.pitcrew.core.wake.WakePhraseTester
import dev.pitcrew.driving.service.DrivingControllerImpl

private val lock = Any()

@Volatile
private var instance: DrivingControllerImpl? = null

/**
 * The process-wide [DrivingController], created on the first call with [deps].
 *
 * Call this from `Application.onCreate`, before anything else, so the notification actions, the Quick
 * Settings tile and the car-connection receiver (which Android may start in a fresh process, with no
 * activity) find it. Later calls return the same controller and ignore [deps].
 */
public fun drivingController(context: Context, deps: DrivingDependencies): DrivingController =
    instance ?: synchronized(lock) {
        instance ?: DrivingControllerImpl(context.applicationContext, deps).also { instance = it }
    }

/**
 * The controller created by [drivingController] with dependencies.
 *
 * @throws IllegalStateException if the app has not created it yet.
 */
public fun drivingController(context: Context): DrivingController =
    checkNotNull(instance) { "Create the controller in Application.onCreate with drivingController(context, deps)" }

/**
 * "Test it" for the wake phrase. It needs the controller created by [drivingController] with dependencies, but no
 * running session, only the microphone permission and a visible app.
 *
 * @throws IllegalStateException if the app has not created the controller yet.
 */
public fun wakePhraseTester(context: Context): WakePhraseTester =
    checkNotNull(instance) { "Create the controller in Application.onCreate with drivingController(context, deps)" }.wakeTester

/** The controller if it exists, for components that Android may start before the app wired anything. */
internal fun drivingControllerOrNull(): DrivingControllerImpl? = instance
