package dev.pitcrew.app.di

import android.content.Context
import dev.pitcrew.app.fake.FakeDrivingController
import dev.pitcrew.app.fake.FakeToolAvailability
import dev.pitcrew.app.system.AndroidBondedDevices
import dev.pitcrew.app.system.AndroidPermissionChecker
import dev.pitcrew.app.system.BondedDevices
import dev.pitcrew.app.system.PermissionsRepository
import dev.pitcrew.core.assistant.DrivingController
import dev.pitcrew.core.settings.SettingsStore
import dev.pitcrew.core.tools.ToolAvailability
import dev.pitcrew.driving.settings.createSettingsStore
import dev.pitcrew.models.ModelRepository
import dev.pitcrew.models.createModelRepository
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

    // MERGE (1 of 2): the real tools. Replace the next line with
    //     private val toolbox = createToolbox(appContext)
    //     val toolAvailability: ToolAvailability = toolbox.availability
    val toolAvailability: ToolAvailability = FakeToolAvailability()

    // MERGE (2 of 2): the real driving controller. Replace the next line with
    //     val drivingController: DrivingController =
    //         drivingController(appContext, DrivingDependencies(modelRepository, settingsStore, toolbox))
    val drivingController: DrivingController = FakeDrivingController()

    val permissions = PermissionsRepository(AndroidPermissionChecker(appContext), toolAvailability, scope)
    val bondedDevices: BondedDevices = AndroidBondedDevices(appContext)
}
