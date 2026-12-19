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
                emit(FloatArray(800))
                delay(5)
            }
        }
        override fun stop() = Unit
    }

    private class CountingRoute : CommunicationRoute {
        @Volatile var engaged = 0
        @Volatile var everEngaged = 0
        override fun engage() { engaged++; everEngaged++ }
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

    private fun capturer() = SharedMicCapturer(mic, lease, vadModel = { null }, route = route)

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
        val handle = capturer().begin(scope, null, CaptureOptions.Command)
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
        val handle = capturer().begin(scope, null, CaptureOptions.Command)
        assertEquals(1, route.engaged)

        handle.cancel()

        assertEquals(0, route.engaged)
        assertFalse(route.engaged > 0)
    }

    @Test
    fun repeatedCapturesEachEngageAndReleaseOnce() = runBlocking {
        lease.acquire()
        repeat(3) {
            val handle = capturer().begin(scope, null, CaptureOptions.Command)
            handle.finish()
            handle.await()
            assertEquals(0, route.engaged)
        }
        assertEquals(3, route.everEngaged)
    }
}
