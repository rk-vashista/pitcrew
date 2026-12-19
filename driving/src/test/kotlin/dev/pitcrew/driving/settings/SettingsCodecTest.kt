package dev.pitcrew.driving.settings

import dev.pitcrew.core.settings.CarDevice
import dev.pitcrew.core.settings.MessageReadMode
import dev.pitcrew.core.settings.PitcrewSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class SettingsCodecTest {
    private val everyFieldChanged = PitcrewSettings(
        wakeWordEnabled = false,
        wakeWordSensitivity = 0.8f,
        wakePhrase = "OK Crew",
        announceMessages = false,
        readMessageBody = MessageReadMode.SENDER_ONLY,
        followUpSeconds = 12,
        speechRate = 1.3f,
        preferSystemVoice = true,
        useThinker = false,
        carDevices = setOf(CarDevice("AA:BB:CC:DD:EE:FF", "My car"), CarDevice("11:22:33:44:55:66", "Rental | van")),
        promptOnCarConnect = false,
        stopOnCarDisconnect = false,
        onboardingComplete = true,
    )

    @Test
    fun roundTripsEveryField() {
        assertEquals(everyFieldChanged, SettingsCodec.decode(SettingsCodec.encode(everyFieldChanged)))
    }

    @Test
    fun roundTripsDefaults() {
        assertEquals(PitcrewSettings(), SettingsCodec.decode(SettingsCodec.encode(PitcrewSettings())))
    }

    @Test
    fun encodesEveryFieldUnderItsOwnKey() {
        assertEquals(13, SettingsCodec.encode(PitcrewSettings()).size)
    }

    @Test
    fun emptyPreferencesDecodeToDefaults() {
        assertEquals(PitcrewSettings(), SettingsCodec.decode(emptyMap<String, Any>()))
    }

    @Test
    fun wrongTypesFallBackToDefaults() {
        val decoded = SettingsCodec.decode(
            mapOf(
                SettingsCodec.WAKE_ENABLED to "yes",
                SettingsCodec.WAKE_SENSITIVITY to 3,
                SettingsCodec.FOLLOW_UP_SECONDS to "six",
                SettingsCodec.CAR_DEVICES to "AA:BB",
            ),
        )

        assertEquals(PitcrewSettings(), decoded)
    }

    @Test
    fun settingsStoredBeforeTheWakePhraseExistedGetTheDefaultPhrase() {
        val old = SettingsCodec.encode(PitcrewSettings(wakeWordSensitivity = 0.7f, onboardingComplete = true)) - SettingsCodec.WAKE_PHRASE

        val decoded = SettingsCodec.decode(old)

        assertEquals("Hey Pitcrew", decoded.wakePhrase)
        assertEquals(0.7f, decoded.wakeWordSensitivity, 0f)
        assertEquals(true, decoded.onboardingComplete)
    }

    @Test
    fun invalidStoredWakePhrasesFallBackToTheDefault() {
        listOf("Pitcrew", "Hey Pitcrew 2", "one two three four five six", "", "   ").forEach { stored ->
            assertEquals(stored, "Hey Pitcrew", SettingsCodec.decode(mapOf(SettingsCodec.WAKE_PHRASE to stored)).wakePhrase)
        }
        assertEquals("Hey Pitcrew", SettingsCodec.decode(mapOf(SettingsCodec.WAKE_PHRASE to 7)).wakePhrase)
    }

    @Test
    fun aStoredWakePhraseWithExtraSpacesIsTidied() {
        assertEquals("Hey Copilot", SettingsCodec.decode(mapOf(SettingsCodec.WAKE_PHRASE to "  Hey   Copilot ")).wakePhrase)
    }

    @Test
    fun unknownEnumNameFallsBackToDefault() {
        val decoded = SettingsCodec.decode(mapOf(SettingsCodec.READ_MESSAGE_BODY to "SOMETIMES"))

        assertEquals(MessageReadMode.ALWAYS, decoded.readMessageBody)
    }

    @Test
    fun outOfRangeNumbersAreClamped() {
        val decoded = SettingsCodec.decode(
            mapOf(
                SettingsCodec.WAKE_SENSITIVITY to 4f,
                SettingsCodec.SPEECH_RATE to 0.1f,
                SettingsCodec.FOLLOW_UP_SECONDS to 999,
            ),
        )

        assertEquals(1f, decoded.wakeWordSensitivity, 0f)
        assertEquals(0.7f, decoded.speechRate, 0f)
        assertEquals(30, decoded.followUpSeconds)
    }

    @Test
    fun nanFallsBackToDefault() {
        val decoded = SettingsCodec.decode(mapOf(SettingsCodec.SPEECH_RATE to Float.NaN))

        assertEquals(1.0f, decoded.speechRate, 0f)
    }

    @Test
    fun corruptDevicesAreSkipped() {
        val decoded = SettingsCodec.decode(
            mapOf(SettingsCodec.CAR_DEVICES to setOf("AA:BB|Car", "no-separator", "|nameless", 42)),
        )

        assertEquals(setOf(CarDevice("AA:BB", "Car")), decoded.carDevices)
    }

    @Test
    fun deviceNameMayContainTheSeparatorAndBeEmpty() {
        listOf(CarDevice("AA:BB", "a|b|c"), CarDevice("AA:BB", "")).forEach { device ->
            assertEquals(device, SettingsCodec.decodeDevice(SettingsCodec.encodeDevice(device)))
        }
    }

    @Test
    fun deviceWithoutAddressDoesNotDecode() {
        assertNull(SettingsCodec.decodeDevice("|name"))
        assertNull(SettingsCodec.decodeDevice(""))
    }

    @Test
    fun addressContainingTheSeparatorCannotBeEncoded() {
        assertThrows(IllegalArgumentException::class.java) {
            SettingsCodec.encodeDevice(CarDevice("AA|BB", "Car"))
        }
    }
}
