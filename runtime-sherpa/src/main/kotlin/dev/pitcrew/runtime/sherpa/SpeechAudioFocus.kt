package dev.pitcrew.runtime.sherpa

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager

/**
 * Audio focus for a spoken reply: music may keep playing quietly underneath
 * ([AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK]).
 *
 * @param onLost called when another app takes focus for good or for a call, so speech should stop.
 */
internal class SpeechAudioFocus(context: Context, private val onLost: () -> Unit) {
    private val audioManager = context.getSystemService(AudioManager::class.java)
    private var request: AudioFocusRequest? = null

    /**
     * Asks for focus. Returns false if the system refused (for example from the background on
     * Android 15+); the caller may still try to speak, but the output can be silenced.
     */
    @Synchronized
    fun request(): Boolean {
        releaseCurrent()
        val focusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(ATTRIBUTES)
            .setOnAudioFocusChangeListener { change ->
                if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) onLost()
            }
            .build()
        request = focusRequest
        return audioManager.requestAudioFocus(focusRequest) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
    }

    /** Gives focus back so other audio returns to full volume. Safe to call when not held. */
    @Synchronized
    fun abandon() = releaseCurrent()

    private fun releaseCurrent() {
        request?.let(audioManager::abandonAudioFocusRequest)
        request = null
    }

    companion object {
        /** Spoken answers from an assistant. */
        val ATTRIBUTES: AudioAttributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ASSISTANT)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
    }
}
