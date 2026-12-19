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

/**
 * [Capturer] over the shared microphone. The microphone is already open during a session, so a capture
 * starts at once with no `AudioRecord` setup, and the wake word spotter keeps its own frames.
 *
 * While a capture runs it asks [route] for the car's microphone, and gives it back when the capture ends.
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
) : Capturer {
    override fun begin(scope: CoroutineScope, noSpeechTimeoutSeconds: Float?, options: CaptureOptions): CaptureHandle {
        val injected = TestHooks.takeUtterance()
        if (injected != null) return InjectedHandle(injected)

        val config = UtteranceConfig(
            silenceTimeoutSeconds = options.silenceSeconds,
            noSpeechTimeoutSeconds = noSpeechTimeoutSeconds ?: DEFAULT_NO_SPEECH_SECONDS,
        )
        lease.acquire()
        route.engage()
        val released = AtomicBoolean(false)
        fun release() {
            if (released.compareAndSet(false, true)) {
                route.release()
                lease.release()
            }
        }
        val session: UtteranceSession = UtteranceCapture(vadModel(), config).startFrom(scope, mic, startToneSeconds, options.preRollSeconds)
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

    private companion object {
        const val DEFAULT_NO_SPEECH_SECONDS = 6f
    }
}
