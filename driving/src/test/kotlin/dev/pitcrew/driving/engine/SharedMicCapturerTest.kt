package dev.pitcrew.driving.engine

import dev.pitcrew.driving.session.CaptureOptions
import dev.pitcrew.runtime.sherpa.FrameSource
import dev.pitcrew.runtime.sherpa.SharedMic
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The car microphone is taken for one capture and given back, never held while the session only listens. */
class SharedMicCapturerTest {
    private class QuietSource : FrameSource {
        override val frameMillis = 50
        override val level: StateFlow<Float> = MutableStateFlow(0f)
        override fun startRecording(): Flow<FloatArray> = flow {
            while (true) {
                emit(FloatArray(800) { 0.001f })
                delay(5)
            }
        }
        override fun stop() = Unit
    }

    /** A mic that records exact zeros for [zeroFrames] frames (the link opening), then live noise. */
    private class ZeroThenLiveSource(private val zeroFrames: Int) : FrameSource {
        override val frameMillis = 50
        override val level: StateFlow<Float> = MutableStateFlow(0f)
        override fun startRecording(): Flow<FloatArray> = flow {
            var n = 0
            while (true) {
                emit(if (n++ < zeroFrames) FloatArray(800) else FloatArray(800) { 0.01f })
                delay(5)
            }
        }
        override fun stop() = Unit
    }

    private class CountingRoute(var selects: Boolean = true) : CommunicationRoute {
        @Volatile var engaged = 0
        @Volatile var everEngaged = 0
        @Volatile var asked = 0
        override fun wanted() = selects
        override suspend fun engage(timeoutMillis: Long): Boolean {
            asked++
            if (!selects) return false
            engaged++
            everEngaged++
            return true
        }
        override fun release() { if (engaged > 0) engaged-- }
        override fun releaseAll() { engaged = 0 }
    }

    private val scope = CoroutineScope(Dispatchers.Default + Job())
    private val mic = SharedMic(QuietSource())
    private val lease = MicLease(mic, scope)
    private val route = CountingRoute()

    @After
    fun tearDown() {
        mic.close()
        scope.cancel()
    }

    private fun capturer(timeout: Long = 1_500) = SharedMicCapturer(mic, lease, vadModel = { null }, route = route, routeTimeoutMillis = timeout)

    @Test
    fun theSessionMicrophoneAloneNeverTakesTheCarRoute() {
        lease.acquire() // the session holds the microphone for the wake word
        Thread.sleep(100)
        assertEquals(0, route.everEngaged)
        assertTrue(mic.isOpen.value)
    }

    @Test
    fun theRouteIsEngagedForTheCaptureAndReleasedWhenItEnds() = runBlocking {
        lease.acquire()
        val capturer = capturer()
        capturer.prepare()
        val handle = capturer.begin(scope, null, CaptureOptions.Command)
        assertEquals("engaged while capturing", 1, route.engaged)

        handle.finish()
        handle.await()

        assertEquals("released when the capture ended", 0, route.engaged)
        assertEquals(1, route.everEngaged)
        assertTrue("the session's own microphone stays open", mic.isOpen.value)
    }

    @Test
    fun aCancelledCaptureAlsoGivesTheRouteBack() = runBlocking {
        lease.acquire()
        val capturer = capturer()
        capturer.prepare()
        val handle = capturer.begin(scope, null, CaptureOptions.Command)
        assertEquals(1, route.engaged)

        handle.cancel()

        assertEquals(0, route.engaged)
        assertFalse(route.engaged > 0)
    }

    @Test
    fun repeatedCapturesEachEngageAndReleaseOnce() = runBlocking {
        lease.acquire()
        repeat(3) {
            val capturer = capturer()
            capturer.prepare()
            val handle = capturer.begin(scope, null, CaptureOptions.Command)
            handle.finish()
            handle.await()
            assertEquals(0, route.engaged)
        }
        assertEquals(3, route.everEngaged)
    }

    @Test
    fun theCaptureWaitsForLiveAudioOverTheCarLinkBeforeItStarts() = runBlocking {
        val slowMic = SharedMic(ZeroThenLiveSource(zeroFrames = 6)) // 300 ms of the link opening
        val slowLease = MicLease(slowMic, scope)
        slowLease.acquire()
        val capturer = SharedMicCapturer(slowMic, slowLease, vadModel = { null }, route = route)
        val started = System.nanoTime()

        capturer.prepare()

        val waitedMillis = (System.nanoTime() - started) / 1_000_000
        assertEquals("the route is held for the capture", 1, route.engaged)
        assertTrue("waited for the zeros to pass, took $waitedMillis ms", waitedMillis >= 25)
        capturer.cancelPrepared()
        assertEquals("a capture that never began gives the route back", 0, route.engaged)
        slowMic.close()
    }

    @Test
    fun aCarLinkThatStaysSilentFallsBackToThePhoneMicrophone() = runBlocking {
        val deadMic = SharedMic(ZeroThenLiveSource(zeroFrames = Int.MAX_VALUE))
        val deadLease = MicLease(deadMic, scope)
        deadLease.acquire()
        val capturer = SharedMicCapturer(deadMic, deadLease, vadModel = { null }, route = route, routeTimeoutMillis = 400)

        capturer.prepare()

        assertEquals("the route was tried", 1, route.everEngaged)
        assertEquals("and given back, so the phone's microphone is used", 0, route.engaged)
        deadMic.close()
    }

    @Test
    fun aRouteThatCannotBeSelectedUsesThePhoneMicrophone() = runBlocking {
        val refusing = CountingRoute()
        val failing = object : CommunicationRoute by refusing {
            override suspend fun engage(timeoutMillis: Long) = false
        }
        lease.acquire()

        SharedMicCapturer(mic, lease, vadModel = { null }, route = failing).prepare()

        assertEquals(0, refusing.engaged)
    }

    @Test
    fun noCarMicrophoneIsTakenWhileACallRingsOrRuns() = runBlocking {
        lease.acquire()

        capturer().prepare(allowCarMic = false)

        assertEquals(0, route.asked)
        assertEquals(0, route.engaged)
    }

    @Test
    fun withNoDeviceThatWantsItTheRouteIsNeverAsked() = runBlocking {
        lease.acquire()
        route.selects = false

        capturer().prepare()

        assertEquals(0, route.asked)
    }
}
