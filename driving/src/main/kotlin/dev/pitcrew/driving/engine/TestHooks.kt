package dev.pitcrew.driving.engine

/**
 * Seams for device tests and the debug build. Nothing in a release build ever sets them, and they are
 * internal to this module, so no other app can.
 */
internal object TestHooks {
    /**
     * Audio to use as the next utterance instead of the microphone, 16 kHz mono. Consumed once. The debug
     * `WAV` broadcast and the instrumented tests set it.
     */
    @Volatile
    var nextUtterance: FloatArray? = null

    /** Voice volume `0..1`. Device tests set 0 so nothing is audible. */
    @Volatile
    var voiceVolume: Float = 1f

    fun hasUtterance(): Boolean = nextUtterance != null

    fun takeUtterance(): FloatArray? = synchronized(this) { nextUtterance.also { nextUtterance = null } }
}
