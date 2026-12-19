package dev.pitcrew.app

import android.app.Application
import dev.pitcrew.app.di.AppContainer

/** Application entry point; owns the app-wide [AppContainer]. */
class PitcrewApplication : Application() {
    /** Built eagerly in [onCreate]; never null once the process has started. */
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        // Before anything else: the Quick Settings tile, notification actions and the car-connection
        // receiver can start a fresh process with no activity, and they do nothing if the driving
        // controller does not exist yet. The container creates it.
        container = AppContainer(this)
    }
}
