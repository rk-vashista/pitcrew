package dev.pitcrew.app.system

import android.bluetooth.BluetoothManager
import android.content.Context
import dev.pitcrew.core.settings.CarDevice
import dev.pitcrew.core.settings.CarKit

/** The phone's paired Bluetooth devices, for choosing which ones count as "the car". */
interface BondedDevices {
    /** Paired devices, or an empty list when the permission is missing or Bluetooth is unavailable. */
    fun list(): List<CarDevice>
}

class AndroidBondedDevices(context: Context) : BondedDevices {
    private val appContext = context.applicationContext

    @Suppress("MissingPermission")
    override fun list(): List<CarDevice> = try {
        appContext.getSystemService(BluetoothManager::class.java)?.adapter?.bondedDevices.orEmpty()
            // A real car kit has its microphone used by default; earbuds and speakers do not (see CarKit).
            .map {
                val name = it.name ?: it.address
                CarDevice(address = it.address, name = name, useMicrophone = CarKit.isCarKit(it.bluetoothClass?.deviceClass, name))
            }
            .sortedBy { it.name.lowercase() }
    } catch (_: SecurityException) {
        emptyList()
    }
}
