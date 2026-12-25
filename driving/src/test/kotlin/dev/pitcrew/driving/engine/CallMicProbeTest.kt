package dev.pitcrew.driving.engine

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CallMicProbeTest {
    private fun frames(count: Int, value: Float) = flow {
        repeat(count) {
            emit(FloatArray(800) { value })
            delay(50)
        }
    }

    @Test
    fun framesThatAreAllZeroAreReportedAsTheSystemSilencingTheRecording() = runTest {
        val r = CallMicProbe.measure(frames(60, 0f), 3_000)
        assertEquals(60, r.frames)
        assertEquals(60, r.zeroFrames)
        assertEquals(0f, r.peak, 0f)
        assertTrue(r.verdict, r.verdict.startsWith("SILENCED"))
    }

    @Test
    fun framesWithSoundAreLive() = runTest {
        val r = CallMicProbe.measure(frames(60, 0.1f), 3_000)
        assertEquals(0, r.zeroFrames)
        assertEquals(0.1f, r.peak, 1e-6f)
        assertEquals(0.1f, r.rms, 1e-4f)
        assertTrue(r.verdict, r.verdict.startsWith("LIVE"))
    }

    @Test
    fun theWindowEndsTheMeasurement() = runTest {
        val r = CallMicProbe.measure(frames(1000, 0.1f), 3_000)
        assertTrue("about 60 frames in 3 s, was ${r.frames}", r.frames in 55..65)
    }

    @Test
    fun noFramesAtAllIsItsOwnVerdict() = runTest {
        val r = CallMicProbe.measure(flow { delay(10_000) }, 3_000)
        assertEquals(0, r.frames)
        assertTrue(r.verdict, r.verdict.startsWith("NO FRAMES"))
    }

    @Test
    fun aHalfSilencedStreamIsNotCalledLive() {
        assertTrue(CallMicProbe.Result(frames = 60, zeroFrames = 40, peak = 0.1f, rms = 0.01f).verdict.startsWith("MOSTLY"))
        assertTrue(CallMicProbe.Result(frames = 60, zeroFrames = 10, peak = 0.1f, rms = 0.01f).verdict.startsWith("LIVE"))
    }
}
