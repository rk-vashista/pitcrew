package dev.pitcrew.runtime.sherpa

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlinx.coroutines.delay

/**
 * Plays mono float PCM through an [AudioTrack] in streaming mode, as the data arrives.
 * Writes never block, so [stop] and coroutine cancellation take effect within a few milliseconds.
 */
internal class PcmPlayer(private val sampleRate: Int, attributes: AudioAttributes, volume: Float = 1f) {
    private val track: AudioTrack
    private var framesWritten = 0L

    @Volatile
    private var stopped = false

    /** True once [stop] or [release] was called. */
    val isStopped: Boolean get() = stopped

    init {
        val minBuffer = AudioTrack.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_FLOAT)
        check(minBuffer > 0) { "Audio output at $sampleRate Hz is not supported" }
        track = AudioTrack.Builder()
            .setAudioAttributes(attributes)
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                    .setSampleRate(sampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build(),
            )
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setBufferSizeInBytes(minBuffer * 2)
            .build()
        track.setVolume(volume)
        track.play()
    }

    /** Queues [samples] for playback, suspending while the device buffer is full. */
    suspend fun write(samples: FloatArray) {
        var offset = 0
        while (offset < samples.size && !stopped) {
            val written = track.write(samples, offset, samples.size - offset, AudioTrack.WRITE_NON_BLOCKING)
            check(written >= 0) { "AudioTrack.write failed with code $written" }
            offset += written
            framesWritten += written
            if (written == 0) delay(POLL_MILLIS)
        }
    }

    /** Suspends until everything written has been heard, or [stop] was called. */
    suspend fun awaitFinished() {
        val deadline = System.nanoTime() + (framesWritten * 1_000_000_000L / sampleRate) + GRACE_NANOS
        while (!stopped && track.playbackHeadPosition < framesWritten && System.nanoTime() < deadline) {
            delay(POLL_MILLIS)
        }
    }

    /** Cuts playback immediately and discards queued audio. Safe from any thread. */
    fun stop() {
        stopped = true
        try {
            track.pause()
            track.flush()
        } catch (_: IllegalStateException) {
            // Already released.
        }
    }

    fun release() {
        stopped = true
        track.release()
    }

    private companion object {
        const val POLL_MILLIS = 10L
        const val GRACE_NANOS = 1_000_000_000L
    }
}
