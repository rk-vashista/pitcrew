package dev.pitcrew.app.benchmark

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager

/** Hottest battery temperature, in °C, at which a benchmark may start. Heavy inference warms the phone further. */
const val MaxBenchmarkCelsius = 40f

/** Reads the phone's battery temperature. */
interface TemperatureReader {
    /** Battery temperature in °C, or null when the phone does not report one. */
    fun celsius(): Float?
}

/** Uses the sticky battery broadcast, which needs no permission and no receiver. */
class BatteryTemperatureReader(context: Context) : TemperatureReader {
    private val appContext = context.applicationContext

    override fun celsius(): Float? {
        val battery = appContext.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return null
        val tenths = battery.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
        return if (tenths == Int.MIN_VALUE) null else tenths / 10f
    }
}

/** True when [celsius] is known and above [MaxBenchmarkCelsius]. An unknown temperature does not block a run. */
fun isTooHot(celsius: Float?): Boolean = celsius != null && celsius > MaxBenchmarkCelsius
