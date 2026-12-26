package dev.pitcrew.app

import android.app.Application
import android.content.pm.ApplicationInfo
import dev.pitcrew.app.di.AppContainer
import dev.pitcrew.core.log.PitcrewLog
import dev.pitcrew.core.log.RotatingFileLog
import java.io.File

/** Application entry point; owns the app-wide [AppContainer]. */
class PitcrewApplication : Application() {
    /** Built eagerly in [onCreate]; never null once the process has started. */
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        // First of all, so every later line is logged under the right rules: warnings always, state and timings
        // only in a debuggable build, and never a message from somebody else. Read at run time, not from
        // BuildConfig, which the library modules do not generate.
        configureLogging(debuggable = applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0) {
            getExternalFilesDir(DEBUG_LOG_DIR)
        }
        // Before anything else: the Quick Settings tile, notification actions and the car-connection
        // receiver can start a fresh process with no activity, and they do nothing if the driving
        // controller does not exist yet. The container creates it.
        container = AppContainer(this)
    }
}

/** Under `Android/data/<package>/files`, which adb can read without root. */
private const val DEBUG_LOG_DIR = "debug-log"

/**
 * Decides what gets logged. A debuggable build also keeps its log in a rotating file (about 2 MB x 2) that survives
 * logcat's small buffer; a release build never asks for [debugLogDir], so it has no log file.
 */
internal fun configureLogging(debuggable: Boolean, debugLogDir: () -> File?) {
    PitcrewLog.debug = debuggable
    PitcrewLog.mirror = if (debuggable) runCatching(debugLogDir).getOrNull()?.let { RotatingFileLog(it) } else null
}
