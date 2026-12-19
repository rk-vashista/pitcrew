package dev.pitcrew.core.tools

/**
 * Lets the media tool keep Pitcrew's own headset-button session from receiving a media key it sends to
 * the system. That session is the media-button receiver while a driving session runs, so a key sent with
 * `AudioManager.dispatchMediaKeyEvent` would otherwise reach Pitcrew itself and start a listen instead of
 * pausing the music.
 */
public object MediaKeyGate {
    /** Whoever owns the headset-button session. */
    public interface Owner {
        /** Stops being the media-button receiver, until [resume]. */
        public fun standDown()

        /** Becomes the media-button receiver again. */
        public fun resume()
    }

    @Volatile
    public var owner: Owner? = null

    /** Runs [block] with the owner stood down, and resumes it afterwards whatever happens. */
    public inline fun <T> withoutOwner(block: () -> T): T {
        val current = owner
        current?.standDown()
        try {
            return block()
        } finally {
            current?.resume()
        }
    }
}
