package dev.pitcrew.driving.runtime

import android.content.Context
import android.content.Intent
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent

/**
 * A `MediaSession` whose only job is to receive the headset or steering-wheel button and turn it into
 * push-to-talk. It never plays anything, so it needs no media foreground service.
 *
 * Its callbacks run on the main thread. `setCallback` without a handler needs the calling thread to have
 * a looper, which the session's worker thread does not, and it then throws a NullPointerException.
 * The session is released if setting it up fails, so a half-built one never lingers in the system.
 *
 * Unverified on a device: whether Android hands the button to this session while music is playing in
 * another app, and whether it counts as a user action for starting the microphone from the background.
 * The notification's Talk action works regardless.
 */
internal class HeadsetButton(context: Context, private val onTalk: () -> Unit) {
    private val session = MediaSession(context.applicationContext, "PitcrewTalk")

    init {
        try {
            session.setCallback(
                object : MediaSession.Callback() {
                    override fun onMediaButtonEvent(mediaButtonIntent: Intent): Boolean {
                        val event = mediaButtonIntent.getParcelableExtra(Intent.EXTRA_KEY_EVENT, KeyEvent::class.java) ?: return false
                        if (!isTalkKey(event.keyCode)) return false
                        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) onTalk()
                        return true // swallow down, up and repeats
                    }
                },
                Handler(Looper.getMainLooper()),
            )
            session.setPlaybackState(
                PlaybackState.Builder()
                    .setActions(PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE)
                    .setState(PlaybackState.STATE_PAUSED, 0L, 0f)
                    .build(),
            )
            session.isActive = true
        } catch (e: Throwable) {
            runCatching { session.release() }
            throw e
        }
    }

    fun release() {
        session.isActive = false
        session.release()
    }

    /** Stops being the media-button receiver for a moment, so a key sent to the system reaches the music app. */
    fun standDown() {
        session.isActive = false
    }

    fun resume() {
        session.isActive = true
    }

    companion object {
        fun isTalkKey(code: Int) = code == KeyEvent.KEYCODE_HEADSETHOOK || code == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE ||
            code == KeyEvent.KEYCODE_MEDIA_PLAY || code == KeyEvent.KEYCODE_VOICE_ASSIST
    }
}
