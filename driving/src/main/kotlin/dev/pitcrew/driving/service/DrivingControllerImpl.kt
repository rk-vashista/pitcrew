package dev.pitcrew.driving.service

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.os.SystemClock
import androidx.core.content.ContextCompat
import dev.pitcrew.core.ModelSlot
import dev.pitcrew.core.assistant.AssistantSession
import dev.pitcrew.core.wake.WakePhraseTester
import dev.pitcrew.driving.engine.WakePhraseTesterImpl
import dev.pitcrew.models.CrewModels
import dev.pitcrew.core.assistant.DrivingController
import dev.pitcrew.core.assistant.LoadState
import dev.pitcrew.core.intent.CompositeIntentRouter
import dev.pitcrew.core.intent.RulesIntentRouter
import dev.pitcrew.core.log.PitcrewLog
import dev.pitcrew.core.tools.CallPhase
import dev.pitcrew.driving.DrivingDependencies
import dev.pitcrew.driving.announce.ThinkerSummarizer
import dev.pitcrew.driving.engine.AndroidModelLoader
import dev.pitcrew.driving.engine.AudioRecordingDiagnostics
import dev.pitcrew.driving.engine.CarAudioRoute
import dev.pitcrew.driving.engine.DebugUtteranceStore
import dev.pitcrew.driving.engine.DelegatingSpeaker
import dev.pitcrew.driving.engine.MicLease
import dev.pitcrew.driving.engine.SharedMicCapturer
import dev.pitcrew.driving.engine.ToneCues
import dev.pitcrew.driving.router.LlamaThinkerHost
import dev.pitcrew.driving.router.ModelIntentRouter
import dev.pitcrew.driving.router.ThinkerChatter
import dev.pitcrew.driving.runtime.DrivingRuntime
import dev.pitcrew.driving.runtime.SessionNotifications
import dev.pitcrew.driving.session.DrivingAssistantSession
import dev.pitcrew.driving.session.SessionClock
import dev.pitcrew.driving.session.SessionEngines
import dev.pitcrew.driving.session.SessionLog
import dev.pitcrew.runtime.sherpa.SharedMic
import dev.pitcrew.runtime.sherpa.SherpaTranscriber
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Owns the session and its lifecycle. [startDriving] asks Android for the foreground service; the
 * service calls back into [onServiceStarted] once it is foreground, which loads the models and opens
 * the microphone. [stopDriving] undoes all of it: microphone closed, wake word freed, models unloaded.
 *
 * Everything runs on one thread (a single-threaded view of the default dispatcher), which is why the
 * session needs no locks.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class DrivingControllerImpl(
    private val context: Context,
    private val deps: DrivingDependencies,
) : DrivingController {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default.limitedParallelism(1))
    private val audioScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val mic = SharedMic()
    private val lease = MicLease(mic, audioScope)
    // Only the saved devices that opted in to their microphone: earbuds saved as "the car" keep the phone's microphone.
    private val carRoute = CarAudioRoute(context) { deps.settings.settings.value.carDevices.filter { it.useMicrophone }.map { it.address }.toSet() }
    private val speaker = DelegatingSpeaker()
    private val transcriber = SherpaTranscriber()
    private val loader = AndroidModelLoader(context, deps.models, deps.settings.settings, transcriber, speaker)
    private val thinkers = LlamaThinkerHost(context, deps.models)
    private val cues = ToneCues(context)
    private val notifications = SessionNotifications(context)
    private val debugUtterances = DebugUtteranceStore(context, wakePhrase = { deps.settings.settings.value.wakePhrase })
    private val recordingDiagnostics = AudioRecordingDiagnostics(context.getSystemService(AudioManager::class.java))

    private val rules = RulesIntentRouter()
    private val modelRouter = ModelIntentRouter(thinkers, deps.settings.settings, log = { PitcrewLog.d(TAG, it) }, trace = { line -> PitcrewLog.user(PitcrewLog.TURN, line) })
    private val sessionImpl: DrivingAssistantSession = DrivingAssistantSession(
        scope = scope,
        settings = deps.settings.settings,
        tools = deps.tools,
        engines = SessionEngines(
            transcriber = transcriber,
            speaker = speaker,
            router = CompositeIntentRouter(rules, modelRouter),
            fastRouter = rules,
            chatter = ThinkerChatter(thinkers, deps.settings.settings),
            capturer = SharedMicCapturer(mic, lease, vadModel = { loader.vadModel }, route = carRoute, probe = recordingDiagnostics),
            loader = loader,
            cues = cues,
            utterances = debugUtterances,
            summarizer = ThinkerSummarizer(thinkers, deps.settings.settings, audioScope),
        ),
        clock = object : SessionClock {
            override fun elapsedMillis(): Long = SystemClock.elapsedRealtime()
            override fun wallMillis(): Long = System.currentTimeMillis()
        },
        log = SessionLog { PitcrewLog.d(PitcrewLog.SESSION, it) },
        onStopDriving = { stopDriving() },
        isOwnTestMessage = { it.app == context.packageName },
    )

    /** "Test it" for the wake phrase: needs the microphone permission but no session. */
    val wakeTester: WakePhraseTester = WakePhraseTesterImpl(
        models = deps.models,
        mic = mic,
        lease = lease,
        scope = audioScope,
        vadModel = {
            loader.vadModel ?: deps.models.defaultModel(ModelSlot.VAD)?.let { entry ->
                deps.models.modelDir(entry.id)?.let { File(it, "silero_vad.onnx") }?.takeIf { it.isFile }
            }
        },
        // While a session runs with Moonshine base as its listener, that one recognizer serves the test too.
        sharedWakeTranscriber = {
            if (lifecycle.active.value && deps.models.defaultModel(ModelSlot.LISTENER)?.id == CrewModels.WAKE_DETECTOR) transcriber else null
        },
    )

    /** Latest notification text, so the service can show it the moment it becomes foreground. */
    @Volatile
    var statusText: String = "Starting"
        private set

    private val host: LifecycleHost = object : LifecycleHost {
        override fun microphoneGranted(): Boolean =
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

        override fun requestService(): String? = try {
            ContextCompat.startForegroundService(context, Intent(context, DrivingService::class.java).setAction(DrivingService.ACTION_START))
            null
        } catch (e: SecurityException) {
            PitcrewLog.w(TAG, "foreground service refused", e)
            StartDecision.MIC_DENIED
        } catch (e: IllegalStateException) {
            // ForegroundServiceStartNotAllowedException: called with the app in the background and no user action behind it.
            PitcrewLog.w(TAG, "foreground service not allowed", e)
            "Open Pitcrew to start driving mode."
        }

        override fun stopService() {
            context.stopService(Intent(context, DrivingService::class.java))
        }

        override fun createRuntime(onFailure: (String, Boolean) -> Unit, onDegraded: (String) -> Unit): RuntimeHandle = DrivingRuntime(
            context, scope, sessionImpl, deps.settings.settings, deps.models, mic, lease, loader, cues,
            notifier = { text, callActive ->
                statusText = text
                notifications.callActive = callActive
                notifications.update(text)
            },
            onFailure = onFailure,
            onDegraded = onDegraded,
            recordings = recordingDiagnostics,
        )

        override fun releaseMicrophone() {
            lease.releaseAll()
            carRoute.releaseAll() // the capture that held the car microphone may never finish
        }

        override suspend fun warmUp() = modelRouter.warmUp()

        override suspend fun cleanUp() {
            withContext(Dispatchers.Default) {
                thinkers.release()
            }
        }
    }

    private val control: SessionControl = object : SessionControl {
        override suspend fun start() {
            sessionImpl.start()
            // The session never throws for a model that is missing or broken; without a listener nothing can be heard, so say so.
            val crew = sessionImpl.crewStatus.value
            if (crew.listener.state != LoadState.LOADED) {
                PitcrewLog.w(TAG, "the listening model is ${crew.listener.state}")
                sessionImpl.reportError("Pitcrew can't listen: the speech model is not ready. Open Crew to fix it.", recoverable = false)
            } else if (crew.voice.state == LoadState.FAILED) {
                PitcrewLog.w(TAG, "no voice could be loaded")
                sessionImpl.reportError("Pitcrew can't speak: no voice is available. Open Crew to fix it.", recoverable = false)
            }
        }
        override suspend fun shutDown() = sessionImpl.shutDown()
        override fun setDrivingMode(on: Boolean) = sessionImpl.setDrivingMode(on)
        override fun reportError(message: String, recoverable: Boolean) = sessionImpl.reportError(message, recoverable)
        override fun clearError() = sessionImpl.clearError()
    }

    // The warm-up has its own scope: loading the model must not occupy the single session thread.
    private val lifecycle: DrivingLifecycle = DrivingLifecycle(scope, host, control, warmScope = audioScope)

    // Declared before [init]: the collector there writes it from another thread as soon as it is launched.
    private val _callInProgress = MutableStateFlow(false)

    init {
        scope.launch { sessionImpl.callPhase.collect { _callInProgress.value = it == CallPhase.OFFHOOK } }
        scope.launch { sessionImpl.refreshCrew() }
        scope.launch {
            sessionImpl.state.map { it::class.simpleName }.distinctUntilChanged().collect { PitcrewLog.i(PitcrewLog.SESSION, "state -> $it") }
        }
    }

    override val session: AssistantSession get() = sessionImpl

    /** The concrete session, for the debug hooks and device tests. */
    internal val sessionForDebug: DrivingAssistantSession get() = sessionImpl

    /** The utterances kept for the debug hooks. */
    internal val utterancesForDebug: DebugUtteranceStore get() = debugUtterances

    override val active: StateFlow<Boolean> get() = lifecycle.active

    override val starting: StateFlow<Boolean> get() = lifecycle.starting

    override val callInProgress: StateFlow<Boolean> = _callInProgress.asStateFlow()

    override fun endCall() = sessionImpl.endCall()

    override fun startDriving(): Unit = lifecycle.startDriving()

    override fun stopDriving(): Unit = lifecycle.stopDriving()

    /** The service [token] is foreground: load everything and go live. */
    fun onServiceStarted(token: Any) = lifecycle.onServiceStarted(token)

    /** The service [token] was destroyed, by [stopDriving] or by the system. Tear down whatever is left. */
    fun onServiceDestroyed(token: Any) = lifecycle.onServiceDestroyed(token)

    /** The service could not become foreground, so the user should hear why. */
    fun onServiceRefused(message: String, recoverable: Boolean) = lifecycle.onServiceRefused(message, recoverable)

    fun settingsNow() = deps.settings.settings.value

    /** Talk pressed on the notification. */
    fun talk() = sessionImpl.onTalk()

    /** The car connected: offer to start. */
    fun offerStart() = notifications.postStartPrompt()

    fun cancelOffer() = notifications.cancelStartPrompt()

    fun notificationFor(text: String) = notifications.session(text)

    internal companion object {
        const val TAG = "PitcrewDriving"
    }
}
