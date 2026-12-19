package dev.pitcrew.app.system

import android.Manifest
import android.os.Build
import dev.pitcrew.core.tools.Requirement

/**
 * Something the user grants to Pitcrew, as the UI groups it: one row in onboarding and in Settings.
 * [Calls] bundles the two phone permissions, since they are explained and asked for together.
 */
enum class AppPermission(
    /** Runtime permissions to request. Empty for [NotificationAccess], which is a system settings switch. */
    val runtimePermissions: List<String>,
    /** The core features break without it. Optional ones can be skipped for good. */
    val required: Boolean,
) {
    Microphone(listOf(Manifest.permission.RECORD_AUDIO), required = true),
    Notifications(
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) listOf(Manifest.permission.POST_NOTIFICATIONS) else emptyList(),
        required = false,
    ),
    NotificationAccess(emptyList(), required = true),
    Calls(listOf(Manifest.permission.READ_PHONE_STATE, Manifest.permission.ANSWER_PHONE_CALLS), required = false),
    Contacts(listOf(Manifest.permission.READ_CONTACTS), required = false),
    Bluetooth(
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) listOf(Manifest.permission.BLUETOOTH_CONNECT) else emptyList(),
        required = false,
    ),
}

/** The permission that satisfies this tool requirement. */
fun Requirement.toAppPermission(): AppPermission = when (this) {
    Requirement.NOTIFICATION_ACCESS -> AppPermission.NotificationAccess
    Requirement.READ_PHONE_STATE, Requirement.ANSWER_PHONE_CALLS -> AppPermission.Calls
    Requirement.READ_CONTACTS -> AppPermission.Contacts
}
