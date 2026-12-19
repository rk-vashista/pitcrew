package dev.pitcrew.app.di

import android.content.Context
import dev.pitcrew.app.system.AndroidBondedDevices
import dev.pitcrew.app.system.AndroidPermissionChecker
import dev.pitcrew.app.system.BondedDevices
import dev.pitcrew.app.system.PermissionsRepository
import dev.pitcrew.core.assistant.DrivingController
import dev.pitcrew.core.settings.SettingsStore
import dev.pitcrew.core.tools.ToolAvailability
import dev.pitcrew.core.tools.Toolbox
import dev.pitcrew.driving.DrivingDependencies
import dev.pitcrew.driving.drivingController
import dev.pitcrew.driving.wakePhraseTester
import dev.pitcrew.core.wake.WakePhraseTester
import dev.pitcrew.driving.settings.createSettingsStore
import dev.pitcrew.models.ModelRepository
import dev.pitcrew.models.createModelRepository
import dev.pitcrew.tools.createToolbox
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/**
 * Hand-rolled dependency container, created once by the application. This is the only place that
 * knows which concrete classes back the contracts in `core`.
 *
 * @param context The application context, passed to dependencies that need one.
 */
class AppContainer(context: Context) {
    val appContext: Context = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val modelRepository: ModelRepository = createModelRepository(appContext)
    val settingsStore: SettingsStore = createSettingsStore(appContext)

    private val toolbox: Toolbox = createToolbox(appContext)
    val toolAvailability: ToolAvailability = toolbox.availability

    /** Whether music is playing now, for the Drive screen's Music quick action. False without notification access. */
    val mediaPlaying: suspend () -> Boolean = toolbox.media::isPlaying

    /** Created here, not on first use: the tile, notification actions and car receiver may start a fresh process. */
    val drivingController: DrivingController =
        drivingController(appContext, DrivingDependencies(modelRepository, settingsStore, toolbox))

    val permissions = PermissionsRepository(AndroidPermissionChecker(appContext), toolAvailability, scope)
    val bondedDevices: BondedDevices = AndroidBondedDevices(appContext)

    /** "Test it" for the wake phrase in Settings. */
    val wakeTester: WakePhraseTester = wakePhraseTester(appContext)

    /** Set when onboarding ends with "Customize", so the app opens on the Crew screen once. */
    @Volatile
    var startOnCrew: Boolean = false
}
