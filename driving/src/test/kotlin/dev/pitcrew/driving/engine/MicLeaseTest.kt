package dev.pitcrew.driving.engine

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
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The microphone follows the leases, and lets go for the length of a call whatever leases are held. */
class MicLeaseTest {
    private class Source : FrameSource {
        override val frameMillis = 50
        override val level: StateFlow<Float> = MutableStateFlow(0f)
        override fun startRecording(): Flow<FloatArray> = flow {
            while (true) {
                emit(FloatArray(800) { 0.01f })
                delay(5)
            }
        }
        override fun stop() = Unit
    }

    private val scope = CoroutineScope(Dispatchers.Default + Job())
    private val mic = SharedMic(Source())
    private val lease = MicLease(mic, scope)

    @After
    fun tearDown() {
        mic.close()
        scope.cancel()
    }

    private fun settle() = Thread.sleep(80)

    @Test
    fun theMicrophoneIsOpenWhileALeaseIsHeld() {
        lease.acquire()
        settle()
        assertTrue(mic.isOpen.value)
        lease.release()
        settle()
        assertFalse(mic.isOpen.value)
    }

    @Test
    fun aCallTakesTheMicrophoneAwayAtOnceAndReopensItWhenItEnds() {
        lease.acquire()
        settle()
        assertTrue(mic.isOpen.value)

        lease.suspendForCall()
        settle()
        assertFalse("released for the call", mic.isOpen.value)

        lease.resumeAfterCall()
        settle()
        assertTrue("back at IDLE, because the session still holds its lease", mic.isOpen.value)
    }

    @Test
    fun aLeaseTakenDuringACallDoesNotReopenTheMicrophone() {
        lease.suspendForCall()
        lease.acquire()
        settle()
        assertFalse(mic.isOpen.value)

        lease.resumeAfterCall()
        settle()
        assertTrue(mic.isOpen.value)
    }

    @Test
    fun afterTheCallNothingReopensIfNoLeaseIsLeft() {
        lease.acquire()
        lease.suspendForCall()
        lease.release()

        lease.resumeAfterCall()
        settle()

        assertFalse(mic.isOpen.value)
    }

    @Test
    fun endingTheSessionDuringACallLeavesNothingStuck() {
        lease.acquire()
        lease.suspendForCall()
        lease.releaseAll()

        // The next session opens the microphone normally.
        lease.acquire()
        settle()
        assertTrue(mic.isOpen.value)
    }
}
