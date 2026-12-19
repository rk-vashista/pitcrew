package dev.pitcrew.app.ui.onboarding

import dev.pitcrew.app.system.AppPermission
import dev.pitcrew.app.system.PermissionsState

/**
 * The first-run steps, one concept each. Every step can be left without finishing it: nothing here
 * blocks the user, and what they skip can be set up later in Settings.
 *
 * @property permission the permission the step is about, if any.
 */
enum class OnboardingStep(val permission: AppPermission? = null) {
    Welcome,
    Crew,
    Microphone(AppPermission.Microphone),
    Notifications(AppPermission.Notifications),
    NotificationAccess(AppPermission.NotificationAccess),
    Calls(AppPermission.Calls),
    Car(AppPermission.Bluetooth),
    Done;

    val first: Boolean get() = this == entries.first()
    val last: Boolean get() = this == entries.last()

    /** The step after this one, or this one at the end. */
    fun next(): OnboardingStep = entries.getOrElse(ordinal + 1) { this }

    /** The step before this one, or this one at the start. */
    fun previous(): OnboardingStep = entries.getOrElse(ordinal - 1) { this }

    /** Whether this step's permission is already granted. Steps without a permission are never "satisfied". */
    fun isSatisfied(permissions: PermissionsState): Boolean = permission?.let(permissions::isGranted) ?: false

    companion object {
        /** The step for a saved position, falling back to the first when it is out of range. */
        fun fromOrdinal(ordinal: Int): OnboardingStep = entries.getOrElse(ordinal) { Welcome }
    }
}
