package dev.pitcrew.driving.engine

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import dev.pitcrew.core.log.PitcrewLog

/**
 * Sends the session's audio to the car's Bluetooth headset when one of the saved car devices is
 * connected: `setCommunicationDevice` selects its microphone (SCO or LE Audio), and the reply is
 * heard through it. [clear] hands the routing back, and must run when the session ends.
 *
 * Trade-off to verify with a real car: while a communication device is set, Android may carry music
 * over the headset's call profile, which sounds worse than A2DP.
 */
internal class CarAudioRoute(context: Context) {
    private val audio = context.applicationContext.getSystemService(AudioManager::class.java)
    private var applied = false

    /** Selects the first communication device whose address is in [carAddresses]. Returns whether one was found. */
    fun apply(carAddresses: Set<String>): Boolean {
        if (carAddresses.isEmpty()) return false
        val device = audio.availableCommunicationDevices.firstOrNull { it.isCarHeadset(carAddresses) } ?: return false
        val ok = try {
            audio.setCommunicationDevice(device)
        } catch (e: SecurityException) {
            PitcrewLog.w(TAG, "no permission to route audio to the car", e)
            false
        }
        applied = ok
        if (ok) PitcrewLog.i(TAG, "car route set (type ${device.type})") else PitcrewLog.w(TAG, "car route refused (type ${device.type})")
        return ok
    }

    fun clear() {
        if (!applied) return
        applied = false
        audio.clearCommunicationDevice()
    }

    private fun AudioDeviceInfo.isCarHeadset(addresses: Set<String>): Boolean =
        (type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO || type == AudioDeviceInfo.TYPE_BLE_HEADSET) &&
            addresses.any { it.equals(address, ignoreCase = true) }

    private companion object {
        const val TAG = "PitcrewAudio"
    }
}
