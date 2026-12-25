package dev.pitcrew.core.settings

import dev.pitcrew.core.wake.WakePhrase

/**
 * Everything the user can change in Settings. The UI edits it through a [SettingsStore] and the driving
 * session reads it from the same store, so both sides stay in step.
 *
 * Construction fails with [IllegalArgumentException] when a value is out of range, so an invalid
 * instance cannot exist. A transform passed to [SettingsStore.update] that produces one therefore
 * fails, and the stored settings stay as they were. The valid ranges are exposed as
 * [SensitivityRange], [SpeechRateRange] and [FollowUpRange] for sliders and steppers.
 *
 * @property wakeWordEnabled listen for the wake phrase during a session.
 * @property wakePhrase what the user says to wake Pitcrew: 2 to 5 words of letters only, see [WakePhrase].
 * "Hey Pitcrew" by default. Matching is tolerant of how the speech model spells it.
 * @property wakeWordSensitivity from 0 to 1. Higher triggers more easily, with more false wakes. It sets
 * the acceptance threshold of the phrase matcher, see `WakeMatcher.thresholdFor`.
 * @property announceMessages read incoming messages aloud during a session.
 * @property readMessageBody how much of an announced message is read.
 * @property followUpSeconds how long Pitcrew keeps listening after it speaks, so a reply needs no wake
 * word. Zero turns the follow-up window off.
 * @property speechRate speaking speed of the voice, from 0.7 to 1.5, where 1 is normal.
 * @property preferSystemVoice speak with the Android text-to-speech engine instead of Piper.
 * @property useThinker allow the optional language model to answer open questions and summarise long messages.
 * @property carDevices Bluetooth devices that count as "the car".
 * @property promptOnCarConnect post the "Start driving mode" notification when a car device connects.
 * @property stopOnCarDisconnect end the session when the last car device disconnects.
 * @property onboardingComplete the user has finished the first-run setup.
 * @property reservedPhraseNoticeSeen the user has dismissed the Drive banner that says the saved wake phrase is
 * another assistant's hotword. The phrase itself is never changed for them.
 */
public data class PitcrewSettings(
    val wakeWordEnabled: Boolean = true,
    val wakeWordSensitivity: Float = 0.5f,
    val wakePhrase: String = WakePhrase.DEFAULT,
    val announceMessages: Boolean = true,
    val readMessageBody: MessageReadMode = MessageReadMode.ALWAYS,
    val followUpSeconds: Int = 6,
    val speechRate: Float = 1.0f,
    val preferSystemVoice: Boolean = false,
    val useThinker: Boolean = true,
    val carDevices: Set<CarDevice> = emptySet(),
    val promptOnCarConnect: Boolean = true,
    val stopOnCarDisconnect: Boolean = true,
    val onboardingComplete: Boolean = false,
    val reservedPhraseNoticeSeen: Boolean = false,
) {
    init {
        require(wakeWordSensitivity in SensitivityRange) {
            "wakeWordSensitivity must be in $SensitivityRange but was $wakeWordSensitivity"
        }
        require(WakePhrase.isValid(wakePhrase)) {
            "wakePhrase must be ${WakePhrase.MIN_WORDS} to ${WakePhrase.MAX_WORDS} words of letters only but was \"$wakePhrase\""
        }
        require(followUpSeconds in FollowUpRange) {
            "followUpSeconds must be in $FollowUpRange but was $followUpSeconds"
        }
        require(speechRate in SpeechRateRange) {
            "speechRate must be in $SpeechRateRange but was $speechRate"
        }
    }

    public companion object {
        /** Valid [wakeWordSensitivity] values. */
        public val SensitivityRange: ClosedFloatingPointRange<Float> = 0f..1f

        /** Valid [speechRate] values. */
        public val SpeechRateRange: ClosedFloatingPointRange<Float> = 0.7f..1.5f

        /** Valid [followUpSeconds] values. */
        public val FollowUpRange: IntRange = 0..30
    }
}

/** How much of an incoming message Pitcrew reads aloud. */
public enum class MessageReadMode {
    /** Read the sender and the whole message. */
    ALWAYS,

    /** Say who it is from and ask "read it?" before reading the body. */
    ASK_FIRST,

    /** Say who it is from and never read the body. */
    SENDER_ONLY,
}

/**
 * A Bluetooth device that counts as "the car".
 *
 * @property address the Bluetooth MAC address, which identifies the device.
 * @property name the name to show in Settings. It can change on the device, so only [address] identifies it.
 * @property useMicrophone capture commands through this device's microphone while it is connected. Off by default,
 * because earbuds and speakers saved as "the car" (to start a session when they connect) have a narrow-band mic and
 * a link that takes a second to open, which clips the first words. On for a real car kit; see [CarKit]. Compare
 * devices by [address], never as a whole: the same device with the setting flipped is the same device.
 */
public data class CarDevice(val address: String, val name: String, val useMicrophone: Boolean = false)
