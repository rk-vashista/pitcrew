package dev.pitcrew.models

import android.app.ActivityManager
import android.content.Context
import android.os.StatFs

/** Reads RAM from the system and free storage from the volume that holds the models. */
internal class AndroidDeviceCapabilities(private val context: Context) : DeviceCapabilities {
    override fun current(): DeviceInfo {
        val memory = ActivityManager.MemoryInfo()
        context.getSystemService(ActivityManager::class.java).getMemoryInfo(memory)
        return DeviceInfo(
            totalRamBytes = memory.totalMem,
            freeStorageBytes = StatFs(context.filesDir.path).availableBytes,
        )
    }
}
