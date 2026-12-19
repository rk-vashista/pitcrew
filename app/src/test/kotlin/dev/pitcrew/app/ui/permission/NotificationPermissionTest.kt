package dev.pitcrew.app.ui.permission

import android.os.Build
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationPermissionTest {
    private val android13 = Build.VERSION_CODES.TIRAMISU

    @Test
    fun `asks on first use when not granted`() {
        assertTrue(shouldRequestNotificationPermission(android13, granted = false, alreadyRequested = false))
    }

    @Test
    fun `never asks twice`() {
        assertFalse(shouldRequestNotificationPermission(android13, granted = false, alreadyRequested = true))
    }

    @Test
    fun `does not ask when already granted`() {
        assertFalse(shouldRequestNotificationPermission(android13, granted = true, alreadyRequested = false))
    }

    @Test
    fun `does not ask before android 13`() {
        assertFalse(
            shouldRequestNotificationPermission(Build.VERSION_CODES.S_V2, granted = false, alreadyRequested = false),
        )
    }
}
