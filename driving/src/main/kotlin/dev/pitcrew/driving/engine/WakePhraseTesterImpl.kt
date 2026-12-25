package dev.pitcrew.driving.engine

import dev.pitcrew.core.ModelSlot
import dev.pitcrew.core.Transcriber
import dev.pitcrew.core.log.PitcrewLog
import dev.pitcrew.core.wake.WakeMatcher
import dev.pitcrew.core.wake.WakePhraseTester
import dev.pitcrew.core.wake.WakeTestResult
import dev.pitcrew.models.CrewModels
import dev.pitcrew.models.ModelRepository
import dev.pitcrew.runtime.sherpa.AudioNormalizer
import dev.pitcrew.runtime.sherpa.SharedMic
import dev.pitcrew.runtime.sherpa.SherpaTranscriber
import dev.pitcrew.runtime.sherpa.UtteranceCapture
import dev.pitcrew.runtime.sherpa.UtteranceConfig
import dev.pitcrew.runtime.sherpa.WakeDecider
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * "Test it": one capture from the shared microphone (through [lease], so a running session and the test share
 * one `AudioRecord`), judged by the same [WakeDecider] as driving: Moonshine base first, and for a near miss the main
 * listener. It needs no session. Recognizers a session already holds are used; otherwise private ones are loaded for
 * the test and freed after it.
 */
internal class WakePhraseTesterImpl(
    private val models: ModelRepository,
    private val mic: SharedMic,
    private val lease: MicLease,
    private val scope: CoroutineScope,
    private val vadModel: suspend () -> File?,
    private val sharedWakeTranscriber: suspend () -> SherpaTranscriber?,
    private val sharedListener: suspend () -> SherpaTranscriber?,
) : WakePhraseTester {
    private val one = Mutex()

    override suspend fun test(phrase: String, sensitivity: Float): WakeTestResult = one.withLock {
        val dir = models.modelDir(CrewModels.WAKE_DETECTOR) ?: return WakeTestResult.ModelMissing
        val vad = vadModel() ?: return WakeTestResult.Failed("The voice detector is not installed. Download it in Crew.")
        WakeGate.testing = true
        lease.acquire()
        var own: SherpaTranscriber? = null
        var ownListener: SherpaTranscriber? = null
        try {
            val transcriber = sharedWakeTranscriber() ?: SherpaTranscriber().also { own = it; it.load(dir) }
            val config = UtteranceConfig(
                silenceTimeoutSeconds = 0.7f,
                noSpeechTimeoutSeconds = WakePhraseTester.LISTEN_SECONDS.toFloat(),
                maxDurationSeconds = WakePhraseTester.LISTEN_SECONDS.toFloat(),
                paddingSeconds = 0.3f,
            )
            val session = UtteranceCapture(vad, config).startFrom(scope, mic)
            val utterance = try {
                session.await()
            } catch (e: CancellationException) {
                session.cancel()
                throw e
            }
            mic.failure.value?.let { return WakeTestResult.Failed("The microphone is not available.") }
            if (!utterance.speechDetected) return WakeTestResult.NoSpeech
            val listenerId = models.defaultModel(ModelSlot.LISTENER)?.id
            val second: (suspend () -> Transcriber?)? = if (listenerId == null || listenerId == CrewModels.WAKE_DETECTOR) {
                null
            } else {
                // Loaded only for a near miss: Parakeet takes a while and a lot of memory.
                {
                    sharedListener() ?: models.modelDir(listenerId)?.let { listenerDir ->
                        SherpaTranscriber().also { ownListener = it; it.load(listenerDir) }
                    }
                }
            }
            val decision = withContext(Dispatchers.Default) {
                WakeDecider(WakeMatcher(phrase, sensitivity), transcriber, second)
                    .decide(AudioNormalizer.normalize(WakeDecider.judgedPart(utterance.pcm)))
            }
            PitcrewLog.user(TAG) { "wake test heard: \"${decision.heard}\"" }
            WakeTestResult.Heard(decision.heard, matched = decision.match != null, score = decision.match?.score ?: 0f)
        } catch (e: CancellationException) {
            throw e
        } catch (e: SecurityException) {
            WakeTestResult.Failed("Pitcrew needs the microphone. Allow it in settings.")
        } catch (e: Exception) {
            PitcrewLog.w(TAG, "the wake phrase test failed", e)
            WakeTestResult.Failed("The test could not run.")
        } finally {
            own?.release()
            ownListener?.release()
            lease.release()
            WakeGate.testing = false
        }
    }

    private companion object {
        const val TAG = PitcrewLog.SPEECH
    }
}
