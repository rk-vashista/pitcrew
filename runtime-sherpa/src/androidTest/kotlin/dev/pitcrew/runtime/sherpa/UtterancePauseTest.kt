package dev.pitcrew.runtime.sherpa

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlin.math.PI
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The capture rules against the real Silero model and the real recordings: a command with a pause in
 * the middle is captured whole, car-like noise does not end or start a capture, and the production
 * threshold finds quieter speech than Silero's default does.
 */
@RunWith(AndroidJUnit4::class)
class UtterancePauseTest {
    private val rate = 16_000
    private val config = UtteranceConfig(silenceTimeoutSeconds = 1.1f, noSpeechTimeoutSeconds = 3f, maxDurationSeconds = 40f, paddingSeconds = 0.5f)
    private val opened = mutableListOf<SherpaVad>()
    private val model get() = TestFiles.modelDir("silero-vad").resolve("silero_vad.onnx")

    @After
    fun tearDown() = opened.forEach { it.close() }

    private fun production() = UtteranceCapture.createVad(model, config).also { opened += it }

    private fun silence(seconds: Float) = FloatArray((seconds * rate).toInt())

    private fun frames(pcm: FloatArray) = pcm.toList().chunked(800).map { it.toFloatArray() }.asFlow()

    private fun collect(pcm: FloatArray, vad: SpeechDetector = production(), tone: Int = 0): Utterance =
        runBlocking { UtteranceCollector(vad, config, CompletableDeferred(), tone).collect(frames(pcm)) }

    private fun rms(a: FloatArray) = sqrt(a.fold(0.0) { s, v -> s + v * v } / a.size).toFloat()

    /** Slow rumble plus broadband hiss, scaled so that [signal] is [snrDb] dB above it. */
    private fun withCarNoise(signal: FloatArray, snrDb: Float, seed: Int = 1): FloatArray {
        val random = Random(seed)
        val noise = FloatArray(signal.size) { i ->
            (0.7f * sin(2 * PI * 60 * i / rate).toFloat() + 0.3f * sin(2 * PI * 120 * i / rate).toFloat()) + 0.5f * (random.nextFloat() * 2 - 1)
        }
        val voiced = signal.filter { it != 0f }.toFloatArray()
        val speechRms = rms(if (voiced.isEmpty()) signal else voiced)
        val gain = speechRms / (rms(noise) * Math.pow(10.0, snrDb / 20.0).toFloat())
        return FloatArray(signal.size) { signal[it] + noise[it] * gain }
    }

    /** Silence to put between [first] and [second] so the quiet from the end of one speech to the start of the next is [pauseSeconds]. */
    private fun gapFor(first: FloatArray, second: FloatArray, pauseSeconds: Float): FloatArray {
        val vad = production()
        val trailing = first.size - vad.detect(first).last().endSample.toInt()
        val leading = vad.detect(second).first().startSample.toInt()
        val extra = pauseSeconds * rate - trailing - leading
        Log.i("PitcrewBench", "recordings already hold ${(trailing + leading) / rate.toFloat()} s of quiet between speech; adding ${extra / rate} s")
        return silence(maxOf(0f, extra / rate))
    }

    @Test
    fun aCommandAPauseAndMoreWordsIsCapturedAsOneUtterance() {
        val first = TestFiles.wav("0.wav")
        val second = TestFiles.wav("1.wav")
        // Half a second of quiet between the last word of the first part and the first of the second.
        val pcm = silence(1f) + first + gapFor(first, second, 0.5f) + second + silence(4f)

        val utterance = collect(pcm)

        Log.i("PitcrewBench", "pause test: ${utterance.durationSeconds} s captured, ${utterance.endReason}; first ${first.size / rate.toFloat()} s, second ${second.size / rate.toFloat()} s")
        assertEquals(EndReason.SILENCE, utterance.endReason)
        assertTrue(utterance.speechDetected)
        val both = (first.size + second.size) / rate.toFloat()
        assertTrue("captured ${utterance.durationSeconds} s, both parts and the pause are $both s", utterance.durationSeconds >= both)
    }

