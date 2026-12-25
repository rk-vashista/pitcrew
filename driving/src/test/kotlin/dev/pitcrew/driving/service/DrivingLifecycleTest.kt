package dev.pitcrew.driving.service

import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The start and stop rules, on virtual time with every Android part faked. */
class DrivingLifecycleTest {
    /** Everything the lifecycle did, in order, so a test can assert the order of teardown and error. */
    private val events: MutableList<String> = Collections.synchronizedList(mutableListOf())

    private inner class FakeRuntime(val id: Int) : RuntimeHandle {
        override var healthy = true
        var started = false
        var stopped = false
        var startBehavior: suspend () -> Unit = {}
        var stopBehavior: suspend () -> Unit = {}

        override suspend fun start() {
            events += "runtime$id.start"
            startBehavior()
            started = true
        }

        override suspend fun stop() {
            events += "runtime$id.stop"
            stopBehavior()
            stopped = true
        }
    }

    private inner class FakeHost : LifecycleHost {
        var granted = true
        var refusal: String? = null
        var serviceRequests = 0
        var serviceStops = 0
        var micReleases = 0
        var cleanUps = 0
        val runtimes = mutableListOf<FakeRuntime>()
        var onFailure: (String, Boolean) -> Unit = { _, _ -> }
        var onDegraded: (String) -> Unit = {}
        var configure: (FakeRuntime) -> Unit = {}
        var warmUps = 0
        var warmBehavior: suspend () -> Unit = {}

        override fun microphoneGranted() = granted

        override fun requestService(): String? {
            serviceRequests++
            events += "service.request"
            return refusal
        }

        override fun stopService() {
            serviceStops++
            events += "service.stop"
        }

        override fun createRuntime(onFailure: (String, Boolean) -> Unit, onDegraded: (String) -> Unit): RuntimeHandle {
            this.onFailure = onFailure
            this.onDegraded = onDegraded
            return FakeRuntime(runtimes.size + 1).also {
                configure(it)
                runtimes += it
            }
        }

        override fun releaseMicrophone() {
            micReleases++
            events += "mic.release"
        }

        override suspend fun cleanUp() {
            cleanUps++
            events += "cleanup"
            thinkerReleased() // the thinker is freed here, as the real host does
        }

        var thinkerReleased: () -> Unit = {}

        override suspend fun warmUp() {
            warmUps++
            events += "warmup.start"
            try {
                warmBehavior()
                events += "warmup.done"
            } catch (e: kotlinx.coroutines.CancellationException) {
                events += "warmup.cancelled"
                throw e
            } catch (e: Throwable) {
                events += "warmup.failed"
                throw e
            }
        }
    }

    private inner class FakeSession : SessionControl {
        var startBehavior: suspend () -> Unit = {}
        var shutDownBehavior: suspend () -> Unit = {}
        var live = false
        val errors = mutableListOf<Pair<String, Boolean>>()
        var clears = 0

        override suspend fun start() {
            events += "session.start"
            startBehavior()
        }

        override suspend fun shutDown() {
            events += "session.shutDown"
            shutDownBehavior()
        }

        override fun setDrivingMode(on: Boolean) {
            live = on
            events += "session.driving=$on"
        }

        override fun reportError(message: String, recoverable: Boolean) {
            errors += message to recoverable
            events += "session.error"
        }

        override fun clearError() {
            clears++
        }
    }

    private class Rig(val scope: TestScope, val host: FakeHost, val session: FakeSession, val lifecycle: DrivingLifecycle)

