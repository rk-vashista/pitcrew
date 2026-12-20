package dev.pitcrew.core.settings

/**
 * Tells a real car kit from earbuds or a speaker, from what Android reports about a Bluetooth device, so that only a
 * car's microphone is used for commands without the user asking. Pure logic: the caller reads the device class and
 * name from `BluetoothDevice`.
 *
 * A car is recognised by its Bluetooth class (audio/video, minor hands-free or car audio) or, when the class is
 * unknown, by a name that is plainly a car. A name that is plainly earbuds wins over the class, because many earbuds
 * announce themselves as hands-free devices.
 */
public object CarKit {
    /** `BluetoothClass.Device.Major.AUDIO_VIDEO`. */
    public const val MAJOR_AUDIO_VIDEO: Int = 0x0400

    /** `BluetoothClass.Device.AUDIO_VIDEO_HANDSFREE`. */
    public const val MINOR_HANDSFREE: Int = 0x0408

    /** `BluetoothClass.Device.AUDIO_VIDEO_CAR_AUDIO`. */
    public const val MINOR_CAR_AUDIO: Int = 0x0420

    /** The part of a Bluetooth device class that says what kind of audio device it is. */
    private const val MAJOR_MASK: Int = 0x1F00

    /**
     * Whether a device is a car kit.
     *
     * @param deviceClass `BluetoothClass.getDeviceClass()`, or null when it is not known (the device is not paired
     *   any more, or Bluetooth cannot be read).
     * @param name the device's name, or null.
     */
    public fun isCarKit(deviceClass: Int?, name: String?): Boolean {
        val words = words(name)
        if (words.any { it in EARBUD_WORDS } || words.any { w -> EARBUD_PREFIXES.any { w.startsWith(it) } }) return false
        if (deviceClass != null && deviceClass and MAJOR_MASK == MAJOR_AUDIO_VIDEO &&
            (deviceClass == MINOR_HANDSFREE || deviceClass == MINOR_CAR_AUDIO)
        ) {
            return true
        }
        return looksLikeACar(words, name)
    }

    /** Why [isCarKit] said what it said, for the debug log. */
    public fun describe(deviceClass: Int?, name: String?): String {
        val clazz = if (deviceClass == null) "class unknown" else "class 0x%04x".format(deviceClass)
        return "$clazz -> ${if (isCarKit(deviceClass, name)) "car kit" else "not a car kit"}"
    }

    private fun looksLikeACar(words: List<String>, name: String?): Boolean {
        if (words.any { it in CAR_WORDS }) return true
        // "MyCar", "CarKit", "Car-Audio": a word that starts or ends with "car" is not enough on its own ("Carl's speaker").
        val squashed = name?.lowercase()?.filter { it.isLetterOrDigit() }.orEmpty()
        return CAR_COMPOUNDS.any { it in squashed }
    }

    private fun words(name: String?): List<String> =
        name?.lowercase()?.split(Regex("[^a-z0-9]+"))?.filter { it.isNotEmpty() }.orEmpty()

    private val EARBUD_WORDS = setOf(
        "airdopes", "airpods", "buds", "bud", "earbuds", "earbud", "earphones", "earphone", "headphones", "headphone", "headset",
        "pods", "tws", "neckband", "powerbeats", "jabra", "rockerz", "airbuds", "earpods", "speaker", "soundbar", "watch",
    )

    private val EARBUD_PREFIXES = listOf("airdope", "airpod", "earbud", "headphone", "earphone")

    private val CAR_WORDS = setOf(
        "car", "carkit", "vehicle", "carplay", "toyota", "hyundai", "honda", "kia", "ford", "bmw", "audi", "mercedes", "benz",
        "skoda", "volkswagen", "vw", "maruti", "suzuki", "tata", "mahindra", "nissan", "renault", "mazda", "volvo", "jeep", "tesla",
        "lexus", "subaru", "mitsubishi", "peugeot", "citroen", "fiat", "opel", "chevrolet", "dodge", "porsche", "i10", "i20",
        "creta", "baleno", "nexon", "harrier", "innova", "fortuner", "sportz", "verna", "infotainment", "uconnect", "mylink", "entune",
    )

    private val CAR_COMPOUNDS = listOf("carkit", "caraudio", "mycar", "handsfreecar", "bluelink", "bluemedia")
}
