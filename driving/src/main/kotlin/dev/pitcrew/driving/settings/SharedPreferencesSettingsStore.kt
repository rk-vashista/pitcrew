package dev.pitcrew.driving.settings

import android.content.Context
import android.content.SharedPreferences
import dev.pitcrew.core.settings.PitcrewSettings
import dev.pitcrew.core.settings.SettingsStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * A [SettingsStore] that keeps every [PitcrewSettings] field in a private `SharedPreferences` file.
 *
 * It is safe to call from any thread. Updates run one at a time, so a read-modify-write in one caller
 * cannot overwrite another's. The preferences are read once, when the store is created, so create it
 * where a small file read is acceptable and share the instance: two stores on one file do not see each
 * other's changes.
 *
 * @param preferences where the settings are kept.
 */
public class SharedPreferencesSettingsStore internal constructor(
    private val preferences: SharedPreferences,
    carKits: CarKitCheck = CarKitCheck.Undecided,
) : SettingsStore {
    /** Opens the store's own preferences file in the application [context]. */
    public constructor(context: Context) : this(
        context.applicationContext.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE),
        AndroidCarKitCheck(context),
    )

    init {
        migrateCarMicrophones(carKits)
    }

    private val state = MutableStateFlow(SettingsCodec.decode(preferences.all))
    private val writeLock = Mutex()

    override val settings: StateFlow<PitcrewSettings> = state.asStateFlow()

    override suspend fun update(transform: (PitcrewSettings) -> PitcrewSettings) {
        writeLock.withLock {
            val current = state.value
            val next = transform(current)
            if (next == current) return
            persist(next)
            state.value = next
        }
    }

    /**
     * Saved car devices from before each had a microphone choice get one: on for a real car kit, off for earbuds and the
     * like. Runs once (the stored set of microphone addresses, even an empty one, marks it done; the first save writes it too) and waits, to try again
     * at the next start, while Bluetooth cannot be read.
     */
    private fun migrateCarMicrophones(carKits: CarKitCheck) {
        val stored = preferences.all
        if (SettingsCodec.hasMicDecision(stored)) return
        val devices = SettingsCodec.decode(stored).carDevices
        if (devices.isEmpty()) return // nothing to decide; the first device added is saved with its own choice
        val chosen = mutableSetOf<String>()
        for (device in devices) {
            val isCar = carKits.isCarKit(device) ?: return
            if (isCar) chosen += device.address.uppercase()
        }
        preferences.edit().putStringSet(SettingsCodec.CAR_DEVICES_MIC, chosen).apply()
    }

    private fun persist(settings: PitcrewSettings) {
        val editor = preferences.edit()
        for ((key, value) in SettingsCodec.encode(settings)) {
            when (value) {
                is Boolean -> editor.putBoolean(key, value)
                is Int -> editor.putInt(key, value)
                is Float -> editor.putFloat(key, value)
                is String -> editor.putString(key, value)
                is Set<*> -> editor.putStringSet(key, value.filterIsInstanceTo(mutableSetOf<String>()))
                else -> error("Unsupported preference value for $key: ${value::class}")
            }
        }
        editor.apply()
    }

    private companion object {
        const val PREFERENCES_NAME = "pitcrew_settings"
    }
}

/** Creates the app's [SettingsStore], backed by `SharedPreferences`. Create it once and share it. */
public fun createSettingsStore(context: Context): SettingsStore = SharedPreferencesSettingsStore(context)