    private fun TestScope.rig(warmScope: CoroutineScope? = null): Rig {
        val host = FakeHost()
        val session = FakeSession()
        // Not backgroundScope: advanceUntilIdle does not run those tasks. A plain scope on the test scheduler is
        // not awaited by runTest either, which a deliberately stuck stop needs.
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler))
        return Rig(
            this, host, session,
            DrivingLifecycle(scope, host, session, teardownTimeoutMillis = 4_000, warmScope = warmScope ?: scope),
        )
    }

    /** What the real service does for a start: Android calls onStartCommand. */
    private suspend fun Rig.startFully(token: Any) {
        lifecycle.startDriving()
        lifecycle.onServiceStarted(token)
        scope.advanceUntilIdle()
    }

    @Test
    fun startGoesLiveOnceTheServiceIsForeground() = runTest {
        val r = rig()
        val service = Any()

        r.lifecycle.startDriving()
        assertEquals("the service is requested at once", 1, r.host.serviceRequests)
        assertFalse("but nothing is live until it runs", r.lifecycle.active.value)

        r.lifecycle.onServiceStarted(service)
        advanceUntilIdle()

        assertTrue(r.lifecycle.active.value)
        assertTrue(r.host.runtimes.single().started)
        assertTrue(r.session.live)
        assertTrue(r.session.errors.isEmpty())
    }

    @Test
    fun stopReleasesTheMicrophoneFirstAndFreesEverything() = runTest {
        val r = rig()
        r.startFully(Any())
        events.clear()

        r.lifecycle.stopDriving()
        advanceUntilIdle()

        assertFalse(r.lifecycle.active.value)
        assertTrue(r.host.runtimes.single().stopped)
        assertEquals("mic.release", events.first())
        assertTrue("service.stop" in events)
        assertTrue(events.indexOf("mic.release") < events.indexOf("runtime1.stop"))
        assertTrue(events.indexOf("runtime1.stop") < events.indexOf("session.shutDown"))
        assertEquals(1, r.host.cleanUps)
    }

    @Test
    fun stopWhenNothingRunsIsHarmless() = runTest {
        val r = rig()

        r.lifecycle.stopDriving()
        r.lifecycle.stopDriving()
        advanceUntilIdle()

        assertFalse(r.lifecycle.active.value)
        assertTrue(r.host.runtimes.isEmpty())
    }

    @Test
    fun restartAfterStopBuildsAFreshRuntime() = runTest {
        val r = rig()
        val first = Any()
        r.startFully(first)
        r.lifecycle.stopDriving()
        r.lifecycle.onServiceDestroyed(first)
        advanceUntilIdle()
        assertFalse(r.lifecycle.active.value)

        val second = Any()
        r.startFully(second)

        assertTrue(r.lifecycle.active.value)
        assertEquals(2, r.host.runtimes.size)
        assertTrue(r.host.runtimes[0].stopped)
        assertTrue(r.host.runtimes[1].started)
        assertFalse(r.host.runtimes[1].stopped)
    }

    @Test
    fun manyStartStopCyclesAllWorkAndAlwaysReleaseTheMicrophone() = runTest {
        val r = rig()
        repeat(6) { cycle ->
            val service = Any()
            r.startFully(service)
            assertTrue("cycle $cycle should be live", r.lifecycle.active.value)
            val micBefore = r.host.micReleases
            r.lifecycle.stopDriving()
            r.lifecycle.onServiceDestroyed(service)
            advanceUntilIdle()
            assertFalse("cycle $cycle should be stopped", r.lifecycle.active.value)
            assertTrue("cycle $cycle must release the microphone", r.host.micReleases > micBefore)
        }
        assertEquals(6, r.host.runtimes.size)
        assertTrue(r.host.runtimes.all { it.started && it.stopped })
        assertTrue(r.session.errors.isEmpty())
    }

    @Test
    fun startingAnAlreadyRunningSessionChangesNothing() = runTest {
        val r = rig()
        val service = Any()
        r.startFully(service)

        r.lifecycle.startDriving()
        r.lifecycle.onServiceStarted(service)
        advanceUntilIdle()

        assertEquals("no second service request", 1, r.host.serviceRequests)
        assertEquals("no second runtime", 1, r.host.runtimes.size)
        assertFalse(r.host.runtimes.single().stopped)
        assertTrue(r.lifecycle.active.value)
    }

    @Test
    fun startOverAStaleRuntimeTearsItDownAndRestarts() = runTest {
        val r = rig()
        val service = Any()
        r.startFully(service)
        r.host.runtimes.single().healthy = false // the microphone died under it, nobody noticed

        r.lifecycle.startDriving()
        assertEquals("a stale session does not count as running", 2, r.host.serviceRequests)
        r.lifecycle.onServiceStarted(service)
        advanceUntilIdle()

        assertEquals(2, r.host.runtimes.size)
        assertTrue("the stale runtime was stopped", r.host.runtimes[0].stopped)
        assertTrue(r.host.runtimes[1].started)
        assertTrue(r.lifecycle.active.value)
    }

    @Test
    fun startWhileTheServiceIsGoneButTheRuntimeLingersRestarts() = runTest {
        val r = rig()
        val first = Any()
        r.startFully(first)
        // The service was destroyed without the lifecycle hearing about it in time.
        r.lifecycle.onServiceDestroyed(Any())
        advanceUntilIdle()
        assertTrue("an unrelated service ending changes nothing", r.lifecycle.active.value)

        r.host.runtimes.single().healthy = false
        r.startFully(Any())

        assertEquals(2, r.host.runtimes.size)
        assertTrue(r.lifecycle.active.value)
    }

    @Test
    fun anOlderServiceEndingDoesNotKillTheNewSession() = runTest {
        val r = rig()
        val old = Any()
        val new = Any()
        r.startFully(old)
        r.lifecycle.stopDriving()
        advanceUntilIdle()
        r.startFully(new)

        r.lifecycle.onServiceDestroyed(old) // arrives late

        advanceUntilIdle()
        assertTrue(r.lifecycle.active.value)
        assertFalse(r.host.runtimes[1].stopped)
    }

    @Test
    fun errorOnStartShowsAnErrorAfterTheTeardownAndFreesTheMicrophone() = runTest {
        val r = rig()
        r.host.configure = { it.startBehavior = { throw IllegalStateException("no microphone") } }

        r.startFully(Any())

        assertFalse(r.lifecycle.active.value)
        assertEquals(1, r.session.errors.size)
        assertEquals(DrivingLifecycle.START_FAILED to true, r.session.errors.single())
        assertTrue("the service is stopped so it does not linger", r.host.serviceStops > 0)
        assertTrue(r.host.micReleases > 0)
        assertTrue(r.host.runtimes.single().stopped)
        // The shut-down resets the session to Idle, so the error must come after it or it would be erased.
        assertTrue(events.indexOf("session.shutDown") < events.indexOf("session.error"))
    }

    @Test
    fun aFailedStartDoesNotPreventTheNextOne() = runTest {
        val r = rig()
        r.host.configure = { if (it.id == 1) it.startBehavior = { error("boom") } }
        val first = Any()
        r.startFully(first)
        r.lifecycle.onServiceDestroyed(first)
        advanceUntilIdle()
        assertFalse(r.lifecycle.active.value)

        r.startFully(Any())

        assertTrue(r.lifecycle.active.value)
        assertEquals(2, r.host.runtimes.size)
    }

    @Test
    fun aSessionThatFailsToLoadIsAnErrorToo() = runTest {
        val r = rig()
        r.session.startBehavior = { throw IllegalStateException("model") }

        r.startFully(Any())

        assertFalse(r.lifecycle.active.value)
        assertEquals(1, r.session.errors.size)
        assertTrue(r.host.runtimes.single().stopped)
    }

    @Test
    fun withoutTheMicrophonePermissionNothingStartsAndTheUserIsTold() = runTest {
        val r = rig()
        r.host.granted = false

        r.lifecycle.startDriving()
        advanceUntilIdle()

        assertEquals(0, r.host.serviceRequests)
        assertEquals(StartDecision.MIC_DENIED to false, r.session.errors.single())
    }

    @Test
    fun aRefusedServiceStartIsShown() = runTest {
        val r = rig()
        r.host.refusal = "Open Pitcrew to start driving mode."

        r.lifecycle.startDriving()

        assertEquals("Open Pitcrew to start driving mode." to true, r.session.errors.single())
        assertFalse(r.lifecycle.active.value)
    }

    @Test
    fun aServiceThatCouldNotBecomeForegroundIsShown() = runTest {
        val r = rig()

        r.lifecycle.onServiceRefused("Pitcrew needs the microphone. Allow it in settings.", recoverable = false)
        advanceUntilIdle()

        assertEquals("Pitcrew needs the microphone. Allow it in settings." to false, r.session.errors.single())
        assertFalse(r.lifecycle.active.value)
    }

    @Test
    fun aStopThatNeverReturnsStillFreesTheMicrophoneAndTheNextStartWorks() = runTest {
        val r = rig()
        r.host.configure = { rt ->
            // The failure seen on a device: the runtime's stop waits on something that never ends, and ignores cancellation.
            if (rt.id == 1) rt.stopBehavior = { withContext(NonCancellable) { awaitCancellation() } }
        }
        val first = Any()
        r.startFully(first)
        r.host.micReleases = 0

        r.lifecycle.stopDriving()
        advanceTimeBy(1_000)
        assertTrue("the microphone is released before waiting for anything", r.host.micReleases >= 1)
        advanceUntilIdle()

        assertFalse(r.lifecycle.active.value)
        assertTrue("the session was still shut down", "session.shutDown" in events)
        assertEquals("cleanup ran", 1, r.host.cleanUps)

        r.lifecycle.onServiceDestroyed(first)
        r.startFully(Any())

        assertTrue("a later start is not blocked by the stuck stop", r.lifecycle.active.value)
        assertEquals(2, r.host.runtimes.size)
        assertTrue(r.host.runtimes[1].started)
    }

    @Test
    fun aSessionShutDownThatNeverReturnsDoesNotBlockLaterStarts() = runTest {
        val r = rig()
        val first = Any()
        r.startFully(first)
        r.session.shutDownBehavior = { withContext(NonCancellable) { awaitCancellation() } }

        r.lifecycle.stopDriving()
        advanceUntilIdle()
        assertFalse(r.lifecycle.active.value)
        r.session.shutDownBehavior = {}

        r.lifecycle.onServiceDestroyed(first)
        r.startFully(Any())

        assertTrue(r.lifecycle.active.value)
    }

    @Test
    fun stopDuringALoadCancelsTheStart() = runTest {
        val r = rig()
        val gate = CompletableDeferred<Unit>()
        r.session.startBehavior = { gate.await() } // models are still loading
        val service = Any()
        r.lifecycle.startDriving()
        r.lifecycle.onServiceStarted(service)
        advanceUntilIdle()
        assertFalse(r.lifecycle.active.value)

        r.lifecycle.stopDriving()
        advanceUntilIdle()

        assertFalse(r.lifecycle.active.value)
        assertTrue("the half-started runtime was torn down", r.host.runtimes.single().stopped)
        assertTrue(r.host.micReleases > 0)
        assertFalse("it never went live", r.session.live)
    }

    @Test
    fun aMicrophoneFailureTearsDownAndShowsTheError() = runTest {
        val r = rig()
        r.startFully(Any())

        r.host.onFailure("The microphone is not available.", true)
        advanceUntilIdle()

        assertFalse(r.lifecycle.active.value)
        assertEquals("The microphone is not available." to true, r.session.errors.single())
        assertTrue(r.host.runtimes.single().stopped)
        assertTrue(r.host.serviceStops > 0)
        assertTrue(events.indexOf("session.shutDown") < events.indexOf("session.error"))
    }

    @Test
    fun runningWithoutTheWakeWordKeepsTheSessionButTellsTheUser() = runTest {
        val r = rig()
        r.startFully(Any())

        r.host.onDegraded("The wake word is not available. Use the Talk button or the headset button.")
        advanceUntilIdle()

        assertTrue("the session keeps working", r.lifecycle.active.value)
        assertFalse(r.host.runtimes.single().stopped)
        assertEquals(true, r.session.errors.single().second)
    }

    @Test
    fun theServiceBeingDestroyedWhileLiveTearsTheSessionDown() = runTest {
        val r = rig()
        val service = Any()
        r.startFully(service)

        r.lifecycle.onServiceDestroyed(service) // the system killed the service

        advanceUntilIdle()
        assertFalse(r.lifecycle.active.value)
        assertTrue(r.host.runtimes.single().stopped)
        assertTrue(r.host.micReleases > 0)
    }

    @Test
    fun theWarmUpStartsOnceTheSessionIsLive() = runTest {
        val r = rig()

        r.startFully(Any())

        assertEquals(1, r.host.warmUps)
        assertTrue("warmup.done" in events)
        assertTrue(events.indexOf("session.driving=true") < events.indexOf("warmup.start"))
        assertTrue("a finished warm-up leaves the session live", r.lifecycle.active.value)
    }

    @Test
    fun aWarmUpThatFailsDoesNotTouchTheSession() = runTest {
        val r = rig()
        r.host.warmBehavior = { throw IllegalStateException("no model") }

        r.startFully(Any())

        assertTrue(r.lifecycle.active.value)
        assertTrue(r.session.errors.isEmpty())
    }

    @Test
    fun stopCancelsAWarmUpThatCooperatesBeforeTheModelIsReleased() = runTest {
        val r = rig()
        r.host.warmBehavior = { awaitCancellation() }
        r.startFully(Any())
        events.clear()

        r.lifecycle.stopDriving()
        advanceUntilIdle()

        assertEquals("a cooperative warm-up costs no waiting", 0L, testScheduler.currentTime)
        assertTrue("warmup.cancelled" in events)
        assertTrue(events.indexOf("warmup.cancelled") < events.indexOf("cleanup"))
        assertEquals(1, r.host.cleanUps)
    }

    @Test
    fun aWarmUpStuckInNativeCodeCannotKeepTheSessionFromStopping() = runTest {
        val warmThreads = CoroutineScope(Dispatchers.Default)
        val r = rig(warmScope = warmThreads)
        val inNative = CountDownLatch(1)
        val nativeReturns = CountDownLatch(1)
        // Blocks a real thread and ignores cancellation, like a native call. Freeing the model makes it return.
        r.host.warmBehavior = {
            inNative.countDown()
            nativeReturns.await()
        }
        r.host.thinkerReleased = { nativeReturns.countDown() }
        try {
            r.startFully(Any())
            assertTrue("the warm-up is inside the blocking call", inNative.await(5, TimeUnit.SECONDS))
            events.clear()

            r.lifecycle.stopDriving()
            advanceUntilIdle()

            assertEquals("the microphone is released first", "mic.release", events.first())
            assertFalse(r.lifecycle.active.value)
            assertTrue(r.host.runtimes.single().stopped)
            assertEquals("stop waited for the stuck warm-up, but only for the bound", 4_000L, testScheduler.currentTime)
            assertEquals("the model is released exactly once", 1, r.host.cleanUps)
            assertTrue("and after the wait, so native code was let go", events.indexOf("cleanup") > events.indexOf("session.shutDown"))
            assertEquals("session.error" in events, false)

            // The next start is not held up by the abandoned warm-up.
            val secondWarmUp = CountDownLatch(1)
            r.host.warmBehavior = { secondWarmUp.countDown() }
            r.startFully(Any())

            assertTrue(r.lifecycle.active.value)
            assertEquals(2, r.host.runtimes.size)
            assertTrue("the new session warms up too", secondWarmUp.await(5, TimeUnit.SECONDS))
        } finally {
            nativeReturns.countDown()
            warmThreads.cancel()
        }
    }

    @Test
    fun stopRightAfterStartDoesNotLeaveAWarmUpRunning() = runTest {
        val r = rig()
        r.host.warmBehavior = { awaitCancellation() }
        val service = Any()
        r.startFully(service)

        r.lifecycle.stopDriving()
        r.lifecycle.onServiceDestroyed(service)
        r.lifecycle.stopDriving()
        advanceUntilIdle()

        assertEquals(1, events.count { it == "warmup.start" })
        assertEquals("cancelled once, however often stop arrives", 1, events.count { it == "warmup.cancelled" })
        assertEquals("never started again", 1, r.host.warmUps)
        assertFalse(r.lifecycle.active.value)
    }

    // ---------------------------------------------------------------- the starting state

    @Test
    fun startingIsSetAtOnceAndClearedWhenTheSessionIsLive() = runTest {
        val r = rig()
        assertFalse(r.lifecycle.starting.value)

        r.lifecycle.startDriving()
        assertTrue("set before anything has loaded", r.lifecycle.starting.value)
        assertFalse(r.lifecycle.active.value)

        r.lifecycle.onServiceStarted(Any())
        advanceUntilIdle()
        assertTrue(r.lifecycle.active.value)
        assertFalse(r.lifecycle.starting.value)
    }

    @Test
    fun aSecondTapWhileStartingIsIgnored() = runTest {
        val r = rig()
        val gate = CompletableDeferred<Unit>()
        r.session.startBehavior = { gate.await() }
        r.lifecycle.startDriving()
        r.lifecycle.onServiceStarted(Any())
        testScheduler.runCurrent()
        assertTrue(r.lifecycle.starting.value)

        r.lifecycle.startDriving()
        r.lifecycle.startDriving()
        testScheduler.runCurrent()

        assertEquals("the service was asked for once", 1, r.host.serviceRequests)
        gate.complete(Unit)
        advanceUntilIdle()
        assertTrue(r.lifecycle.active.value)
        assertFalse(r.lifecycle.starting.value)
        assertEquals(1, r.host.runtimes.size)
    }

    @Test
    fun withoutTheMicrophonePermissionNothingIsStarting() = runTest {
        val r = rig()
        r.host.granted = false
        r.lifecycle.startDriving()
        assertFalse(r.lifecycle.starting.value)
        assertEquals(0, r.host.serviceRequests)
    }

    @Test
    fun aRefusedServiceClearsStartingAndShowsWhy() = runTest {
        val r = rig()
        r.host.refusal = "Open Pitcrew to start driving mode."
        r.lifecycle.startDriving()
        assertFalse(r.lifecycle.starting.value)
        assertEquals("Open Pitcrew to start driving mode." to true, r.session.errors.single())

        r.host.refusal = null
        r.lifecycle.startDriving()
        assertTrue("the next tap works", r.lifecycle.starting.value)
    }

    @Test
    fun aServiceThatCouldNotBecomeForegroundClearsStarting() = runTest {
        val r = rig()
        r.lifecycle.startDriving()
        r.lifecycle.onServiceRefused("Pitcrew needs the microphone. Allow it in settings.", recoverable = false)
        advanceUntilIdle()
        assertFalse(r.lifecycle.starting.value)
        assertEquals(1, r.session.errors.size)
    }

    @Test
    fun aLoadThatFailsClearsStartingAndShowsTheError() = runTest {
        val r = rig()
        r.session.startBehavior = { throw IllegalStateException("model") }
        r.startFully(Any())
        assertFalse(r.lifecycle.starting.value)
        assertFalse(r.lifecycle.active.value)
        assertEquals(DrivingLifecycle.START_FAILED to true, r.session.errors.single())
    }

    @Test
    fun aRuntimeThatCannotStartClearsStarting() = runTest {
        val r = rig()
        r.host.configure = { rt -> rt.startBehavior = { throw IllegalStateException("mic") } }
        r.startFully(Any())
        assertFalse(r.lifecycle.starting.value)
        assertFalse(r.lifecycle.active.value)
    }

    @Test
    fun stoppingDuringTheLoadClearsStartingAndTheNextStartWorks() = runTest {
        val r = rig()
        val gate = CompletableDeferred<Unit>()
        r.session.startBehavior = { gate.await() }
        r.lifecycle.startDriving()
        r.lifecycle.onServiceStarted(Any())
        testScheduler.runCurrent()
        assertTrue(r.lifecycle.starting.value)

        r.lifecycle.stopDriving()
        assertFalse("the control is back at once", r.lifecycle.starting.value)
        advanceUntilIdle()
        assertFalse(r.lifecycle.starting.value)

        r.session.startBehavior = {}
        r.startFully(Any())
        assertTrue(r.lifecycle.active.value)
        assertFalse(r.lifecycle.starting.value)
    }

    @Test
    fun aCancelledLoadThatFinishesLateDoesNotClearTheStartThatReplacedIt() = runTest {
        val r = rig()
        val nativeLoad = CompletableDeferred<Unit>()
        r.session.startBehavior = { withContext(NonCancellable) { nativeLoad.await() } }
        val first = Any()
        r.lifecycle.startDriving()
        r.lifecycle.onServiceStarted(first)
        testScheduler.runCurrent()

        // Cancel, then Start again at once, while the first load is still running.
        r.lifecycle.stopDriving()
        r.lifecycle.onServiceDestroyed(first)
        r.session.startBehavior = { awaitCancellation() }
        r.lifecycle.startDriving()
        val second = Any()
        r.lifecycle.onServiceStarted(second)
        testScheduler.runCurrent()
        nativeLoad.complete(Unit)
        testScheduler.runCurrent()

        assertTrue("the second start is still starting", r.lifecycle.starting.value)
        assertFalse(r.lifecycle.active.value)

        // And its watchdog is still armed.
        advanceTimeBy(60_001)
        testScheduler.runCurrent()
        assertFalse(r.lifecycle.starting.value)
        assertTrue(r.session.errors.any { it.first == DrivingLifecycle.START_TIMED_OUT })
    }

    @Test
    fun theServiceBeingDestroyedBeforeTheSessionIsLiveClearsStarting() = runTest {
        val r = rig()
        val gate = CompletableDeferred<Unit>()
        r.session.startBehavior = { gate.await() }
        val service = Any()
        r.lifecycle.startDriving()
        r.lifecycle.onServiceStarted(service)
        testScheduler.runCurrent()
        r.lifecycle.stopDriving()
        r.lifecycle.onServiceDestroyed(service)
        advanceUntilIdle()
        assertFalse(r.lifecycle.starting.value)
    }

    @Test
    fun aServiceThatNeverCallsBackIsGivenUpOnAfterAMinuteWithAnError() = runTest {
        val r = rig()
        r.lifecycle.startDriving()
        assertTrue(r.lifecycle.starting.value)

        advanceTimeBy(59_000)
        assertTrue("still within the minute", r.lifecycle.starting.value)
        advanceTimeBy(2_000)
        advanceUntilIdle()

        assertFalse(r.lifecycle.starting.value)
        assertEquals(DrivingLifecycle.START_TIMED_OUT to true, r.session.errors.single())
        assertTrue(r.host.serviceStops > 0)
        assertTrue(r.host.micReleases > 0)

        r.startFully(Any())
        assertTrue("and the next start works", r.lifecycle.active.value)
    }

    @Test
    fun aLoadThatIgnoresCancellationStillGivesTheControlBack() = runTest {
        val r = rig()
        r.session.startBehavior = { withContext(NonCancellable) { awaitCancellation() } }
        r.lifecycle.startDriving()
        r.lifecycle.onServiceStarted(Any())
        testScheduler.runCurrent()
        assertTrue(r.lifecycle.starting.value)

        advanceTimeBy(60_001)
        advanceUntilIdle()

        assertFalse("not stuck disabled", r.lifecycle.starting.value)
        assertTrue(r.session.errors.any { it.first == DrivingLifecycle.START_TIMED_OUT })
    }

    @Test
    fun theWatchdogDoesNothingOnceTheSessionIsLive() = runTest {
        val r = rig()
        r.startFully(Any())
        advanceTimeBy(120_000)
        advanceUntilIdle()
        assertTrue(r.lifecycle.active.value)
        assertTrue(r.session.errors.isEmpty())
    }
}