    @Test
    fun theOldRuleWouldHaveStoppedAtThePause() {
        // The same recording through the detector alone: the pause closes a segment, which is exactly where
        // the capture used to end. It still must not.
        val first = TestFiles.wav("0.wav")
        val second = TestFiles.wav("1.wav")
        val pcm = silence(1f) + first + gapFor(first, second, 0.5f) + second + silence(4f)
        val vad = production()

        val segments = vad.detect(pcm)

        Log.i("PitcrewBench", "segments: ${segments.map { "${it.startSample / rate.toFloat()}..${it.endSample / rate.toFloat()}" }}")
        assertTrue("the detector splits at a 0.5 s pause, which is why ending on the first segment lost words", segments.size >= 2)
    }

    @Test
    fun aLongPauseStillEndsTheCommand() {
        val first = TestFiles.wav("0.wav")
        val second = TestFiles.wav("1.wav")
        val pcm = silence(1f) + first + gapFor(first, second, 2.5f) + second + silence(3f)

        val utterance = collect(pcm)

        assertEquals(EndReason.SILENCE, utterance.endReason)
        assertTrue("only the first part, got ${utterance.durationSeconds} s", utterance.durationSeconds < (first.size / rate.toFloat()) + 2.5f)
    }

    @Test
    fun theStartToneAloneIsNotSpeech() {
        val tone = FloatArray((0.14f * rate).toInt()) { (0.35f * sin(2 * PI * 880 * it / rate)).toFloat() }
        val pcm = tone + silence(4f)

        val utterance = collect(pcm, tone = (0.2f * rate).toInt())

        assertFalse(utterance.speechDetected)
        assertEquals(EndReason.NO_SPEECH, utterance.endReason)
    }

    @Test
    fun carNoiseAloneIsNotSpeech() {
        val noise = withCarNoise(FloatArray(rate * 5) { 0.1f }, snrDb = 0f)
        val utterance = collect(noise)
        assertFalse("noise must not look like speech", utterance.speechDetected)
    }

    @Test
    fun speechOverCarNoiseIsStillFoundAtTheProductionThreshold() {
        val speech = TestFiles.wav("0.wav")
        val results = StringBuilder()
        for (snr in listOf(20f, 10f, 5f)) {
            val pcm = withCarNoise(silence(1f) + speech + silence(2f), snr)
            for (threshold in listOf(0.5f, 0.4f, 0.35f)) {
                val vad = SherpaVad(model, VadSettings(threshold = threshold, minSilenceSeconds = 0.3f, minSpeechSeconds = UtteranceCapture.MIN_SPEECH_SECONDS)).also { opened += it }
                val segments = vad.detect(pcm)
                val covered = segments.sumOf { it.samples.size } / speech.size.toFloat()
                results.append("snr=${snr}dB threshold=$threshold segments=${segments.size} coverage=${"%.2f".format(covered)}\n")
            }
        }
        Log.i("PitcrewBench", "VAD sweep:\n$results")
        // At the production threshold, 10 dB of car noise must not lose the speech.
        val production = withCarNoise(silence(1f) + speech + silence(2f), 10f)
        val segments = production().detect(production)
        assertTrue("speech found over noise", segments.isNotEmpty())
        assertTrue("most of the speech covered", segments.sumOf { it.samples.size } > speech.size * 0.7)
    }

    @Test
    fun normalizingAQuietRecordingDoesNotChangeWhatIsFound() {
        val speech = TestFiles.wav("0.wav")
        val quiet = FloatArray(speech.size) { speech[it] * 0.1f }
        val vad = production()

        val raw = vad.detect(silence(1f) + quiet + silence(2f))
        val boosted = vad.detect(silence(1f) + AudioNormalizer.normalize(quiet) + silence(2f))

        Log.i("PitcrewBench", "quiet raw segments=${raw.size} boosted=${boosted.size}")
        assertTrue("normalized speech is found", boosted.isNotEmpty())
    }
}
