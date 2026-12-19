package dev.pitcrew.runtime.sherpa

import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * One microphone for the whole session. A single [MicRecorder] reads the `AudioRecord` and fans each
 * 50 ms frame out to however many collectors are listening: the wake word spotter while idle, an
 * [UtteranceCapture] while the user speaks. Collectors come and go without closing or reopening the
 * microphone, so the first words after the wake word are not lost and no second `AudioRecord` exists.
 *
 * [frames] is hot and has no replay. A collector that falls more than about 5 s behind loses the
 * oldest frames rather than blocking the microphone.
 *
 * The caller needs `RECORD_AUDIO` and a microphone foreground service (or a visible activity) when
 * [open] is called; see [MicRecorder].
 */
public class SharedMic(private val recorder: MicRecorder = MicRecorder()) {
    private val _frames = MutableSharedFlow<FloatArray>(extraBufferCapacity = BUFFERED_FRAMES, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    private val _open = MutableStateFlow(false)
    private val _failure = MutableStateFlow<Throwable?>(null)
    private val pump = AtomicReference<Job?>(null)

    /** 16 kHz mono frames in `[-1, 1]`, 50 ms each, while the microphone is open. */
    public val frames: SharedFlow<FloatArray> = _frames.asSharedFlow()

    /** Loudness of the latest frame, for the waveform. */
    public val level: StateFlow<Float> get() = recorder.level

    /** True while the microphone is recording. */
    public val isOpen: StateFlow<Boolean> = _open.asStateFlow()

    /** Why the microphone stopped on its own, for example a revoked permission, or null. Cleared by [open]. */
    public val failure: StateFlow<Throwable?> = _failure.asStateFlow()

    /** Opens the microphone and starts publishing frames in [scope]. Does nothing if it is already open. */
    public fun open(scope: CoroutineScope) {
        val job = scope.launch {
            _failure.value = null
            _open.value = true
            try {
                recorder.startRecording().collect { _frames.tryEmit(it) }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Throwable) {
                _failure.value = e
            } finally {
                _open.value = false
            }
        }
        if (!pump.compareAndSet(null, job)) job.cancel()
    }

    /** Closes the microphone. Safe to call when it is not open. */
    public fun close() {
        recorder.stop()
        pump.getAndSet(null)?.cancel()
    }

    private companion object {
        const val BUFFERED_FRAMES = 100
    }
}
