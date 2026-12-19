package dev.pitcrew.driving.car

import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dev.pitcrew.driving.drivingControllerOrNull

/**
 * Reacts to a saved car Bluetooth device connecting or disconnecting. Android does not let a broadcast
 * receiver start the microphone, so a connection only posts a "Start driving mode" notification whose
 * tap starts the session. A disconnection ends the session when the user asked for that.
 *
 * Which devices count as "the car" is `PitcrewSettings.carDevices`, matched by address. The manifest
 * receiver is allowed for these two broadcasts on every API level.
 */
public class CarConnectionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action != BluetoothDevice.ACTION_ACL_CONNECTED && action != BluetoothDevice.ACTION_ACL_DISCONNECTED) return
        val controller = drivingControllerOrNull() ?: return
        val device = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java) ?: return
        val settings = controller.settingsNow()
        if (settings.carDevices.none { it.address.equals(device.address, ignoreCase = true) }) return
        when (action) {
            BluetoothDevice.ACTION_ACL_CONNECTED -> if (settings.promptOnCarConnect && !controller.active.value) controller.offerStart()
            BluetoothDevice.ACTION_ACL_DISCONNECTED -> {
                controller.cancelOffer()
                if (settings.stopOnCarDisconnect && controller.active.value) controller.stopDriving()
            }
        }
    }
}
