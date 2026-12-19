package dev.pitcrew.driving.engine

import dev.pitcrew.core.Speaker
import java.io.File
import java.util.concurrent.atomic.AtomicReference

/**
 * The session's one [Speaker], whose engine can be swapped (a Piper voice, or the phone's own voice
 * when none is installed or the user prefers it) without the session noticing.
 */
internal class DelegatingSpeaker : Speaker {
    private val current = AtomicReference<Speaker?>(null)

    val isLoaded: Boolean get() = current.get() != null

    override suspend fun load(modelDir: File) = throw UnsupportedOperationException("Use install()")

    /** Makes [speaker] the voice and releases the previous one. */
    fun install(speaker: Speaker) {
        current.getAndSet(speaker)?.release()
    }

    override suspend fun speak(text: String) {
        val speaker = checkNotNull(current.get()) { "No voice is loaded" }
        speaker.speak(text)
    }

    override fun stop() {
        current.get()?.stop()
    }

    override fun release() {
        current.getAndSet(null)?.release()
    }
}
