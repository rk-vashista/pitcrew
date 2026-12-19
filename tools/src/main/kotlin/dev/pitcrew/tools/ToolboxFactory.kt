package dev.pitcrew.tools

import android.Manifest
import android.content.Context
import dev.pitcrew.core.tools.Requirement
import dev.pitcrew.core.tools.Toolbox
import dev.pitcrew.tools.availability.ToolAvailabilityImpl
import dev.pitcrew.tools.calls.CallToolImpl
import dev.pitcrew.tools.media.MediaToolImpl
import dev.pitcrew.tools.messages.MessagesToolImpl
import dev.pitcrew.tools.notifications.Notifications
import kotlinx.coroutines.flow.map

/**
 * Builds the phone tools. Call once, from `Application.onCreate`, and share the result: the
 * tools keep a small amount of process-wide state (the messages seen by the notification listener).
 *
 * Nothing here needs a permission to construct. Each tool reports what is missing through
 * [Toolbox.availability] and fails with a clear result instead of throwing.
 */
public fun createToolbox(context: Context): Toolbox {
    val app = context.applicationContext
    Notifications.configure(app)
    val availability = ToolAvailabilityImpl(app)
    val hasAccess = { availability.hasNotificationAccess() }
    return Toolbox(
        messages = MessagesToolImpl(Notifications.store, hasAccess),
        media = MediaToolImpl(app, hasAccess),
        calls = CallToolImpl(
            context = app,
            granted = { availability.granted(it) },
            phoneStateGranted = availability.missing.map { Requirement.READ_PHONE_STATE !in it },
        ),
        availability = availability,
    )
}
