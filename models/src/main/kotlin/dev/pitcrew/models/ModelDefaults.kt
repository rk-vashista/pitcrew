package dev.pitcrew.models

import android.content.SharedPreferences
import dev.pitcrew.core.ModelSlot

/** Remembers which installed model is the default for each [ModelSlot]. */
internal class ModelDefaults(private val prefs: SharedPreferences) {
    /** The id of the default model for [slot], if one has been chosen. */
    fun get(slot: ModelSlot): String? = prefs.getString(key(slot), null)

    /** Makes [id] the default for [slot]. */
    fun set(slot: ModelSlot, id: String) {
        prefs.edit().putString(key(slot), id).apply()
    }

    /** Makes [id] the default for [slot] unless the slot already has one. */
    fun setIfAbsent(slot: ModelSlot, id: String) {
        if (get(slot) == null) set(slot, id)
    }

    /** Forgets [id] as the default for [slot]; a different default is left alone. */
    fun clear(slot: ModelSlot, id: String) {
        if (get(slot) == id) prefs.edit().remove(key(slot)).apply()
    }

    private fun key(slot: ModelSlot) = "default_${slot.name.lowercase()}"
}
