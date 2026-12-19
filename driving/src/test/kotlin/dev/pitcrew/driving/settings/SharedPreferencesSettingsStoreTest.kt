package dev.pitcrew.driving.settings

import dev.pitcrew.core.settings.CarDevice
import dev.pitcrew.core.settings.MessageReadMode
import dev.pitcrew.core.settings.PitcrewSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class SharedPreferencesSettingsStoreTest {
    private val preferences = FakeSharedPreferences()

    @Test
    fun freshStoreHoldsTheDefaults() {
        assertEquals(PitcrewSettings(), SharedPreferencesSettingsStore(preferences).settings.value)
    }

    @Test
    fun updatePublishesAndPersistsEveryChange() = runTest {
        val store = SharedPreferencesSettingsStore(preferences)
        val changed = PitcrewSettings(
            wakeWordEnabled = false,
            readMessageBody = MessageReadMode.ASK_FIRST,
            carDevices = setOf(CarDevice("AA:BB:CC:DD:EE:FF", "My car")),
            onboardingComplete = true,
        )

        store.update { changed }

        assertEquals(changed, store.settings.value)
        assertEquals(changed, SharedPreferencesSettingsStore(preferences).settings.value)
    }

    @Test
    fun transformReceivesTheLatestValue() = runTest {
        val store = SharedPreferencesSettingsStore(preferences)

        store.update { it.copy(followUpSeconds = 10) }
        store.update { it.copy(speechRate = 1.2f) }

        assertEquals(PitcrewSettings(followUpSeconds = 10, speechRate = 1.2f), store.settings.value)
    }

    @Test
    fun unchangedSettingsAreNotWritten() = runTest {
        val store = SharedPreferencesSettingsStore(preferences)

        store.update { it }

        assertEquals(0, preferences.applyCount)
    }

    @Test
    fun invalidTransformLeavesSettingsUntouched() = runTest {
        val store = SharedPreferencesSettingsStore(preferences)
        store.update { it.copy(useThinker = false) }

        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { store.update { it.copy(wakeWordSensitivity = 2f) } }
        }

        assertEquals(PitcrewSettings(useThinker = false), store.settings.value)
        assertEquals(PitcrewSettings(useThinker = false), SharedPreferencesSettingsStore(preferences).settings.value)
    }

    @Test
    fun corruptStoredValuesAreRepairedOnLoad() {
        val store = SharedPreferencesSettingsStore(
            FakeSharedPreferences(mapOf(SettingsCodec.SPEECH_RATE to 9f, SettingsCodec.READ_MESSAGE_BODY to "?")),
        )

        assertEquals(PitcrewSettings(speechRate = 1.5f), store.settings.value)
    }

    @Test
    fun concurrentUpdatesDoNotLoseWrites() = runBlocking {
        val store = SharedPreferencesSettingsStore(preferences)
        val devices = (1..200).map { CarDevice("00:00:00:00:00:%02X".format(it), "car $it") }

        devices.map { device ->
            async(Dispatchers.Default) { store.update { it.copy(carDevices = it.carDevices + device) } }
        }.awaitAll()

        assertEquals(devices.toSet(), store.settings.value.carDevices)
        assertEquals(devices.toSet(), SharedPreferencesSettingsStore(preferences).settings.value.carDevices)
    }
}
