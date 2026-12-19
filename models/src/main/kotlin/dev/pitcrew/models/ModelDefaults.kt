package dev.pitcrew.models

import android.content.SharedPreferences
import dev.pitcrew.core.ModelSlot

/** Remembers which installed model is the default for each [ModelSlot]. */
internal class ModelDefaults(private val prefs: SharedPreferences) {
    /** The id of the default model for [slot], if one has been chosen. */
    fun get(slot: ModelSlot): String? = prefs.getString(key(slot), null)

    /** Makes [id] the default for [slot], as the user's own choice: it stays the default whatever is installed later. */
    fun set(slot: ModelSlot, id: String) {
        prefs.edit().putString(key(slot), id).remove(autoKey(slot)).apply()
    }

    /**
     * Records [id] as the default for [slot] unless the slot already has one. This is an automatic choice, not the
     * user's: [isAuto] is true for it, and the repository prefers the recommended model over it once that is installed.
     */
    fun setIfAbsent(slot: ModelSlot, id: String) {
        if (get(slot) == null) prefs.edit().putString(key(slot), id).putString(autoKey(slot), "1").apply()
    }

    /** Whether the stored default for [slot] was picked automatically. Defaults from before this existed count as chosen. */
    fun isAuto(slot: ModelSlot): Boolean = prefs.getString(autoKey(slot), null) != null

    /** Forgets [id] as the default for [slot]; a different default is left alone. */
    fun clear(slot: ModelSlot, id: String) {
        if (get(slot) == id) prefs.edit().remove(key(slot)).remove(autoKey(slot)).apply()
    }

    /**
     * Forgets every stored default whose model id is not in [knownIds], including defaults for slots that no
     * longer exist. Returns the slots that lost a default, which are only the ones that still exist.
     */
    fun clearUnknown(knownIds: Set<String>): List<ModelSlot> {
        val stale = prefs.all.filter { (key, value) -> key.startsWith(KEY_PREFIX) && value !in knownIds }.keys
        if (stale.isEmpty()) return emptyList()
        prefs.edit().apply { stale.forEach { remove(it); remove(it.replaceFirst(KEY_PREFIX, AUTO_PREFIX)) } }.apply()
        return ModelSlot.entries.filter { key(it) in stale }
    }

    private fun autoKey(slot: ModelSlot) = "$AUTO_PREFIX${slot.name.lowercase()}"

    private fun key(slot: ModelSlot) = "$KEY_PREFIX${slot.name.lowercase()}"

    private companion object {
        const val KEY_PREFIX = "default_"
        const val AUTO_PREFIX = "auto_default_"
    }
}
