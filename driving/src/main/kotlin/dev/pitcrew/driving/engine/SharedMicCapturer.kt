package dev.pitcrew.driving.engine

import dev.pitcrew.core.log.PitcrewLog
import dev.pitcrew.driving.session.CaptureHandle
import dev.pitcrew.driving.session.CaptureOptions
import dev.pitcrew.driving.session.Captured
import dev.pitcrew.driving.session.Capturer
import dev.pitcrew.runtime.sherpa.AudioNormalizer
import dev.pitcrew.runtime.sherpa.SharedMic
import dev.pitcrew.runtime.sherpa.UtteranceCapture
import dev.pitcrew.runtime.sherpa.UtteranceConfig
import dev.pitcrew.runtime.sherpa.UtteranceSession
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * [Capturer] over the shared microphone. The microphone is already open during a session, so a capture
 * starts at once with no `AudioRecord` setup, and the wake word spotter keeps its own frames.
 *
 * When a saved car device has opted in to its microphone, [prepare] selects it and waits until live audio really arrives
 * over it (the Bluetooth link takes a moment to open, and until then Android records exact zeros) before the capture
 * starts; if that takes longer than [routeTimeoutMillis] the phone's microphone is used and the fallback is logged. The
 * route is given back when the capture ends.
 *
 * @param vadModel the Silero model, or null to end captures only on release or timeout.
 * @param startToneSeconds the voice detector is deaf for this long after the capture starts, so the tone
 *   that says "listening" is not heard as speech. The audio is kept, so a first word spoken over the
 *   tone is not clipped.
 */
internal class SharedMicCapturer(
    private val mic: SharedMic,
    private val lease: MicLease,
    private val vadModel: () -> File?,
    private val startToneSeconds: Float = 0.2f,
    private val route: CommunicationRoute = CommunicationRoute.None,
    private val routeTimeoutMillis: Long = ROUTE_TIMEOUT_MILLIS,
    /** Debug builds: what Android says about the recording when a capture begins and ends (silenced or not, source, device). */
    private val probe: RecordingProbe = RecordingProbe.None,
) : Capturer {
    /** [prepare] selected the car's microphone and found it live; the next [begin] owns the hold. */
    private val routeHeld = AtomicBoolean(false)

    override suspend fun prepare(allowCarMic: Boolean) {
        giveBackRoute()
        if (!allowCarMic || TestHooks.hasUtterance() || !route.wanted()) return
        val started = System.nanoTime()
        fun elapsed() = (System.nanoTime() - started) / 1_000_000
        // The microphone must be open to see whether live audio arrives; outside a session this is the only thing holding it.
        lease.acquire()
        try {
            if (!route.engage(routeTimeoutMillis)) {
                PitcrewLog.w(PitcrewLog.MIC, "the car microphone could not be selected after ${elapsed()} ms, using the phone's microphone")
                return
            }
            val live = withTimeoutOrNull((routeTimeoutMillis - elapsed()).coerceAtLeast(MIN_LIVE_WAIT_MILLIS)) {
                mic.frames.first { frame -> frame.any { it != 0f } }
            } != null
            if (live) {
                routeHeld.set(true)
                PitcrewLog.i(PitcrewLog.MIC, "car microphone is live after ${elapsed()} ms")
            } else {
                route.release()
                PitcrewLog.w(PitcrewLog.MIC, "the car microphone gave only silence for ${elapsed()} ms, falling back to the phone's microphone")
            }
        } finally {
            lease.release()
        }
    }

    override fun cancelPrepared() = giveBackRoute()

    private fun giveBackRoute() {
        if (routeHeld.compareAndSet(true, false)) route.release()
    }

    override fun begin(scope: CoroutineScope, noSpeechTimeoutSeconds: Float?, options: CaptureOptions): CaptureHandle {
        val injected = TestHooks.takeUtterance()
        if (injected != null) {
            giveBackRoute()
            return InjectedHandle(injected)
        }

        val config = UtteranceConfig(
            silenceTimeoutSeconds = options.silenceSeconds,
            noSpeechTimeoutSeconds = noSpeechTimeoutSeconds ?: DEFAULT_NO_SPEECH_SECONDS,
        )
        lease.acquire()
        val ownsRoute = routeHeld.getAndSet(false)
        val released = AtomicBoolean(false)
        fun release() {
            if (released.compareAndSet(false, true)) {
                if (ownsRoute) route.release()
                lease.release()
            }
        }
        // Audio from before the route changed came from the phone, or is silence: it cannot be the start of the command.
        val preRoll = if (ownsRoute) 0f else options.preRollSeconds
        val session: UtteranceSession = UtteranceCapture(vadModel(), config).startFrom(scope, mic, startToneSeconds, preRoll)
        probe.snapshot("capture begins (car microphone ${if (ownsRoute) "selected" else "not selected"})")
        // A microphone that never opens, or stops, would leave the capture waiting for frames forever.
        val watcher = scope.launch {
            mic.failure.filterNotNull().first()
            session.finish()
        }
        return object : CaptureHandle {
            override val level: StateFlow<Float> = session.level
            override fun finish() = session.finish()
            override fun cancel() {
                watcher.cancel()
                session.cancel()
                release()
            }

            override suspend fun await(): Captured {
                try {
                    val utterance = session.await()
                    // Surface the failure as an error state instead of an empty, silent turn.
                    mic.failure.value?.let { throw it }
                    PitcrewLog.i(
                        PitcrewLog.SESSION,
                        "capture ended: ${utterance.endReason} after ${"%.1f".format(utterance.durationSeconds)} s, speech=${utterance.speechDetected}",
                    )
                    // A quiet phone on a dashboard: bring the speech up to a level the model handles well.
                    return Captured(if (utterance.speechDetected) AudioNormalizer.normalize(utterance.pcm) else utterance.pcm, utterance.speechDetected)
                } finally {
                    probe.snapshot("capture ends")
                    watcher.cancel()
                    release()
                }
            }
        }
    }

    /** Audio supplied by a test or the debug broadcast, played back as if it had just been spoken. */
    private class InjectedHandle(private val pcm: FloatArray) : CaptureHandle {
        override val level: StateFlow<Float> = MutableStateFlow(0f)
        override fun finish() = Unit
        override fun cancel() = Unit
        override suspend fun await(): Captured = Captured(pcm, speech = pcm.isNotEmpty())
    }

    internal companion object {
        const val DEFAULT_NO_SPEECH_SECONDS = 6f

        /** How long the car's microphone gets to become live before the phone's microphone is used instead. */
        const val ROUTE_TIMEOUT_MILLIS = 1_500L
        private const val MIN_LIVE_WAIT_MILLIS = 200L
    }
}
