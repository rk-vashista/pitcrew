package dev.pitcrew.driving.runtime

import android.content.Context
import dev.pitcrew.core.ModelSlot
import dev.pitcrew.core.Transcriber
import dev.pitcrew.core.wake.WakeMatcher
import dev.pitcrew.driving.engine.WakeGate
import dev.pitcrew.models.CrewModels
import dev.pitcrew.core.log.PitcrewLog
import dev.pitcrew.core.settings.PitcrewSettings
import dev.pitcrew.core.tools.CallPhase
import dev.pitcrew.core.tools.MediaKeyGate
import dev.pitcrew.driving.engine.AndroidModelLoader
import dev.pitcrew.driving.engine.AudioRecordingDiagnostics
import dev.pitcrew.driving.engine.CallMicProbe
import dev.pitcrew.driving.engine.MicLease
import dev.pitcrew.driving.engine.ToneCues
import dev.pitcrew.driving.service.RuntimeHandle
import dev.pitcrew.driving.session.DrivingAssistantSession
import dev.pitcrew.models.ModelRepository
import dev.pitcrew.runtime.sherpa.SharedMic
import dev.pitcrew.runtime.sherpa.SherpaTranscriber
import dev.pitcrew.runtime.sherpa.WakeListener
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Everything that exists only while a driving session runs: the open microphone, the wake phrase
 * listener, the headset button and the notification text. The car's microphone is not here: it is taken for one capture at a time. [stop] releases all of
 * it, so a stopped session leaves nothing recording.
 *
 * @param onFailure the runtime cannot continue (the microphone died); the lifecycle tears everything down.
 * @param onDegraded the runtime carries on without a feature, such as the wake word or the headset button.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class DrivingRuntime(
    private val context: Context,
    private val scope: CoroutineScope,
    private val session: DrivingAssistantSession,
    private val settings: StateFlow<PitcrewSettings>,
    private val models: ModelRepository,
    private val mic: SharedMic,
    private val lease: MicLease,
    private val loader: AndroidModelLoader,
    private val cues: ToneCues,
    private val notifier: (text: String, callActive: Boolean) -> Unit,
    private val onFailure: (message: String, recoverable: Boolean) -> Unit,
    private val onDegraded: (message: String) -> Unit,
    /** Debug builds: watches what the system makes of the recordings for the length of the session. */
    private val recordings: AudioRecordingDiagnostics? = null,
) : RuntimeHandle {
    private var headset: HeadsetButton? = null
    private val callProbe = CallMicProbe(mic, scope)
    private var jobs: List<Job> = emptyList()

    @Volatile
    private var running = false

    override val healthy: Boolean get() = running && mic.failure.value == null

    /** The wake word currently being listened for, for diagnostics. */
    @Volatile
    var wakeWordActive: Boolean = false
        private set

    override suspend fun start() {
        recordings?.start()
        lease.acquire()
        headset = try {
            HeadsetButton(context) { session.onTalk() }.also { button ->
                MediaKeyGate.owner = object : MediaKeyGate.Owner {
                    override fun standDown() = button.standDown()
                    override fun resume() = button.resume()
                }
            }
        } catch (e: Throwable) {
            PitcrewLog.w(TAG, "the headset button is unavailable", e)
            onDegraded("The headset button is not available. Use the Talk button.")
            null
        }
        val started = mutableListOf<Job>()
        started += scope.launch {
            combine(
                session.state,
                settings.map { if (it.wakeWordEnabled) it.wakePhrase else null }.distinctUntilChanged(),
                mic.failure,
                session.callPhase,
            ) { state, wake, failure, phase ->
                val callActive = phase == CallPhase.OFFHOOK
                StatusText.of(state, wake, failure != null, callActive) to callActive
            }.distinctUntilChanged().collect { (text, callActive) -> notifier(text, callActive) }
        }
        started += scope.launch {
            // A call owns the microphone from the moment it is answered (or placed): let go of it, and take it back at IDLE.
            // The wake listener is paused by the session while a call rings or runs (it stops accepting wakes).
            session.callPhase.collect { phase ->
                if (phase == CallPhase.OFFHOOK) {
                    lease.suspendForCall()
                    // Debug builds only: one short look at whether Android silences a third-party recorder during a call.
                    callProbe.start()
                } else {
                    // The probe holds the microphone open; it must have let go before the lease opens it again.
                    callProbe.stop()
                    lease.resumeAfterCall()
                }
            }
        }
        started += scope.launch {
            mic.failure.collect { failure ->
                if (failure != null) {
                    PitcrewLog.w(TAG, "microphone stopped", failure)
                    onFailure(
                        if (failure is SecurityException) "Pitcrew needs the microphone. Allow it in settings." else "The microphone is not available.",
                        failure !is SecurityException,
                    )
                }
            }
        }
        started += scope.launch {
            settings.map { it.speechRate to it.preferSystemVoice }.distinctUntilChanged().drop(1).collect {
                loader.reloadVoice { status -> session.publishCrew(status) }
            }
        }
        started += scope.launch {
            settings.map { Triple(it.wakeWordEnabled, it.wakePhrase, it.wakeWordSensitivity) }.distinctUntilChanged()
                .collectLatest { (enabled, phrase, sensitivity) ->
                    wakeWordActive = false
                    if (enabled) listenForWakePhrase(phrase, sensitivity)
                }
        }
        jobs = started
        running = true
        PitcrewLog.i(TAG, "runtime started, wake word ${if (settings.value.wakeWordEnabled) "on" else "off"}")
    }

    /**
     * Listens for the wake phrase while the session is idle: a voice-activity detector watches the shared microphone
     * and each short burst is transcribed by Moonshine base and matched against the phrase. Runs until cancelled.
     *
     * Moonshine base is also a listener, so it is not a separate download: if it is the main listener the very same
     * recognizer is used, otherwise a second one is loaded here and freed with the loop.
     */
    private suspend fun listenForWakePhrase(phrase: String, sensitivity: Float) {
        val vad = loader.vadModel
        if (vad == null) {
            PitcrewLog.w(TAG, "no voice detector installed, so no wake phrase")
            onDegraded("The wake phrase needs the voice detector. Download it in Crew, or use the Talk button.")
            return
        }
        val dir = models.modelDir(CrewModels.WAKE_DETECTOR)
        if (dir == null) {
            PitcrewLog.w(TAG, "the wake phrase model is not installed")
            onDegraded("The wake phrase needs Moonshine base. Download it in Crew, or use the Talk button.")
            return
        }
        val listenerId = models.defaultModel(ModelSlot.LISTENER)?.id
        val sharesListener = listenerId == CrewModels.WAKE_DETECTOR
        var own: SherpaTranscriber? = null
        val listener = try {
            // A dispatcher only: keeping the caller's Job is what lets stop() cancel this loop.
            withContext(Dispatchers.Default) {
                val wakeModel: Transcriber = if (sharesListener) {
                    loader.transcriber
                } else {
                    SherpaTranscriber().also { own = it; it.load(dir) }
                }
                WakeListener.create(vad, wakeModel, loader.transcriber, WakeMatcher(phrase, sensitivity))
            }
        } catch (e: Exception) {
            own?.release()
            PitcrewLog.w(TAG, "the wake phrase could not be loaded", e)
            onDegraded("The wake phrase is not available. Use the Talk button or the headset button.")
            return
        }
        try {
            wakeWordActive = true
            PitcrewLog.i(
                TAG,
                "listening for the wake phrase: wake model ${CrewModels.WAKE_DETECTOR} (${if (sharesListener) "shared with the listener" else "own recognizer"}), " +
                    "commands after it are re-transcribed by the main listener $listenerId, sensitivity $sensitivity",
            )
            withContext(Dispatchers.Default) {
                listener.run(
                    frames = mic.frames,
                    accepting = { session.acceptsWake && !WakeGate.testing },
                ) { event ->
                    PitcrewLog.user(TAG) { "wake: heard \"${event.heard}\", command \"${event.command}\"" }
                    if (event.command.isNotEmpty()) session.submitWakeCommand(event.command, event.audio, event.heard) else session.onWake(event.preRollSeconds)
                }
            }
        } finally {
            wakeWordActive = false
            listener.close()
            own?.release()
        }
    }

    /**
     * Releases everything, and always finishes: the microphone is closed before anything is waited for, the
     * jobs get a bounded time to end, and each remaining step runs even if an earlier one failed.
     */
    override suspend fun stop() {
        running = false
        // The probe opens and closes the shared microphone on its own: end it before anything else, or it would close the
        // microphone of the next session when its window runs out.
        try {
            withTimeoutOrNull(JOIN_TIMEOUT_MILLIS) { callProbe.stop() }
        } catch (e: Throwable) {
            PitcrewLog.w(TAG, "the call microphone probe did not stop cleanly", e)
        }
        lease.releaseAll()
        recordings?.stop()
        val ending = jobs
        jobs = emptyList()
        try {
            ending.forEach { it.cancel() }
            if (withTimeoutOrNull(JOIN_TIMEOUT_MILLIS) { ending.joinAll() } == null) {
                PitcrewLog.e(TAG, "runtime jobs did not end in time; continuing the shutdown")
            }
        } finally {
            MediaKeyGate.owner = null
            try {
                headset?.release()
            } catch (e: Throwable) {
                PitcrewLog.w(TAG, "the headset button did not release cleanly", e)
            }
            headset = null
            lease.releaseAll()
            cues.release()
            PitcrewLog.i(TAG, "runtime stopped")
        }
    }

    private companion object {
        const val TAG = PitcrewLog.DRIVING
        const val JOIN_TIMEOUT_MILLIS = 2_000L
    }
}
