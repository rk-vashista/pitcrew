package dev.pitcrew.runtime.sherpa

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class VadTest {
    private val rate = 16_000
    private var vad: SherpaVad? = null

    @After
    fun tearDown() {
        vad?.close()
    }

    @Test
    fun sileroFindsTheSpeechInARecordingPaddedWithSilence() {
        val speech = TestFiles.wav("0.wav")
        val lead = rate * 2
        val pcm = FloatArray(lead + speech.size + rate * 2)
        speech.copyInto(pcm, lead)

        val (created, loadMillis) = Bench.timed { SherpaVad(TestFiles.modelDir("silero-vad").resolve("silero_vad.onnx")) }
        vad = created
        Bench.load("silero-vad", loadMillis)
        val (segments, millis) = Bench.timed { created.detect(pcm) }
        Bench.rtf("silero-vad", "detect-0.wav+4s-silence", pcm.size / rate.toFloat(), millis)

        assertEquals("one continuous utterance", 1, segments.size)
        val segment = segments.single()
        Log.i("PitcrewBench", "VAD segment ${segment.startSample / rate.toFloat()} s .. ${segment.endSample / rate.toFloat()} s, speech is ${lead / rate.toFloat()} s .. ${(lead + speech.size) / rate.toFloat()} s")
        assertTrue("starts near the speech start", segment.startSample in (lead - rate / 2)..(lead + rate))
        assertTrue("covers most of the speech", segment.samples.size > speech.size * 0.8)
        assertTrue("does not swallow the trailing silence", segment.endSample < lead + speech.size + rate)
    }

    @Test
    fun sileroFindsNothingInSilence() {
        val created = SherpaVad(TestFiles.modelDir("silero-vad").resolve("silero_vad.onnx"))
        vad = created

        assertTrue(created.detect(FloatArray(rate * 3)).isEmpty())
    }

    @Test
    fun streamingInSmallFramesGivesTheSameSegment() {
        val speech = TestFiles.wav("0.wav")
        val pcm = FloatArray(rate + speech.size + rate * 2)
        speech.copyInto(pcm, rate)
        val created = SherpaVad(TestFiles.modelDir("silero-vad").resolve("silero_vad.onnx"))
        vad = created

        val streamed = ArrayList<SpeechSegment>()
        for (offset in pcm.indices step 800) { // 50 ms frames, as MicRecorder delivers them
            streamed += created.accept(pcm.copyOfRange(offset, minOf(offset + 800, pcm.size)))
        }

        assertEquals(1, streamed.size)
    }
}
