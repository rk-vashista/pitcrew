package dev.pitcrew.driving.service

import android.Manifest
import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import dev.pitcrew.core.log.PitcrewLog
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
 * When it cannot do its job it says why through the controller, so the Drive screen can show it.
 */
public class DrivingService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val controller = drivingControllerOrNull()
        val action = intent?.action ?: ACTION_START
        PitcrewLog.i(TAG, "service command: $action")
        // Whoever started us with startForegroundService expects a foreground service within seconds, or
        // Android kills the app. So become one first, whatever else is wrong, and stop afterwards.
        val text = controller?.statusText ?: "Open Pitcrew to finish setup"
        val refusal = becomeForeground(text)
        if (refusal != null) {
            controller?.onServiceRefused(refusal, recoverable = false)
            stopSelf()
            return START_NOT_STICKY
        }
        if (controller == null) {
            PitcrewLog.e(TAG, "no driving controller: create it in Application.onCreate")
            stopSelf()
            return START_NOT_STICKY
        }
        when (action) {
            ACTION_STOP -> {
                controller.stopDriving()
                stopSelf()
            }
            ACTION_TALK -> controller.talk()
            ACTION_END_CALL -> controller.endCall()
            else -> controller.onServiceStarted(this)
        }
        return START_NOT_STICKY
    }

    /**
     * Becomes a foreground service of type microphone. Returns why it could not, as a message for the
     * user, or null on success. The permission can be missing for a stale notification action: every start
     * the app makes checks it first.
     */
    private fun becomeForeground(text: String): String? {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            PitcrewLog.w(TAG, "RECORD_AUDIO missing, not starting")
            return StartDecision.MIC_DENIED
        }
        return try {
            // The controller's own builder knows whether a call is up, so a relaunched service shows End call, not Talk.
            val notification = drivingControllerOrNull()?.notificationFor(text) ?: SessionNotifications(this).session(text)
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
            null
        } catch (e: SecurityException) {
            PitcrewLog.w(TAG, "foreground start refused", e)
            StartDecision.MIC_DENIED
        } catch (e: IllegalStateException) {
            PitcrewLog.w(TAG, "foreground start not allowed", e)
            "Open Pitcrew to start driving mode."
        }
    }

    override fun onDestroy() {
        PitcrewLog.i(TAG, "service destroyed")
        drivingControllerOrNull()?.onServiceDestroyed(this)
        super.onDestroy()
    }

    public companion object {
        public const val ACTION_START: String = "dev.pitcrew.driving.START"
        public const val ACTION_TALK: String = "dev.pitcrew.driving.TALK"
        public const val ACTION_STOP: String = "dev.pitcrew.driving.STOP"
        public const val ACTION_END_CALL: String = "dev.pitcrew.driving.END_CALL"
        internal const val NOTIFICATION_ID = 7100
        private const val TAG = PitcrewLog.DRIVING
    }
}
