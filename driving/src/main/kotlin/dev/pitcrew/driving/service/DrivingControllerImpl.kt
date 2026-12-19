package dev.pitcrew.driving.service

import android.Manifest
import android.app.ForegroundServiceStartNotAllowedException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import dev.pitcrew.core.assistant.AssistantSession
import dev.pitcrew.core.assistant.DrivingController
import dev.pitcrew.core.intent.CompositeIntentRouter
import dev.pitcrew.core.intent.RulesIntentRouter
import dev.pitcrew.driving.DrivingDependencies
import dev.pitcrew.driving.engine.AndroidModelLoader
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
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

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
    private val speaker = DelegatingSpeaker()
    private val transcriber = SherpaTranscriber()
    private val loader = AndroidModelLoader(context, deps.models, deps.settings.settings, transcriber, speaker)
    private val thinkers = LlamaThinkerHost(context, deps.models)
    private val cues = ToneCues(context)
    private val notifications = SessionNotifications(context)
    private val lifecycle = Mutex()

    private val rules = RulesIntentRouter()
    private val modelRouter = ModelIntentRouter(thinkers, deps.settings.settings, log = { Log.d(TAG, it) })
    private val sessionImpl = DrivingAssistantSession(
        scope = scope,
        settings = deps.settings.settings,
        tools = deps.tools,
        engines = SessionEngines(
            transcriber = transcriber,
            speaker = speaker,
            router = CompositeIntentRouter(rules, modelRouter),
            fastRouter = rules,
            chatter = ThinkerChatter(thinkers, deps.settings.settings),
            capturer = SharedMicCapturer(mic, lease, vadModel = { loader.vadModel }),
            loader = loader,
            cues = cues,
        ),
        clock = object : SessionClock {
            override fun elapsedMillis(): Long = SystemClock.elapsedRealtime()
            override fun wallMillis(): Long = System.currentTimeMillis()
        },
        log = SessionLog { Log.d(TAG, it) },
        onStopDriving = { stopDriving() },
    )

    private val _active = MutableStateFlow(false)
    private var runtime: DrivingRuntime? = null

    /** Latest notification text, so the service can show it the moment it becomes foreground. */
    @Volatile
    var statusText: String = "Starting"
        private set

    init {
        scope.launch { sessionImpl.refreshCrew() }
    }

    override val session: AssistantSession get() = sessionImpl

    /** The concrete session, for the debug hooks and device tests. */
    internal val sessionForDebug: DrivingAssistantSession get() = sessionImpl

    override val active: StateFlow<Boolean> = _active.asStateFlow()

    override fun startDriving() {
        if (_active.value) return
        val micGranted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        StartDecision.refusal(micGranted, alreadyActive = false)?.let {
            sessionImpl.reportError(it, recoverable = false)
            return
        }
        sessionImpl.clearError()
        try {
            ContextCompat.startForegroundService(context, Intent(context, DrivingService::class.java).setAction(DrivingService.ACTION_START))
        } catch (e: IllegalStateException) {
            // ForegroundServiceStartNotAllowedException: called with the app in the background and no user action behind it.
            Log.w(TAG, "foreground service refused: ${e::class.simpleName}")
            sessionImpl.reportError("Open Pitcrew to start driving mode.", recoverable = true)
        } catch (e: SecurityException) {
            sessionImpl.reportError(StartDecision.MIC_DENIED, recoverable = false)
        }
    }

    override fun stopDriving() {
        scope.launch { shutDown() }
        context.stopService(Intent(context, DrivingService::class.java))
    }

    /** The service is foreground: load everything and go live. */
    fun onServiceStarted() {
        scope.launch {
            lifecycle.withLock {
                if (runtime != null) return@withLock
                val rt = DrivingRuntime(
                    context, scope, audioScope, sessionImpl, deps.settings.settings, deps.models, mic, lease, loader, cues,
                    notifier = { text ->
                        statusText = text
                        notifications.update(text)
                    },
                )
                runtime = rt
                sessionImpl.start()
                rt.start()
                sessionImpl.setDrivingMode(true)
                _active.value = true
                // Load the router's model and read its tool declarations now, in the background, so the
                // first fuzzy request is as fast as the later ones. Failing to do so costs nothing.
                audioScope.launch { modelRouter.warmUp() }
            }
        }
    }

    /** The service was destroyed, by [stopDriving] or by the system. Tear down whatever is left. */
    fun onServiceDestroyed() {
        scope.launch { shutDown() }
    }

    private suspend fun shutDown() {
        lifecycle.withLock {
            val rt = runtime
            runtime = null
            _active.value = false
            sessionImpl.setDrivingMode(false)
            rt?.stop()
            lease.releaseAll()
            sessionImpl.shutDown()
            thinkers.release()
            File(context.cacheDir, "kws").deleteRecursively()
        }
    }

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
