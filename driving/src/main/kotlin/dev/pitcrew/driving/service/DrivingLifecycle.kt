package dev.pitcrew.driving.service

import dev.pitcrew.core.log.PitcrewLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Everything that exists only while a driving session runs. [stop] must free all of it. */
internal interface RuntimeHandle {
    /** False once the microphone has failed on its own, so the runtime can no longer hear anything. */
    val healthy: Boolean

    suspend fun start()

    suspend fun stop()
}

/** The Android side of the lifecycle: the service, the permission and the microphone. */
internal interface LifecycleHost {
    fun microphoneGranted(): Boolean

    /** Asks Android for the foreground service. Returns why it was refused, or null when it was accepted. */
    fun requestService(): String?

    fun stopService()

    /**
     * Builds the runtime. It calls [onFailure] when it cannot continue, for example when the microphone
     * dies, and [onDegraded] when it carries on without a feature, for example without the wake word.
     */
    fun createRuntime(
        onFailure: (message: String, recoverable: Boolean) -> Unit,
        onDegraded: (message: String) -> Unit,
    ): RuntimeHandle

    /** Closes the microphone, whoever holds it. Must return at once and be safe to call any number of times. */
    fun releaseMicrophone()

    /** Frees what is left after the runtime and the session: caches and the language model. */
    suspend fun cleanUp()

    /**
     * Loads the language model and reads its fixed prompt into the cache, so the first fuzzy request is as
     * fast as the later ones. Runs in the background once the session is live, may take seconds, and must
     * stop when cancelled. It must never throw; the lifecycle logs it if it does. The default does nothing.
     */
    suspend fun warmUp() {}
}

/** The part of the assistant session that the lifecycle drives. */
internal interface SessionControl {
    suspend fun start()

    suspend fun shutDown()

    fun setDrivingMode(on: Boolean)

    fun reportError(message: String, recoverable: Boolean)

    fun clearError()
}

/**
 * Start, stop and restart of a driving session, with no Android in it.
 *
 * Every change runs under one lock, so two events never interleave, and every stop is bounded: the
 * microphone is released first, a runtime that never finishes stopping is abandoned after
 * [teardownTimeoutMillis], and the lock is always released. That is what keeps one stuck stop from
 * silently disabling every later start.
 *
 * - [active] is true only between a runtime that started and the start of its teardown.
 * - Starting an already healthy session does nothing; starting over a stale one (service gone, microphone
 *   dead, runtime half stopped) tears it down and starts afresh.
 * - Every failure ends as an error on the session, after the teardown, so the stop does not erase it.
 * - The model warm-up runs on [warmScope] once the session is live. A stop cancels it at once, and waits
 *   for it no longer than [teardownTimeoutMillis], before the model is released. A warm-up stuck in native
 *   code is abandoned: [LifecycleHost.cleanUp] frees the model, which makes the native call return.
 *
 * All callbacks may come from any thread. The work runs on [scope], which should be single threaded.
 */
