package dev.pitcrew.driving.engine

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.VibratorManager
import dev.pitcrew.driving.session.Cues
import kotlin.math.PI
import kotlin.math.sin

/**
 * Two short tones: rising when Pitcrew starts listening, falling when it stops. They are synthesised
 * once and played on the assistant stream, so music ducks under them like under speech. A short
 * vibration accompanies them only while the screen is on, because a phone in a pocket or a cradle should stay quiet.
 */
internal class ToneCues(context: Context) : Cues {
    private val app = context.applicationContext
    private val power = app.getSystemService(PowerManager::class.java)
    private val vibrator = app.getSystemService(VibratorManager::class.java)?.defaultVibrator
    private var start: AudioTrack? = null
    private var end: AudioTrack? = null

    override fun listeningStarted() {
        play(true)
        haptic(VibrationEffect.EFFECT_CLICK)
    }

    override fun listeningEnded() {
        play(false)
        haptic(VibrationEffect.EFFECT_TICK)
    }

    @Synchronized
    private fun play(rising: Boolean) {
        if (TestHooks.voiceVolume == 0f) return // silent device tests
        val track = (if (rising) start else end) ?: build(if (rising) listOf(660f, 880f) else listOf(660f, 440f)).also {
            if (rising) start = it else end = it
        }
        try {
            track.stop()
            track.reloadStaticData()
            track.play()
        } catch (_: IllegalStateException) {
            // The track was released by the system; build a new one next time.
            if (rising) start = null else end = null
        }
    }

    private fun haptic(effect: Int) {
        if (power?.isInteractive != true) return
        try {
            vibrator?.vibrate(VibrationEffect.createPredefined(effect))
        } catch (_: RuntimeException) {
            // No vibrator or no permission: the tone is enough.
        }
    }

    private fun build(frequencies: List<Float>): AudioTrack {
        val perTone = SAMPLE_RATE * TONE_MILLIS / 1000
        val pcm = ShortArray(perTone * frequencies.size)
        frequencies.forEachIndexed { t, hz ->
            for (i in 0 until perTone) {
                // A short fade at both ends keeps the tone from clicking.
                val envelope = minOf(1f, i / 200f, (perTone - i) / 200f)
                pcm[t * perTone + i] = (sin(2 * PI * hz * i / SAMPLE_RATE) * envelope * Short.MAX_VALUE * VOLUME).toInt().toShort()
            }
        }
        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build(),
            )
            .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(SAMPLE_RATE).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setTransferMode(AudioTrack.MODE_STATIC)
            .setBufferSizeInBytes(pcm.size * 2)
            .build()
        track.write(pcm, 0, pcm.size)
        return track
    }

    @Synchronized
    fun release() {
        start?.release()
        end?.release()
        start = null
        end = null
    }

    private companion object {
        const val SAMPLE_RATE = 16_000
        const val TONE_MILLIS = 70
        const val VOLUME = 0.35f
    }
}
