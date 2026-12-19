package dev.pitcrew.runtime.sherpa

import dev.pitcrew.core.log.PitcrewLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch

/** Where [SharedMic] gets its audio: the real microphone, or a script in a test. */
public interface FrameSource {
    /** Length of each frame in milliseconds. */
    public val frameMillis: Int

    /** Loudness of the latest frame, `0..1`. */
    public val level: StateFlow<Float>

    /** A cold flow that starts recording when collected and ends when [stop] is called or the collector is cancelled. */
    public fun startRecording(): Flow<FloatArray>

    /** Ends the recording in progress. Safe from any thread, and when idle. */
    public fun stop()
}

/**
 * One microphone for the whole session. A single [MicRecorder] reads the `AudioRecord` and fans each
 * 50 ms frame out to however many collectors are listening: the wake word spotter while idle, an
 * [UtteranceCapture] while the user speaks. Collectors come and go without closing or reopening the
 * microphone, so the first words after the wake word are not lost and no second `AudioRecord` exists.
 *
 * [frames] is hot and has no replay. A collector that falls more than about 5 s behind loses the
 * oldest frames rather than blocking the microphone. [framesWithPreRoll] starts with the most recent
 * audio (up to two seconds), which is how a capture that begins after the wake word keeps the first word.
 *
 * [close] always ends the recording, even when it is called straight after [open], before the
 * recorder has started.
 *
 * The caller needs `RECORD_AUDIO` and a microphone foreground service (or a visible activity) when
 * [open] is called; see [MicRecorder].
 */
public class SharedMic(private val source: FrameSource = MicRecorder()) {
    private val _frames = MutableSharedFlow<FloatArray>(extraBufferCapacity = BUFFERED_FRAMES, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    private val _recent = MutableSharedFlow<FloatArray>(replay = PRE_ROLL_FRAMES, extraBufferCapacity = BUFFERED_FRAMES, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    private val _open = MutableStateFlow(false)
    private val _failure = MutableStateFlow<Throwable?>(null)
    private val lock = Any()
    private var pump: Job? = null
    private var total = 0L
    private var silent = 0L
    private var firstLive = -1L

    /** 16 kHz mono frames in `[-1, 1]`, 50 ms each, while the microphone is open. */
    public val frames: SharedFlow<FloatArray> = _frames.asSharedFlow()

    /** Length of each frame in [frames], in milliseconds. */
    public val frameMillis: Int get() = source.frameMillis

    /** Loudness of the latest frame, for the waveform. */
    public val level: StateFlow<Float> get() = source.level

    /** True while the microphone is recording. */
    public val isOpen: StateFlow<Boolean> = _open.asStateFlow()

    /** Why the microphone stopped on its own, for example a revoked permission, or null. Cleared by [open]. */
    public val failure: StateFlow<Throwable?> = _failure.asStateFlow()

    /**
     * The frames from now on, preceded by up to [preRollSeconds] of what was heard just before. The
     * extra audio is whatever the microphone picked up, including the wake word's last syllable and
     * any speech of Pitcrew's own, so ask for it only when nothing else was playing.
     */
    public fun framesWithPreRoll(preRollSeconds: Float): Flow<FloatArray> = flow {
        val wanted = (preRollSeconds * 1000f / source.frameMillis).toInt().coerceIn(0, PRE_ROLL_FRAMES)
        if (wanted == 0) {
            emitAll(_frames)
        } else {
            // The replay cache is delivered, atomically with the subscription, before any live frame.
            emitAll(_recent.drop((_recent.replayCache.size - wanted).coerceAtLeast(0)))
        }
    }

    /** How many frames [framesWithPreRoll] would start with right now, so a caller can tell the old audio from the new. */
    public fun preRollFrameCount(preRollSeconds: Float): Int {
        val wanted = (preRollSeconds * 1000f / source.frameMillis).toInt().coerceIn(0, PRE_ROLL_FRAMES)
        return minOf(wanted, _recent.replayCache.size)
    }

    /** Opens the microphone and starts publishing frames in [scope]. Does nothing if it is already open. */
    public fun open(scope: CoroutineScope) {
        synchronized(lock) {
            if (pump?.isActive == true) return
            _failure.value = null
            total = 0
            silent = 0
            firstLive = -1
            _recent.resetReplayCache()
            lateinit var self: Job
            self = scope.launch(start = CoroutineStart.LAZY) {
                _open.value = true
                try {
                    source.startRecording().collect {
                        total++
                        if (it.all { sample -> sample == 0f }) silent++ else if (firstLive < 0) firstLive = total
                        _frames.tryEmit(it)
                        _recent.tryEmit(it)
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    PitcrewLog.w(PitcrewLog.MIC, "the microphone stopped on its own", e)
                    _failure.value = e
                } finally {
                    reportSilence()
                    synchronized(lock) { if (pump === self || pump == null) _open.value = false }
                }
            }
            pump = self
            self.start()
        }
        PitcrewLog.i(PitcrewLog.MIC, "microphone opened")
    }

    /** Closes the microphone. Safe to call when it is not open. */
    public fun close() {
        val wasOpen = synchronized(lock) {
            source.stop()
            val job = pump
            pump = null
            job?.cancel()
            _recent.resetReplayCache()
            if (job != null) _open.value = false
            job != null
        }
        if (wasOpen) PitcrewLog.i(PitcrewLog.MIC, "microphone closed")
    }

    /**
     * Frames that were exactly zero are not quiet, they are the system muting the recording (a route change, another
     * app holding the microphone). Said once per recording so a clipped first word can be traced to the cause.
     */
    private fun reportSilence() {
        val all = total
        val zero = silent
        if (all == 0L) return
        val message = "$zero of $all microphone frames were digital silence (${zero * 100 / all}%), " +
            "the first live frame came after ${if (firstLive < 0) -1 else (firstLive - 1) * source.frameMillis} ms"
        if (zero * 5 > all) PitcrewLog.w(PitcrewLog.MIC, message) else PitcrewLog.i(PitcrewLog.MIC, message)
    }

    private companion object {
        const val BUFFERED_FRAMES = 100
        const val PRE_ROLL_FRAMES = 40
    }
}
