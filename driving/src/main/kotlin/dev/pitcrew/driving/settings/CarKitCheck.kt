package dev.pitcrew.driving.settings

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.content.Context
import dev.pitcrew.core.log.PitcrewLog
import dev.pitcrew.core.settings.CarDevice
import dev.pitcrew.core.settings.CarKit

/** Decides whether a saved device is a real car kit, for the first-run choice of which microphones to use. */
internal fun interface CarKitCheck {
    /** True or false, or null when it cannot be told yet (Bluetooth cannot be read): ask again later. */
    fun isCarKit(device: CarDevice): Boolean?

    companion object {
        /** Never decides, so nothing is migrated. */
        val Undecided = CarKitCheck { null }
    }
}

/** Reads the paired device's Bluetooth class from Android, then applies [CarKit]. */
internal class AndroidCarKitCheck(context: Context) : CarKitCheck {
    private val adapter = context.applicationContext.getSystemService(BluetoothManager::class.java)?.adapter

    @SuppressLint("MissingPermission") // Caught below: without BLUETOOTH_CONNECT the answer is "not yet".
    override fun isCarKit(device: CarDevice): Boolean? {
        val bluetooth = adapter ?: return null
        val paired = try {
            bluetooth.bondedDevices.orEmpty().firstOrNull { it.address.equals(device.address, ignoreCase = true) }
        } catch (_: SecurityException) {
            return null
        }
        // A device that is no longer paired has no class: its name has to do.
        val deviceClass = paired?.bluetoothClass?.deviceClass
        val result = CarKit.isCarKit(deviceClass, device.name)
        PitcrewLog.i(TAG, "saved car device \"${device.name}\" (${if (paired == null) "not paired" else "paired"}): ${CarKit.describe(deviceClass, device.name)}")
        return result
    }

    private companion object {
        const val TAG = "PitcrewAudio"
    }
}