internal class DrivingLifecycle(
    private val scope: CoroutineScope,
    private val host: LifecycleHost,
    private val session: SessionControl,
    private val teardownTimeoutMillis: Long = TEARDOWN_TIMEOUT_MILLIS,
    private val warmScope: CoroutineScope = scope,
    private val startTimeoutMillis: Long = START_TIMEOUT_MILLIS,
) {
    private val lock = Mutex()
    private val _active = MutableStateFlow(false)
    val active: StateFlow<Boolean> = _active.asStateFlow()

    private val _starting = MutableStateFlow(false)

    /**
     * True from the moment a start was accepted until the session is live or the start has failed or was undone, so the
     * screen can say "Starting" at once and ignore a second tap. Every way out clears it, and a start that has not finished
     * after [startTimeoutMillis] is abandoned with an error, so it can never stay set.
     */
    val starting: StateFlow<Boolean> = _starting.asStateFlow()

    @Volatile
    private var startWatchdog: Job? = null

    // Counts accepted starts. A start that was cancelled can finish long after (a model load ignores cancellation), and must
    // not clear the Starting state or the watchdog of the start that replaced it.
    @Volatile
    private var generation = 0

    /** The [generation] of the start that brought up [service]. Guarded by [lock]. */
    private var serviceGeneration = 0

    // Guarded by [lock], except where a plain read is only a hint.
    private var runtime: RuntimeHandle? = null
    @Volatile
    private var service: Any? = null

    @Volatile
    private var startJob: Job? = null

    /** The model warm-up of the current session. Set under [lock]; read without it only to cancel. */
    @Volatile
    private var warmJob: Job? = null

    /** The user asked to start. Safe to call at any time, any number of times. */
    fun startDriving() {
        if (!host.microphoneGranted()) {
            PitcrewLog.w(TAG, "start refused: microphone permission missing")
            session.reportError(StartDecision.MIC_DENIED, recoverable = false)
            return
        }
        val rt = runtime
        if (_active.value && rt != null && rt.healthy && service != null) {
            PitcrewLog.i(TAG, "start ignored: already driving")
            return
        }
        if (_starting.value) {
            PitcrewLog.i(TAG, "start ignored: already starting")
            return
        }
        PitcrewLog.i(TAG, "start requested (active=${_active.value}, runtime=${rt != null})")
        session.clearError()
        generation++
        _starting.value = true
        val refusal = host.requestService()
        if (refusal != null) {
            PitcrewLog.w(TAG, "service start refused: $refusal")
            endStarting()
            session.reportError(refusal, recoverable = true)
        } else {
            armStartWatchdog()
        }
    }

    private fun endStarting(of: Int = generation) {
        if (of != generation) return
        _starting.value = false
        startWatchdog?.cancel()
        startWatchdog = null
    }

    /** A start that never finishes must not leave the control disabled: give up on it and say so. */
    private fun armStartWatchdog() {
        startWatchdog?.cancel()
        startWatchdog = scope.launch {
            delay(startTimeoutMillis)
            if (!_starting.value) return@launch
            PitcrewLog.w(TAG, "the start did not finish within $startTimeoutMillis ms, giving up")
            // The control comes back first, whatever the teardown does. This job is the watchdog, so it must not cancel itself.
            _starting.value = false
            startWatchdog = null
            startJob?.cancel()
            attempt("release the microphone") { host.releaseMicrophone() }
            withTimeoutOrNull(teardownTimeoutMillis) { lock.withLock { tearDown() } }
            session.reportError(START_TIMED_OUT, recoverable = true)
            host.stopService()
        }
    }

    /** The user asked to stop, or something else did. Safe to call when nothing runs. */
    fun stopDriving() {
        PitcrewLog.i(TAG, "stop requested")
        // The microphone first, before anything that can wait: a stop must never leave it recording.
        try {
            host.releaseMicrophone()
        } catch (e: Throwable) {
            PitcrewLog.w(TAG, "could not release the microphone", e)
        }
        endStarting()
        startJob?.cancel()
        warmJob?.cancel()
        scope.launch { lock.withLock { tearDown() } }
        host.stopService()
    }

    /**
     * [token] identifies the service instance that became foreground. Models load and the microphone opens
     * here. Called again for a service that is already running, it keeps a healthy session as it is.
     */
    fun onServiceStarted(token: Any) {
        val started = generation
        val job = scope.launch {
            lock.withLock {
                service = token
                serviceGeneration = started
                val existing = runtime
                if (existing != null && existing.healthy && _active.value) {
                    PitcrewLog.i(TAG, "service started again: session already running")
                    endStarting(started)
                    return@withLock
                }
                if (existing != null) {
                    PitcrewLog.w(TAG, "found a stale runtime, restarting it")
                    tearDown()
                }
                startRuntime(started)
            }
        }
        startJob = job
    }

    /** The service went away, by [stopDriving] or because Android destroyed it. */
    fun onServiceDestroyed(token: Any) {
        scope.launch {
            lock.withLock {
                if (service !== token) {
                    PitcrewLog.i(TAG, "an older service instance ended; the current one keeps running")
                    return@withLock
                }
                service = null
                endStarting(serviceGeneration)
                if (runtime != null || _active.value) {
                    PitcrewLog.i(TAG, "service destroyed, tearing the session down")
                    tearDown()
                }
            }
        }
    }

    /** The service could not become foreground, so nothing will run. */
    fun onServiceRefused(message: String, recoverable: Boolean) {
        scope.launch {
            lock.withLock {
                PitcrewLog.w(TAG, "service could not start: $message")
                endStarting()
                tearDown()
                session.reportError(message, recoverable)
            }
        }
    }

    private suspend fun startRuntime(started: Int) {
        val rt = host.createRuntime(
            onFailure = { message, recoverable -> onRuntimeFailed(message, recoverable) },
            onDegraded = { message ->
                PitcrewLog.w(TAG, "running without a feature: $message")
                session.reportError(message, recoverable = true)
            },
        )
        runtime = rt
        try {
            session.start()
            rt.start()
            session.setDrivingMode(true)
            _active.value = true
            endStarting(started)
            PitcrewLog.i(TAG, "driving session is live")
            startWarmUp()
        } catch (e: CancellationException) {
            endStarting(started)
            tearDown()
            throw e
        } catch (e: Throwable) {
            PitcrewLog.e(TAG, "could not start the driving session", e)
            endStarting(started)
            tearDown()
            session.reportError(START_FAILED, recoverable = true)
            host.stopService()
        }
    }

    private fun startWarmUp() {
        warmJob?.cancel() // a session has one warm-up; an abandoned one must not outlive its successor's start
        warmJob = warmScope.launch {
            try {
                host.warmUp()
                PitcrewLog.i(TAG, "model warm-up finished")
            } catch (e: CancellationException) {
                PitcrewLog.i(TAG, "model warm-up cancelled")
                throw e
            } catch (e: Throwable) {
                PitcrewLog.w(TAG, "model warm-up failed", e)
            }
        }
    }

    private fun onRuntimeFailed(message: String, recoverable: Boolean) {
        scope.launch {
            lock.withLock {
                if (runtime == null) return@withLock
                PitcrewLog.w(TAG, "runtime failed: $message")
                endStarting(serviceGeneration)
                tearDown()
                session.reportError(message, recoverable)
                host.stopService()
            }
        }
    }

    /** Frees everything, in an order that releases the microphone first. Never throws and never hangs. */
    private suspend fun tearDown() = withContext(NonCancellable) {
        val rt = runtime
        runtime = null
        _active.value = false
        attempt("release the microphone") { host.releaseMicrophone() }
        // Tell the warm-up to stop now, without waiting; it is waited for, boundedly, before the model is freed.
        val warm = warmJob
        warmJob = null
        warm?.cancel()
        if (rt != null) bounded("stop the runtime") { rt.stop() }
        attempt("release the microphone") { host.releaseMicrophone() }
        bounded("shut the session down") {
            session.setDrivingMode(false)
            session.shutDown()
        }
        if (warm != null) bounded("stop the model warm-up") { warm.join() }
        bounded("clean up") { host.cleanUp() }
    }

    private inline fun attempt(what: String, block: () -> Unit) {
        try {
            block()
        } catch (e: Throwable) {
            PitcrewLog.w(TAG, "could not $what", e)
        }
    }

    /** Runs [block] but gives up on it after [teardownTimeoutMillis], even if it ignores cancellation. */
    private suspend fun bounded(what: String, block: suspend () -> Unit) {
        val work = scope.async {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                PitcrewLog.w(TAG, "could not $what", e)
            }
        }
        if (withTimeoutOrNull(teardownTimeoutMillis) { work.await() } == null && !work.isCompleted) {
            PitcrewLog.e(TAG, "gave up waiting to $what")
            work.cancel()
        }
    }

    internal companion object {
        const val TAG = PitcrewLog.DRIVING
        const val TEARDOWN_TIMEOUT_MILLIS = 4_000L
        const val START_FAILED = "Driving mode could not start. Try again."
        const val START_TIMED_OUT = "Driving mode is taking too long to start. Try again."

        /** Loading the three models takes seconds; a minute means something is stuck. */
        const val START_TIMEOUT_MILLIS = 60_000L
    }
}
