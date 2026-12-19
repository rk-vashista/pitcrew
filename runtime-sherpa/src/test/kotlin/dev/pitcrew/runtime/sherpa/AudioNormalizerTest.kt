package dev.pitcrew.runtime.sherpa

import kotlin.math.abs
import kotlin.math.sqrt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioNormalizerTest {
    private fun tone(amplitude: Float, n: Int = 16_000) = FloatArray(n) { amplitude * kotlin.math.sin(it * 0.1f) }
    private fun rms(a: FloatArray) = sqrt(a.fold(0.0) { s, v -> s + v * v } / a.size).toFloat()
    private fun peak(a: FloatArray) = a.maxOf { abs(it) }

    @Test
    fun aQuietRecordingIsBroughtUpTowardsTheTarget() {
        val quiet = tone(0.04f)
        val out = AudioNormalizer.normalize(quiet)
        assertTrue(rms(out) > rms(quiet) * 2)
        assertTrue(rms(out) <= AudioNormalizer.TARGET_RMS * 1.05f)
    }

    @Test
    fun theGainIsCappedSoHissIsNotBlownUp() {
        val hiss = tone(0.004f) // RMS about 0.003: above the floor, far below speech
        val out = AudioNormalizer.normalize(hiss)
        assertTrue(peak(out) <= 0.004f * AudioNormalizer.MAX_GAIN * 1.01f)
    }

    @Test
    fun nothingEverClips() {
        // Quiet overall but with one spike: the spike limits the gain.
        val pcm = tone(0.02f).also { it[100] = 0.5f }
        val out = AudioNormalizer.normalize(pcm)
        assertTrue(peak(out) <= AudioNormalizer.PEAK_CEILING + 1e-4f)
    }

    @Test
    fun aRecordingThatWouldClipIsTurnedDown() {
        val hot = tone(1.0f)
        val out = AudioNormalizer.normalize(hot)
        assertTrue(peak(out) <= AudioNormalizer.PEAK_CEILING + 1e-4f)
    }

    @Test
    fun aGoodLevelIsLeftAlone() {
        val ok = tone(0.2f)
        assertSame(ok, AudioNormalizer.normalize(ok))
    }

    @Test
    fun silenceAndEmptyAudioPassThrough() {
        val silence = FloatArray(1000)
        assertSame(silence, AudioNormalizer.normalize(silence))
        val empty = FloatArray(0)
        assertSame(empty, AudioNormalizer.normalize(empty))
    }

    @Test
    fun theShapeOfTheSoundIsKept() {
        val pcm = tone(0.03f)
        val out = AudioNormalizer.normalize(pcm)
        val gain = out[50] / pcm[50]
        for (i in pcm.indices step 97) if (abs(pcm[i]) > 0.001f) assertEquals(gain, out[i] / pcm[i], 1e-3f)
    }
}
