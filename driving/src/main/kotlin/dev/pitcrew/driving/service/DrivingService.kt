package dev.pitcrew.driving.service

import android.Manifest
import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.util.Log
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import dev.pitcrew.driving.drivingControllerOrNull

/**
 * The foreground service that keeps a driving session alive with the screen off. Its type is
 * `microphone`: it records audio for the wake word and for commands. It deliberately does not declare
 * `mediaPlayback`, because Pitcrew plays no media; the headset button needs only a `MediaSession`,
 * and its short replies use the assistant audio stream under this service's focus.
 *
 * The service holds nothing itself: the controller owns the session and the microphone, and this class
 * keeps the notification, handles its Talk and Stop actions and tells the controller when it starts and stops.
 */
public class DrivingService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val controller = drivingControllerOrNull()
        val action = intent?.action ?: ACTION_START
        if (controller == null) {
            // Android started us in a fresh process and the app never created the controller. Nothing can run.
            Log.w(TAG, "no driving controller: create it in Application.onCreate")
            stopSelfSafely()
            return START_NOT_STICKY
        }
        when (action) {
            ACTION_STOP -> {
                // A foreground service started with startForegroundService must still call startForeground before it stops.
                promote(controller)
                controller.stopDriving()
                stopSelf()
            }
            ACTION_TALK -> {
                promote(controller)
                controller.talk()
            }
            else -> {
                if (promote(controller)) controller.onServiceStarted() else stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    /** Becomes a foreground service. Returns false if the microphone permission is missing, which Android would punish with a crash. */
    private fun promote(controller: DrivingControllerImpl): Boolean {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            Log.w(TAG, "RECORD_AUDIO missing, not starting")
            stopSelfSafely()
            return false
        }
        return try {
            ServiceCompat.startForeground(
                this, NOTIFICATION_ID, controller.notificationFor(controller.statusText), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE,
            )
            true
        } catch (e: SecurityException) {
            Log.w(TAG, "foreground start refused: ${e::class.simpleName}")
            stopSelfSafely()
            false
        } catch (e: IllegalStateException) {
            Log.w(TAG, "foreground start not allowed: ${e::class.simpleName}")
            stopSelfSafely()
            false
        }
    }

    private fun stopSelfSafely() {
        stopSelf()
    }

    override fun onDestroy() {
        drivingControllerOrNull()?.onServiceDestroyed()
        super.onDestroy()
    }

    public companion object {
        public const val ACTION_START: String = "dev.pitcrew.driving.START"
        public const val ACTION_TALK: String = "dev.pitcrew.driving.TALK"
        public const val ACTION_STOP: String = "dev.pitcrew.driving.STOP"
        internal const val NOTIFICATION_ID = 7100
        private const val TAG = "PitcrewDriving"
    }
}
