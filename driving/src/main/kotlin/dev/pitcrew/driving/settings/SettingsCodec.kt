package dev.pitcrew.driving.settings

import dev.pitcrew.core.settings.CarDevice
import dev.pitcrew.core.settings.MessageReadMode
import dev.pitcrew.core.settings.PitcrewSettings
import dev.pitcrew.core.wake.WakePhrase

/**
 * Converts [PitcrewSettings] to and from a flat map of preference values. It is plain Kotlin, so the
 * encoding is tested on the JVM without a `SharedPreferences`.
 *
 * Decoding never throws. A missing key, a value of the wrong type, an unknown enum name or a corrupt
 * device entry falls back to the default, and an out-of-range number is clamped into its range.
 */
internal object SettingsCodec {
    const val WAKE_ENABLED = "wake_word_enabled"
    const val WAKE_SENSITIVITY = "wake_word_sensitivity"
    const val WAKE_PHRASE = "wake_phrase"
    const val ANNOUNCE_MESSAGES = "announce_messages"
    const val READ_MESSAGE_BODY = "read_message_body"
    const val FOLLOW_UP_SECONDS = "follow_up_seconds"
    const val SPEECH_RATE = "speech_rate"
    const val PREFER_SYSTEM_VOICE = "prefer_system_voice"
    const val USE_THINKER = "use_thinker"
    const val CAR_DEVICES = "car_devices"
    const val PROMPT_ON_CAR_CONNECT = "prompt_on_car_connect"
    const val STOP_ON_CAR_DISCONNECT = "stop_on_car_disconnect"
    const val ONBOARDING_COMPLETE = "onboarding_complete"
    const val RESERVED_PHRASE_NOTICE_SEEN = "reserved_phrase_notice_seen"

    /**
     * The addresses (upper case) of the saved car devices whose microphone is used. A separate key, not a third field
     * in [CAR_DEVICES]: a device name can contain any character, and an older app reading the new file still sees
     * every device. Its absence means "never decided", which is when a first-run migration fills it in.
     */
    const val CAR_DEVICES_MIC = "car_devices_mic"

    /** Separates address from name in a stored car device. Bluetooth addresses never contain it. */
    private const val DEVICE_SEPARATOR = '|'

    /** Every field of [settings] as a preference value: Boolean, Int, Float, String or Set of String. */
    fun encode(settings: PitcrewSettings): Map<String, Any> = mapOf(
        WAKE_ENABLED to settings.wakeWordEnabled,
        WAKE_SENSITIVITY to settings.wakeWordSensitivity,
        WAKE_PHRASE to settings.wakePhrase,
        ANNOUNCE_MESSAGES to settings.announceMessages,
        READ_MESSAGE_BODY to settings.readMessageBody.name,
        FOLLOW_UP_SECONDS to settings.followUpSeconds,
        SPEECH_RATE to settings.speechRate,
        PREFER_SYSTEM_VOICE to settings.preferSystemVoice,
        USE_THINKER to settings.useThinker,
        CAR_DEVICES to settings.carDevices.mapTo(mutableSetOf(), ::encodeDevice),
        PROMPT_ON_CAR_CONNECT to settings.promptOnCarConnect,
        STOP_ON_CAR_DISCONNECT to settings.stopOnCarDisconnect,
        ONBOARDING_COMPLETE to settings.onboardingComplete,
        RESERVED_PHRASE_NOTICE_SEEN to settings.reservedPhraseNoticeSeen,
        CAR_DEVICES_MIC to settings.carDevices.filter { it.useMicrophone }.mapTo(mutableSetOf()) { it.address.uppercase() },
    )

    /** Builds settings from [values], such as `SharedPreferences.getAll()`. */
    fun decode(values: Map<String, *>): PitcrewSettings {
        val defaults = PitcrewSettings()
        val micAddresses = (values[CAR_DEVICES_MIC] as? Set<*>)?.mapNotNullTo(mutableSetOf()) { (it as? String)?.uppercase() }.orEmpty()
        return PitcrewSettings(
            wakeWordEnabled = values.boolean(WAKE_ENABLED, defaults.wakeWordEnabled),
            wakeWordSensitivity = values.float(
                WAKE_SENSITIVITY, defaults.wakeWordSensitivity, PitcrewSettings.SensitivityRange,
            ),
            // Installs from before the wake phrase existed have no key; a stored phrase that no longer validates is dropped.
            wakePhrase = (values[WAKE_PHRASE] as? String)?.let(WakePhrase::normalize)?.takeIf(WakePhrase::isValid)
                ?: defaults.wakePhrase,
            announceMessages = values.boolean(ANNOUNCE_MESSAGES, defaults.announceMessages),
            readMessageBody = MessageReadMode.entries.firstOrNull { it.name == values[READ_MESSAGE_BODY] }
                ?: defaults.readMessageBody,
            followUpSeconds = (values[FOLLOW_UP_SECONDS] as? Int ?: defaults.followUpSeconds)
                .coerceIn(PitcrewSettings.FollowUpRange),
            speechRate = values.float(SPEECH_RATE, defaults.speechRate, PitcrewSettings.SpeechRateRange),
            preferSystemVoice = values.boolean(PREFER_SYSTEM_VOICE, defaults.preferSystemVoice),
            useThinker = values.boolean(USE_THINKER, defaults.useThinker),
            carDevices = (values[CAR_DEVICES] as? Set<*>)
                ?.mapNotNullTo(mutableSetOf()) { (it as? String)?.let(::decodeDevice)?.let { d -> d.copy(useMicrophone = d.address.uppercase() in micAddresses) } }
                ?: defaults.carDevices,
            promptOnCarConnect = values.boolean(PROMPT_ON_CAR_CONNECT, defaults.promptOnCarConnect),
            stopOnCarDisconnect = values.boolean(STOP_ON_CAR_DISCONNECT, defaults.stopOnCarDisconnect),
            onboardingComplete = values.boolean(ONBOARDING_COMPLETE, defaults.onboardingComplete),
            reservedPhraseNoticeSeen = values.boolean(RESERVED_PHRASE_NOTICE_SEEN, defaults.reservedPhraseNoticeSeen),
        )
    }

    /** Whether [values] has been through the first-run decision about which car devices' microphones are used. */
    fun hasMicDecision(values: Map<String, *>): Boolean = values[CAR_DEVICES_MIC] is Set<*>

    /** `address|name`. The name may contain the separator because decoding splits at the first one. The microphone choice is stored apart, see [CAR_DEVICES_MIC]. */
    fun encodeDevice(device: CarDevice): String {
        require(DEVICE_SEPARATOR !in device.address) { "A device address cannot contain '$DEVICE_SEPARATOR'" }
        return "${device.address}$DEVICE_SEPARATOR${device.name}"
    }

    /** The device stored as [encoded], or null if it has no separator or an empty address. */
    fun decodeDevice(encoded: String): CarDevice? {
        val split = encoded.indexOf(DEVICE_SEPARATOR)
        if (split <= 0) return null
        return CarDevice(address = encoded.substring(0, split), name = encoded.substring(split + 1))
    }

    private fun Map<String, *>.boolean(key: String, default: Boolean): Boolean = this[key] as? Boolean ?: default

    private fun Map<String, *>.float(key: String, default: Float, range: ClosedFloatingPointRange<Float>): Float {
        val value = this[key] as? Float
        return if (value == null || value.isNaN()) default else value.coerceIn(range)
    }
}
