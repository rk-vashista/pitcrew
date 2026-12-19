package dev.pitcrew.runtime.sherpa

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn

/**
 * Records 16 kHz mono audio from the microphone as float frames in `[-1, 1]`.
 *
 * The caller must hold the `RECORD_AUDIO` permission and, on Android 14 and newer, must be
 * running a microphone foreground service (or be visible) when recording starts. Without the
 * permission [startRecording] fails with [IllegalStateException] when collected.
 *
 * @param frameMillis length of each emitted frame.
 */
public class MicRecorder(override val frameMillis: Int = DEFAULT_FRAME_MILLIS) : FrameSource {
    // One flag per recording, so a recording that is still winding down cannot be revived by the next one.
    private val current = AtomicReference<AtomicBoolean?>(null)
    private val _level = MutableStateFlow(0f)

    /**
     * Loudness (RMS, `0..1`) of the most recent frame, for a waveform display. Speech is
     * usually well below 0.3, so scale it or use a log curve for display. Resets to 0 when
     * recording ends.
     */
    override val level: StateFlow<Float> = _level.asStateFlow()

    init {
        require(frameMillis in 10..1000) { "frameMillis must be within 10..1000" }
    }

    /**
     * Returns a cold flow that opens the microphone when collected and emits one frame at a
     * time until [stop] is called or the collector is cancelled. Each frame is a new array
     * the collector may keep. Capture runs on [Dispatchers.IO].
     */
    override fun startRecording(): Flow<FloatArray> = flow {
        // A close that arrives before the recording starts must not open the microphone at all.
        currentCoroutineContext().ensureActive()
        val stopRequested = AtomicBoolean(false)
        current.set(stopRequested)
        val record = openRecord()
        try {
            record.startRecording()
            val frameSize = SAMPLE_RATE * frameMillis / 1000
            while (!stopRequested.get()) {
                currentCoroutineContext().ensureActive()
                val frame = FloatArray(frameSize)
                var filled = 0
                while (filled < frameSize && !stopRequested.get()) {
                    val read = record.read(frame, filled, frameSize - filled, AudioRecord.READ_BLOCKING)
                    check(read >= 0) { "AudioRecord.read failed with code $read" }
                    filled += read
                }
                if (filled < frameSize) break // stopped mid-frame: drop the partial frame
                _level.value = AudioLevel.rms(frame)
                emit(frame)
            }
        } finally {
            _level.value = 0f
            current.compareAndSet(stopRequested, null)
            try {
                record.stop()
            } catch (_: IllegalStateException) {
                // Never started, nothing to stop.
            }
            record.release()
        }
    }.flowOn(Dispatchers.IO)

    /** Ends the flow from [startRecording]. Safe to call from any thread, or when idle. */
    override fun stop() {
        current.get()?.set(true)
    }

    @SuppressLint("MissingPermission") // The caller owns the runtime permission prompt.
    private fun openRecord(): AudioRecord {
        val minBytes = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_FLOAT)
        check(minBytes > 0) { "The device does not support 16 kHz float capture" }
        val frameBytes = SAMPLE_RATE * frameMillis / 1000 * Float.SIZE_BYTES
        val record = AudioRecord.Builder()
            .setAudioSource(MediaRecorder.AudioSource.VOICE_RECOGNITION)
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                    .setSampleRate(SAMPLE_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                    .build(),
            )
            .setBufferSizeInBytes(maxOf(minBytes, frameBytes * 4))
            .build()
        if (record.state != AudioRecord.STATE_INITIALIZED) {
            record.release()
            throw IllegalStateException("Microphone unavailable: is RECORD_AUDIO granted and is another app recording?")
        }
        return record
    }

    public companion object {
        /** Sample rate of every frame, in Hz. */
        public const val SAMPLE_RATE: Int = 16_000

        /** Default frame length. */
        public const val DEFAULT_FRAME_MILLIS: Int = 50
    }
}
