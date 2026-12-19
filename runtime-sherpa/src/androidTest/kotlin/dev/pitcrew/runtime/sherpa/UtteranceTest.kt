package dev.pitcrew.runtime.sherpa

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Drives the capture logic with recorded frames instead of the microphone. */
@RunWith(AndroidJUnit4::class)
class UtteranceTest {
    private val rate = 16_000
    private val config = UtteranceConfig(silenceTimeoutSeconds = 0.8f, noSpeechTimeoutSeconds = 3f, maxDurationSeconds = 20f, paddingSeconds = 0.5f)
    private var vad: SherpaVad? = null

    @After
    fun tearDown() {
        vad?.close()
    }

    private fun vad(): SherpaVad =
        SherpaVad(TestFiles.modelDir("silero-vad").resolve("silero_vad.onnx"), VadSettings(minSilenceSeconds = config.silenceTimeoutSeconds)).also { vad = it }

    /** [lead] seconds of silence, the recording, then [tail] seconds of silence, in 50 ms frames. */
    private fun frames(speech: FloatArray, lead: Float, tail: Float): Flow<FloatArray> {
        val pcm = FloatArray((lead * rate).toInt() + speech.size + (tail * rate).toInt())
        speech.copyInto(pcm, (lead * rate).toInt())
        return pcm.toList().chunked(800).map { it.toFloatArray() }.asFlow()
    }

    @Test
    fun silenceAfterSpeechEndsTheCaptureAndTrimsTheAudio() = runBlocking {
        val speech = TestFiles.wav("0.wav")

        val utterance = UtteranceCollector(vad(), config, CompletableDeferred()).collect(frames(speech, lead = 2f, tail = 3f))

        assertEquals(EndReason.SILENCE, utterance.endReason)
        assertTrue(utterance.speechDetected)
        val seconds = utterance.durationSeconds
        val expected = speech.size / rate.toFloat()
        assertTrue("trimmed to the speech plus padding, got $seconds s for $expected s of speech", seconds in expected * 0.8f..expected + 1.5f)
        val transcriber = SherpaTranscriber()
        try {
            transcriber.load(TestFiles.modelDir("moonshine-base-en"))
            val heard = WordMatch.words(transcriber.transcribe(utterance.pcm))
            assertTrue("trimming must not cut the first or last words: $heard", heard.first() == "after" && heard.last() == "brothels")
        } finally {
            transcriber.release()
        }
    }

    @Test
    fun releaseEndsTheCaptureMidSentenceAndKeepsWhatWasSaid() = runBlocking {
        val speech = TestFiles.wav("0.wav")
        val release = CompletableDeferred<Unit>()
        val source = flow {
            frames(speech, lead = 1f, tail = 0f).collect { frame ->
                emit(frame)
                // Let go 3 s into the recording, 2 s into the sentence.
                if (frameCount++ == 60) release.complete(Unit)
            }
        }

        val utterance = UtteranceCollector(vad(), config, release).collect(source)

        assertEquals(EndReason.RELEASED, utterance.endReason)
        assertTrue("flush should return the speech heard so far", utterance.speechDetected)
        assertTrue(utterance.durationSeconds in 1.5f..3.5f)
    }

    @Test
    fun noSpeechTimesOutAndReturnsTheWholeRecording() = runBlocking {
        val utterance = UtteranceCollector(vad(), config, CompletableDeferred()).collect(frames(FloatArray(0), lead = 5f, tail = 0f))

        assertEquals(EndReason.NO_SPEECH, utterance.endReason)
        assertFalse(utterance.speechDetected)
        assertTrue(utterance.durationSeconds in 3f..3.2f)
    }

    @Test
    fun withoutAVadOnlyReleaseEndsTheCapture() = runBlocking {
        val release = CompletableDeferred<Unit>()
        var count = 0
        val source = flow {
            repeat(100) {
                emit(FloatArray(800))
                if (++count == 20) release.complete(Unit)
            }
        }

        val utterance = UtteranceCollector(null, config, release).collect(source)

        assertEquals(EndReason.RELEASED, utterance.endReason)
        assertFalse(utterance.speechDetected)
        // Release is noticed on the next frame, so at most one frame more than was recorded at that point.
        assertTrue(utterance.pcm.size in 20 * 800..21 * 800)
    }

    private var frameCount = 0
}
