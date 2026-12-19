package dev.pitcrew.driving.runtime

import android.content.Context
import android.util.Log
import dev.pitcrew.core.ModelSlot
import dev.pitcrew.core.assistant.AssistantState
import dev.pitcrew.core.settings.PitcrewSettings
import dev.pitcrew.driving.engine.AndroidModelLoader
import dev.pitcrew.driving.engine.CarAudioRoute
import dev.pitcrew.driving.engine.MicLease
import dev.pitcrew.driving.engine.ToneCues
import dev.pitcrew.driving.session.DrivingAssistantSession
import dev.pitcrew.models.ModelRepository
import dev.pitcrew.runtime.sherpa.KeywordSettings
import dev.pitcrew.runtime.sherpa.SharedMic
import dev.pitcrew.runtime.sherpa.SherpaKeywordSpotter
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Everything that exists only while a driving session runs: the open microphone, the wake word
 * spotter, the headset button, the car's audio route and the notification text. [stop] releases all of
 * it, so a stopped session leaves nothing recording.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class DrivingRuntime(
    private val context: Context,
    private val scope: CoroutineScope,
    private val audioScope: CoroutineScope,
    private val session: DrivingAssistantSession,
    private val settings: StateFlow<PitcrewSettings>,
    private val models: ModelRepository,
    private val mic: SharedMic,
    private val lease: MicLease,
    private val loader: AndroidModelLoader,
    private val cues: ToneCues,
    private val notifier: (String) -> Unit,
) {
    private val route = CarAudioRoute(context)
    private var headset: HeadsetButton? = null
    private var jobs: List<Job> = emptyList()

    /** The wake word currently being listened for, for diagnostics. */
    @Volatile
    var wakeWordActive: Boolean = false
        private set

    suspend fun start() {
        route.apply(settings.value.carDevices.map { it.address }.toSet())
        lease.acquire()
        headset = try {
            HeadsetButton(context) { session.onTalk() }
        } catch (e: RuntimeException) {
            Log.w(TAG, "headset button unavailable: ${e::class.simpleName}")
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
                    Log.w(TAG, "microphone stopped: ${failure::class.simpleName}")
                    session.reportError(
                        if (failure is SecurityException) "Pitcrew needs the microphone. Allow it in settings." else "The microphone is not available.",
                        recoverable = failure !is SecurityException,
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
    }

    /** Loads the keyword spotter and feeds it microphone frames while the session is idle. Runs until cancelled. */
    private suspend fun listenForWakeWord(sensitivity: Float) {
        val entry = models.defaultModel(ModelSlot.WAKE)
        val dir = entry?.let { models.modelDir(it.id) }
        if (dir == null) {
            Log.i(TAG, "no wake-word model installed; use Talk or the headset button")
            return
        }
        val spotter = try {
            kotlinx.coroutines.withContext(audioScope.coroutineContext) {
                SherpaKeywordSpotter(dir, File(context.cacheDir, "kws/keywords.txt"), KeywordSettings.forSensitivity(sensitivity))
            }
        } catch (e: Exception) {
            Log.w(TAG, "wake word unavailable: ${e::class.simpleName}")
            return
        }
        try {
            wakeWordActive = true
            // Frames are dropped while a turn runs: the voice must not wake itself, and the capture has its own copy.
            kotlinx.coroutines.withContext(audioScope.coroutineContext) {
                var paused = false
                mic.frames.collect { frame ->
                    if (session.acceptsWake) {
                        paused = false
                        if (spotter.accept(frame) != null) {
                            Log.d(TAG, "wake word heard")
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

    suspend fun stop() {
        jobs.forEach { it.cancelAndJoin() }
        jobs = emptyList()
        headset?.release()
        headset = null
        lease.releaseAll()
        route.clear()
        cues.release()
    }

    private companion object {
        const val TAG = "PitcrewDriving"
    }
}
