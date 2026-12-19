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
import dev.pitcrew.driving.runtime.SessionNotifications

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
        // Whoever started us with startForegroundService expects a foreground service within seconds, or
        // Android kills the app. So become one first, whatever else is wrong, and stop afterwards.
        val text = controller?.statusText ?: "Open Pitcrew to finish setup"
        if (!becomeForeground(text)) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (controller == null) {
            Log.w(TAG, "no driving controller: create it in Application.onCreate")
            stopSelf()
            return START_NOT_STICKY
        }
        when (action) {
            ACTION_STOP -> {
                controller.stopDriving()
                stopSelf()
            }
            ACTION_TALK -> controller.talk()
            else -> controller.onServiceStarted()
        }
        return START_NOT_STICKY
    }

    /**
     * Becomes a foreground service of type microphone. False if the microphone permission is missing
     * (Android throws without it), which only happens for a stale notification action: every start the
     * app makes checks the permission first.
     */
    private fun becomeForeground(text: String): Boolean {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            Log.w(TAG, "RECORD_AUDIO missing, not starting")
            return false
        }
        return try {
            val notification = SessionNotifications(this).session(text)
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
            true
        } catch (e: SecurityException) {
            Log.w(TAG, "foreground start refused: ${e::class.simpleName}")
            false
        } catch (e: IllegalStateException) {
            Log.w(TAG, "foreground start not allowed: ${e::class.simpleName}")
            false
        }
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
