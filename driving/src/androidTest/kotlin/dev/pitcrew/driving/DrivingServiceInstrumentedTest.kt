package dev.pitcrew.driving

import android.Manifest
import android.app.ActivityManager
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import dev.pitcrew.driving.service.DrivingService
import dev.pitcrew.driving.tile.DrivingTrampolineActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The foreground service and the controller on a device: start from a visible activity (the same route
 * the Quick Settings tile uses), see the notification with Talk and Stop, then stop and check nothing is
 * left running. A bare instrumentation process may not count as "visible" to Android, so the start goes
 * through the trampoline activity, which also proves that path.
 */
@RunWith(AndroidJUnit4::class)
class DrivingServiceInstrumentedTest {
    @get:Rule
    val permissions: GrantPermissionRule = GrantPermissionRule.grant(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS)

    private val context: Context get() = InstrumentationRegistry.getInstrumentation().targetContext

    private fun waitFor(timeoutMillis: Long, what: String, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMillis
        while (System.currentTimeMillis() < deadline) {
            if (condition()) return
            Thread.sleep(100)
        }
        error("Timed out waiting for $what")
    }

    @Suppress("DEPRECATION")
    private fun serviceRunning(): Boolean =
        context.getSystemService(ActivityManager::class.java).getRunningServices(100).any { it.service.className == DrivingService::class.java.name }

    @Test
    fun startFromAnActivityShowsTheNotificationAndStopReleasesEverything() {
        val controller = DeviceRig.controller
        assertFalse(controller.active.value)

        ActivityScenario.launch<DrivingTrampolineActivity>(Intent(context, DrivingTrampolineActivity::class.java)).use {
            waitFor(90_000, "the session to become active") { controller.active.value }
        }
        assertTrue("service should be running", serviceRunning())

        val notifications = context.getSystemService(NotificationManager::class.java).activeNotifications.filter { it.id == 7100 }
        assertEquals("one session notification", 1, notifications.size)
        val actions = notifications.single().notification.actions.map { it.title.toString() }
        Log.i("PitcrewService", "session notification actions: $actions text=${notifications.single().notification.extras.getCharSequence("android.text")}")
        assertTrue("Talk and Stop actions expected, got $actions", "Talk" in actions && "Stop" in actions)

        controller.stopDriving()
        waitFor(30_000, "the session to stop") { !controller.active.value && !serviceRunning() }
        assertTrue("notification should be gone", context.getSystemService(NotificationManager::class.java).activeNotifications.none { it.id == 7100 })
    }

    @Test
    fun startWithoutTheMicrophonePermissionIsAnErrorStateNotACrash() {
        // Revoke through the shell, since the rule granted it for the other test only.
        InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand("pm revoke ${context.packageName} ${Manifest.permission.RECORD_AUDIO}").close()
        Thread.sleep(500)
        val controller = DeviceRig.controller
        controller.startDriving()
        Thread.sleep(1_000)
        assertFalse(controller.active.value)
        val state = controller.session.state.value
        Log.i("PitcrewService", "state without permission: $state")
        assertTrue("expected an Error state, got $state", state is dev.pitcrew.core.assistant.AssistantState.Error)
    }
}
