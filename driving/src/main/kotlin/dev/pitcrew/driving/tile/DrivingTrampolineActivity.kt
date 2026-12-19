package dev.pitcrew.driving.tile

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.os.Bundle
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
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            packageManager.getLaunchIntentForPackage(packageName)?.let(::startActivity)
        } else {
            controller?.startDriving()
        }
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }
}
