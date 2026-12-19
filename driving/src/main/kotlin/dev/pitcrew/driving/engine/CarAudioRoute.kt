package dev.pitcrew.driving.engine

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import dev.pitcrew.core.log.PitcrewLog

/**
 * Routes audio over a call link for the length of one capture, and hands it back afterwards.
 * [engage] and [release] are paired and may nest.
 */
internal interface CommunicationRoute {
    fun engage()

    fun release()

    /** Hands the routing back whatever the count says. For the end of a session. */
    fun releaseAll()

    object None : CommunicationRoute {
        override fun engage() = Unit
        override fun release() = Unit
        override fun releaseAll() = Unit
    }
}

/**
 * Uses the car's Bluetooth headset microphone (SCO or LE Audio) while a command is being captured, when
 * one of the saved car devices is connected: `setCommunicationDevice` selects it.
 *
 * It is engaged only for the capture and released straight after. While a communication device is set,
 * Android carries everything over the headset's call profile, narrow band and quiet, which is what made
 * music sound muffled when it was held for the whole session. Nothing here is touched while the session
 * only listens for the wake word, and [releaseAll] runs when the session ends.
 *
 * @param carAddresses the saved car devices' Bluetooth addresses, read each time.
 */
internal class CarAudioRoute(context: Context, private val carAddresses: () -> Set<String>) : CommunicationRoute {
    private val audio = context.applicationContext.getSystemService(AudioManager::class.java)
    private var holders = 0
    private var applied = false

    @Synchronized
    override fun engage() {
        if (holders++ > 0) return
        applied = apply(carAddresses())
    }

    @Synchronized
    override fun release() {
        if (holders == 0) return
        if (--holders == 0) clear()
    }

    @Synchronized
    override fun releaseAll() {
        holders = 0
        clear()
    }

    /** Selects the first communication device whose address is in [addresses]. Returns whether one was found. */
    private fun apply(addresses: Set<String>): Boolean {
        if (addresses.isEmpty()) return false
        val available = audio.availableCommunicationDevices
        val device = available.firstOrNull { it.isCarHeadset(addresses) }
        if (device == null) {
            // Types only: no addresses or names in the log.
            PitcrewLog.d(TAG, "no saved car device among ${available.size} communication devices, types ${available.map { it.type }}")
            return false
        }
        val ok = try {
            audio.setCommunicationDevice(device)
        } catch (e: SecurityException) {
            PitcrewLog.w(TAG, "no permission to route audio to the car", e)
            false
        }
        if (ok) PitcrewLog.i(TAG, "car microphone on for this capture (type ${device.type})") else PitcrewLog.w(TAG, "car route refused (type ${device.type})")
        return ok
    }

    private fun clear() {
        if (!applied) return
        applied = false
        audio.clearCommunicationDevice()
        PitcrewLog.i(TAG, "car microphone released")
    }

    private fun AudioDeviceInfo.isCarHeadset(addresses: Set<String>): Boolean =
        (type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO || type == AudioDeviceInfo.TYPE_BLE_HEADSET) &&
            addresses.any { it.equals(address, ignoreCase = true) }

    private companion object {
        const val TAG = "PitcrewAudio"
    }
}
