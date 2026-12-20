package dev.pitcrew.driving.engine

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import dev.pitcrew.core.log.PitcrewLog
import java.util.concurrent.Executor
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/**
 * Routes audio over a call link for the length of one capture, and hands it back afterwards.
 * [engage] and [release] are paired and may nest.
 */
internal interface CommunicationRoute {
    /** True when a saved car device that uses its microphone is connected right now, so [engage] has something to select. */
    fun wanted(): Boolean = false

    /**
     * Selects the car's microphone and returns once Android says it is selected, or false (with nothing held) if there
     * is none, it was refused or [timeoutMillis] passed. The link may still be opening: the caller waits for live audio.
     */
    suspend fun engage(timeoutMillis: Long): Boolean = false

    /** Gives back one [engage] that returned true. */
    fun release()

    /** Hands the routing back whatever the count says. For the end of a session. */
    fun releaseAll()

    object None : CommunicationRoute {
        override fun release() = Unit
        override fun releaseAll() = Unit
    }
}

/**
 * Uses the car's Bluetooth headset microphone (SCO or LE Audio) while a command is being captured, when one of the
 * saved car devices that opted in ([dev.pitcrew.core.settings.CarDevice.useMicrophone]) is connected:
 * `setCommunicationDevice` selects it, and the change listener says when Android has done so.
 *
 * It is engaged only for the capture and released straight after. While a communication device is set, Android carries
 * everything over the headset's call profile, narrow band and quiet, which is what made music sound muffled when it was
 * held for the whole session. Nothing here is touched while the session only listens for the wake word, and
 * [releaseAll] runs when the session ends.
 *
 * @param carAddresses the Bluetooth addresses of the saved car devices that use their microphone, read each time.
 */
internal class CarAudioRoute(context: Context, private val carAddresses: () -> Set<String>) : CommunicationRoute {
    private val audio = context.applicationContext.getSystemService(AudioManager::class.java)
    private var holders = 0
    private var applied = false
    private val direct = Executor { it.run() }

    @Synchronized
    override fun wanted(): Boolean = findDevice(carAddresses()) != null

    override suspend fun engage(timeoutMillis: Long): Boolean {
        val device = synchronized(this) {
            if (holders > 0 && applied) {
                holders++
                return true
            }
            findDevice(carAddresses())
        } ?: return false
        val selected = select(device, timeoutMillis)
        synchronized(this) {
            if (!selected) {
                // Android may have taken the request even though it never told us: do not leave it set.
                runCatching { audio.clearCommunicationDevice() }
                applied = false
                return false
            }
            holders++
            applied = true
            return true
        }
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

    /** The first connected communication device whose address is in [addresses]. */
    private fun findDevice(addresses: Set<String>): AudioDeviceInfo? {
        if (addresses.isEmpty()) return null
        val available = audio.availableCommunicationDevices
        val device = available.firstOrNull { it.isCarHeadset(addresses) }
        if (device == null) {
            // Types only: no addresses or names in the log.
            PitcrewLog.d(TAG, "no car microphone among ${available.size} communication devices, types ${available.map { it.type }}")
        }
        return device
    }

    /** Asks for [device] and waits for the platform to report it as the communication device. */
    private suspend fun select(device: AudioDeviceInfo, timeoutMillis: Long): Boolean {
        val chosen = withTimeoutOrNull(timeoutMillis) {
            suspendCancellableCoroutine { continuation ->
                lateinit var listener: AudioManager.OnCommunicationDeviceChangedListener
                listener = AudioManager.OnCommunicationDeviceChangedListener { now ->
                    if (now?.id == device.id && continuation.isActive) {
                        audio.removeOnCommunicationDeviceChangedListener(listener)
                        continuation.resume(true)
                    }
                }
                audio.addOnCommunicationDeviceChangedListener(direct, listener)
                continuation.invokeOnCancellation { audio.removeOnCommunicationDeviceChangedListener(listener) }
                val accepted = try {
                    audio.setCommunicationDevice(device)
                } catch (e: SecurityException) {
                    PitcrewLog.w(TAG, "no permission to route audio to the car", e)
                    false
                }
                if (!accepted) {
                    audio.removeOnCommunicationDeviceChangedListener(listener)
                    PitcrewLog.w(TAG, "car microphone refused (type ${device.type})")
                    if (continuation.isActive) continuation.resume(false)
                } else if (audio.communicationDevice?.id == device.id && continuation.isActive) {
                    // Already reported before the listener could see it.
                    audio.removeOnCommunicationDeviceChangedListener(listener)
                    continuation.resume(true)
                }
            }
        }
        if (chosen == true) PitcrewLog.i(TAG, "car microphone selected (type ${device.type})") else PitcrewLog.w(TAG, "car microphone not selected (type ${device.type}, refused or too slow)")
        return chosen == true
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
