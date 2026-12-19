package dev.pitcrew.runtime.sherpa

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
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

class SharedMicTest {
    /** A microphone that emits a frame every 50 ms, numbered, and counts how many recordings are open. */
    private class FakeSource : FrameSource {
        override val frameMillis = 50
        override val level: StateFlow<Float> = MutableStateFlow(0f)
        var openRecordings = 0
        var everOpened = 0
        var failWith: Throwable? = null
        var counter = 0

        override fun startRecording(): Flow<FloatArray> = flow {
            openRecordings++
            everOpened++
            try {
                failWith?.let { throw it }
                while (true) {
                    emit(floatArrayOf((counter++).toFloat()))
                    delay(50)
                }
            } finally {
                openRecordings--
            }
        }

        override fun stop() = Unit
    }

    /**
     * Runs [body] with a microphone over a fake source and a scope for it. The scope is cancelled when the
     * body ends, even on a failed assertion, because a fake microphone that loops forever would otherwise
     * keep the test from ever finishing.
     */
    private fun micTest(body: suspend TestScope.(mic: SharedMic, source: FakeSource, scope: CoroutineScope) -> Unit) = runTest {
        val source = FakeSource()
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + Job())
        try {
            body(SharedMic(source), source, scope)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun openThenCloseRightAwayLeavesNothingRecording() = micTest { mic, source, scope ->

        mic.open(scope)
        mic.close() // before the recording coroutine ever ran
        advanceUntilIdle()

        assertEquals(0, source.openRecordings)
        assertFalse(mic.isOpen.value)
    }

    @Test
    fun closeEndsARunningRecording() = micTest { mic, source, scope ->

        mic.open(scope)
        advanceTimeBy(500)
        assertEquals(1, source.openRecordings)
        assertTrue(mic.isOpen.value)

        mic.close()
        advanceUntilIdle()

        assertEquals(0, source.openRecordings)
        assertFalse(mic.isOpen.value)
    }

    @Test
    fun openTwiceRecordsOnce() = micTest { mic, source, scope ->

        mic.open(scope)
        mic.open(scope)
        advanceTimeBy(200)

        assertEquals(1, source.everOpened)
        mic.close()
        advanceUntilIdle()
        assertEquals(0, source.openRecordings)
    }

    @Test
    fun closeAndOpenAgainWorksManyTimes() = micTest { mic, source, scope ->

        repeat(5) {
            mic.open(scope)
            advanceTimeBy(300)
            assertEquals(1, source.openRecordings)
            mic.close()
            advanceUntilIdle()
            assertEquals(0, source.openRecordings)
        }
        assertEquals(5, source.everOpened)
    }

    @Test
    fun aSourceThatFailsReportsItAndCanBeReopened() = micTest { mic, source, scope ->
        source.failWith = SecurityException("revoked")

        mic.open(scope)
        advanceUntilIdle()

        assertTrue(mic.failure.value is SecurityException)
        assertFalse(mic.isOpen.value)

        source.failWith = null
        mic.open(scope)
        advanceTimeBy(200)
        assertEquals(null, mic.failure.value)
        assertTrue(mic.isOpen.value)
        mic.close()
    }

    @Test
    fun aCaptureWithPreRollStartsWithTheLastFramesBeforeItBegan() = micTest { mic, source, scope ->
        mic.open(scope)
        advanceTimeBy(1_000) // about 20 frames have gone by

        val got = ArrayList<Float>()
        val collector = scope.launch { mic.framesWithPreRoll(0.3f).take(10).toList().forEach { got += it[0] } }
        advanceTimeBy(500)
        collector.join()

        // The first six are what came just before (0.3 s is six 50 ms frames), consecutive, then live frames continue.
        assertEquals(10, got.size)
        assertTrue("pre-roll is consecutive with what follows: $got", got.zipWithNext().all { (a, b) -> b == a + 1f })
        // The capture began when frame 21 was current, so six frames of pre-roll start at 15.
        assertEquals("exactly 0.3 s of earlier audio, got $got", 15f, got.first(), 1f)
        mic.close()
    }

    @Test
    fun noPreRollMeansOnlyFramesFromNowOn() = micTest { mic, source, scope ->
        mic.open(scope)
        advanceTimeBy(1_000)
        val before = source.counter

        val got = ArrayList<Float>()
        val collector = scope.launch { mic.framesWithPreRoll(0f).take(3).toList().forEach { got += it[0] } }
        advanceTimeBy(500)
        collector.join()

        assertTrue("no old frames: $got after $before", got.first() >= before.toFloat())
        mic.close()
    }

    @Test
    fun closingForgetsTheOldAudioSoItNeverLeaksIntoTheNextSession() = micTest { mic, source, scope ->
        mic.open(scope)
        advanceTimeBy(1_000)
        mic.close()
        advanceUntilIdle()
        val countAtClose = source.counter

        mic.open(scope)
        runCurrent()
        val got = ArrayList<Float>()
        val collector = scope.launch { mic.framesWithPreRoll(0.5f).take(2).toList().forEach { got += it[0] } }
        advanceTimeBy(500)
        collector.join()

        assertTrue("nothing from the previous session: $got (it ended at $countAtClose)", got.all { it >= countAtClose.toFloat() })
        mic.close()
    }
}
