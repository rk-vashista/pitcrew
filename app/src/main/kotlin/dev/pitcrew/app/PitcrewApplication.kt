package dev.pitcrew.app

import android.app.Application
import dev.pitcrew.app.di.AppContainer

/** Application entry point; owns the app-wide [AppContainer]. */
class PitcrewApplication : Application() {
    val container: AppContainer by lazy { AppContainer(this) }
}
