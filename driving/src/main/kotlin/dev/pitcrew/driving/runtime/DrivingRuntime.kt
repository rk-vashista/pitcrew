package dev.pitcrew.driving.runtime

import android.content.Context
import dev.pitcrew.core.ModelSlot
import dev.pitcrew.core.log.PitcrewLog
import dev.pitcrew.core.settings.PitcrewSettings
import dev.pitcrew.driving.engine.AndroidModelLoader
import dev.pitcrew.driving.engine.CarAudioRoute
import dev.pitcrew.driving.engine.MicLease
import dev.pitcrew.driving.engine.ToneCues
import dev.pitcrew.driving.service.RuntimeHandle
import dev.pitcrew.driving.session.DrivingAssistantSession
import dev.pitcrew.models.ModelRepository
import dev.pitcrew.runtime.sherpa.KeywordSettings
import dev.pitcrew.runtime.sherpa.SharedMic
import dev.pitcrew.runtime.sherpa.SherpaKeywordSpotter
import java.io.File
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
 * Everything that exists only while a driving session runs: the open microphone, the wake word
 * spotter, the headset button, the car's audio route and the notification text. [stop] releases all of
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
    private val notifier: (String) -> Unit,
    private val onFailure: (message: String, recoverable: Boolean) -> Unit,
    private val onDegraded: (message: String) -> Unit,
) : RuntimeHandle {
    private val route = CarAudioRoute(context)
    private var headset: HeadsetButton? = null
    private var jobs: List<Job> = emptyList()

    @Volatile
    private var running = false

    override val healthy: Boolean get() = running && mic.failure.value == null

    /** The wake word currently being listened for, for diagnostics. */
    @Volatile
    var wakeWordActive: Boolean = false
        private set

    override suspend fun start() {
        route.apply(settings.value.carDevices.map { it.address }.toSet())
        lease.acquire()
        headset = try {
            HeadsetButton(context) { session.onTalk() }
        } catch (e: Throwable) {
            PitcrewLog.w(TAG, "the headset button is unavailable", e)
            onDegraded("The headset button is not available. Use the Talk button.")
            null
        }
        val started = mutableListOf<Job>()
        started += scope.launch {
            combine(session.state, settings.map { it.wakeWordEnabled }.distinctUntilChanged(), mic.failure) { state, wake, failure ->
                StatusText.of(state, wake, failure != null)
            }.distinctUntilChanged().collect { notifier(it) }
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
            settings.map { it.carDevices.map { d -> d.address }.toSet() }.distinctUntilChanged().drop(1).collect {
                route.clear()
                route.apply(it)
            }
        }
        started += scope.launch {
            settings.map { it.speechRate to it.preferSystemVoice }.distinctUntilChanged().drop(1).collect {
                loader.reloadVoice { status -> session.publishCrew(status) }
            }
        }
        started += scope.launch {
            settings.map { it.wakeWordEnabled to it.wakeWordSensitivity }.distinctUntilChanged().collectLatest { (enabled, sensitivity) ->
                wakeWordActive = false
                if (enabled) listenForWakeWord(sensitivity)
            }
        }
        jobs = started
        running = true
        PitcrewLog.i(TAG, "runtime started, wake word ${if (settings.value.wakeWordEnabled) "on" else "off"}")
    }

    /** Loads the keyword spotter and feeds it microphone frames while the session is idle. Runs until cancelled. */
    private suspend fun listenForWakeWord(sensitivity: Float) {
        val entry = models.defaultModel(ModelSlot.WAKE)
        val dir = entry?.let { models.modelDir(it.id) }
        if (dir == null) {
            PitcrewLog.w(TAG, "no wake-word model installed")
            onDegraded("No wake word model is installed. Use the Talk button or the headset button.")
            return
        }
        val spotter = try {
            // A dispatcher only: keeping the caller's Job is what lets stop() cancel this loop.
            withContext(Dispatchers.Default) {
                SherpaKeywordSpotter(dir, File(context.cacheDir, "kws/keywords.txt"), KeywordSettings.forSensitivity(sensitivity))
            }
        } catch (e: Exception) {
            PitcrewLog.w(TAG, "the wake word could not be loaded", e)
            onDegraded("The wake word is not available. Use the Talk button or the headset button.")
            return
        }
        try {
            wakeWordActive = true
            PitcrewLog.i(TAG, "listening for the wake word")
            // Frames are dropped while a turn runs: the voice must not wake itself, and the capture has its own copy.
            withContext(Dispatchers.Default) {
                var paused = false
                mic.frames.collect { frame ->
                    if (session.acceptsWake) {
                        paused = false
                        if (spotter.accept(frame) != null) {
                            PitcrewLog.i(TAG, "wake word heard")
                            session.onWake()
                        }
                    } else if (!paused) {
                        paused = true
                        spotter.reset() // forget the audio before the pause, so the voice's tail cannot complete a keyword
                    }
                }
            }
        } finally {
            wakeWordActive = false
            spotter.close()
        }
    }

    /**
     * Releases everything, and always finishes: the microphone is closed before anything is waited for, the
     * jobs get a bounded time to end, and each remaining step runs even if an earlier one failed.
     */
    override suspend fun stop() {
        running = false
        lease.releaseAll()
        val ending = jobs
        jobs = emptyList()
        try {
            ending.forEach { it.cancel() }
            if (withTimeoutOrNull(JOIN_TIMEOUT_MILLIS) { ending.joinAll() } == null) {
                PitcrewLog.e(TAG, "runtime jobs did not end in time; continuing the shutdown")
            }
        } finally {
            try {
                headset?.release()
            } catch (e: Throwable) {
                PitcrewLog.w(TAG, "the headset button did not release cleanly", e)
            }
            headset = null
            lease.releaseAll()
            route.clear()
            cues.release()
            PitcrewLog.i(TAG, "runtime stopped")
        }
    }

    private companion object {
        const val TAG = PitcrewLog.DRIVING
        const val JOIN_TIMEOUT_MILLIS = 2_000L
    }
}
