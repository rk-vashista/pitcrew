package dev.pitcrew.driving.tile

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.os.Bundle
import dev.pitcrew.core.log.PitcrewLog
import dev.pitcrew.driving.drivingControllerOrNull

/**
 * A transparent activity that exists for a moment: Android lets a visible app start the microphone
 * foreground service, so the Quick Settings tile opens this, which starts the session and finishes.
 * If the microphone permission has not been granted yet it opens the app instead, whose onboarding asks for it.
 */
public class DrivingTrampolineActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val controller = drivingControllerOrNull()
        val source = intent.getStringExtra(EXTRA_SOURCE) ?: "trampoline"
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            PitcrewLog.i(PitcrewLog.UI, "start requested ($source): the microphone is not allowed, opening the app")
            packageManager.getLaunchIntentForPackage(packageName)?.let(::startActivity)
        } else {
            PitcrewLog.i(PitcrewLog.UI, "start requested ($source): starting, controller=${controller != null}")
            controller?.startDriving()
        }
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }

    public companion object {
        /** Which entry point opened the trampoline, for the debug log: "tile" or "car_prompt". */
        public const val EXTRA_SOURCE: String = "source"
    }
}
