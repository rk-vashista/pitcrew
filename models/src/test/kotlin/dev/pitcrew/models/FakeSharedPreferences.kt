package dev.pitcrew.models

import android.content.SharedPreferences

/** An in-memory [SharedPreferences] that supports the string values [ModelDefaults] needs. */
class FakeSharedPreferences : SharedPreferences {
    private val values = mutableMapOf<String, String>()

    override fun getString(key: String, defValue: String?): String? = values[key] ?: defValue

    override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
        override fun putString(key: String, value: String?) = apply { values[key] = value.orEmpty() }
        override fun remove(key: String) = apply { values.remove(key) }
        override fun apply() = Unit
        override fun commit() = true
        override fun putStringSet(key: String, values: MutableSet<String>?) = unsupported()
        override fun putInt(key: String, value: Int) = unsupported()
        override fun putLong(key: String, value: Long) = unsupported()
        override fun putFloat(key: String, value: Float) = unsupported()
        override fun putBoolean(key: String, value: Boolean) = unsupported()
        override fun clear() = unsupported()
    }

    override fun getAll(): MutableMap<String, *> = values.toMutableMap()
    override fun getStringSet(key: String, defValues: MutableSet<String>?) = unsupported()
    override fun getInt(key: String, defValue: Int) = unsupported()
    override fun getLong(key: String, defValue: Long) = unsupported()
    override fun getFloat(key: String, defValue: Float) = unsupported()
    override fun getBoolean(key: String, defValue: Boolean) = unsupported()
    override fun contains(key: String) = key in values
    override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) = unsupported()
    override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) = unsupported()

    private fun unsupported(): Nothing = throw UnsupportedOperationException()
}
