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

    // The four devices saved on the Pixel: three earbuds and the car.
    private val saved = mapOf(
        SettingsCodec.CAR_DEVICES to setOf("B0:72:BF:7A:D8:49|Grand I10 Sportz", "9E:76:4F:15:0E:59|Airdopes 141", "41:96:DF:6D:AA:D6|Airdopes 219"),
    )

    private fun check(vararg carKits: String) = CarKitCheck { device -> device.name in carKits }

    @Test
    fun savedCarDevicesThatAreRealCarKitsGetTheirMicrophoneSwitchedOnOnce() {
        val prefs = FakeSharedPreferences(saved)

        val store = SharedPreferencesSettingsStore(prefs, check("Grand I10 Sportz"))

        assertEquals(
            mapOf("Grand I10 Sportz" to true, "Airdopes 141" to false, "Airdopes 219" to false),
            store.settings.value.carDevices.associate { it.name to it.useMicrophone },
        )
        // Done: a second start does not ask again, so a later "off" by the user sticks.
        val after = SharedPreferencesSettingsStore(prefs) { error("must not be asked again") }
        assertEquals(store.settings.value, after.settings.value)
    }

    @Test
    fun theUsersChoiceAfterTheMigrationIsKept() = runTest {
        val prefs = FakeSharedPreferences(saved)
        val store = SharedPreferencesSettingsStore(prefs, check("Grand I10 Sportz"))

        store.update { s -> s.copy(carDevices = s.carDevices.map { it.copy(useMicrophone = it.name == "Airdopes 219") }.toSet()) }

        val reopened = SharedPreferencesSettingsStore(prefs, check("Grand I10 Sportz"))
        assertEquals(setOf("Airdopes 219"), reopened.settings.value.carDevices.filter { it.useMicrophone }.map { it.name }.toSet())
    }

    @Test
    fun theMigrationWaitsWhileBluetoothCannotBeRead() {
        val prefs = FakeSharedPreferences(saved)

        val store = SharedPreferencesSettingsStore(prefs, CarKitCheck.Undecided)

        assertEquals(false, store.settings.value.carDevices.any { it.useMicrophone })
        assertEquals(false, prefs.contains(SettingsCodec.CAR_DEVICES_MIC))
        // Later Bluetooth is readable: it is decided then.
        val later = SharedPreferencesSettingsStore(prefs, check("Grand I10 Sportz"))
        assertEquals(true, later.settings.value.carDevices.single { it.name == "Grand I10 Sportz" }.useMicrophone)
    }

    @Test
    fun noSavedDevicesMeansNothingToDecideAndNothingIsWritten() {
        val prefs = FakeSharedPreferences()

        SharedPreferencesSettingsStore(prefs, check("x"))

        assertEquals(0, prefs.applyCount)
    }
}
