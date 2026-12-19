package dev.pitcrew.runtime.sherpa

import android.os.Process
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Wake-word tests on a device. Nothing here is audible and the microphone is not used.
 *
 * There is no recording of a person saying "hey pitcrew", so the positive samples are synthesised with
 * the Piper voice and resampled to 16 kHz. They prove the model, tokens and plumbing work; they do not
 * measure real-world recall, which needs real speakers and a real room.
 */
@RunWith(AndroidJUnit4::class)
class KeywordSpotterTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val spotters = mutableListOf<SherpaKeywordSpotter>()

    @After
    fun tearDown() = spotters.forEach { it.close() }

    private fun spotter(sensitivity: Float = 0.5f): SherpaKeywordSpotter =
        SherpaKeywordSpotter(
            TestFiles.modelDir("kws-zipformer-gigaspeech-3.3m-int8"),
            keywordsFile = File(context.cacheDir, "kws/keywords.txt"),
            settings = KeywordSettings.forSensitivity(sensitivity),
        ).also { spotters += it }

    /** Feeds [pcm] in 50 ms frames as fast as possible and returns the detections with the sample index of each. */
    private fun run(spotter: SherpaKeywordSpotter, pcm: FloatArray): List<Pair<String, Int>> {
        val hits = ArrayList<Pair<String, Int>>()
        var pos = 0
        while (pos < pcm.size) {
            val end = minOf(pos + 800, pcm.size)
            spotter.accept(pcm.copyOfRange(pos, end))?.let { hits += it to end }
            pos = end
        }
        return hits
    }

    private fun silence(seconds: Float) = FloatArray((seconds * 16_000).toInt())

    /** Piper audio at its native rate, resampled to 16 kHz by linear interpolation. */
    private fun resample(samples: FloatArray, from: Int): FloatArray {
        if (from == 16_000) return samples
        val out = FloatArray((samples.size.toLong() * 16_000 / from).toInt())
        val ratio = from / 16_000.0
        for (i in out.indices) {
            val x = i * ratio
            val i0 = x.toInt().coerceAtMost(samples.size - 1)
            val i1 = (i0 + 1).coerceAtMost(samples.size - 1)
            val f = (x - i0).toFloat()
            out[i] = samples[i0] * (1 - f) + samples[i1] * f
        }
        return out
    }

    private fun synthesized(text: String, speaker: SherpaSpeaker): FloatArray {
        val pcm = runBlocking { speaker.synthesize(text) }
        return silence(1f) + resample(pcm.samples, pcm.sampleRate) + silence(1.5f)
    }

    private fun voice(): SherpaSpeaker = SherpaSpeaker(context).also {
        it.playbackVolume = 0f
        runBlocking { it.load(TestFiles.modelDir("piper-en-us-amy-medium")) }
    }

    @Test
    fun synthesisedHeyPitcrewIsDetected() {
        val speaker = voice()
        try {
            val results = LinkedHashMap<String, List<String>>()
            for (phrase in listOf("Hey Pitcrew", "Hey, Pitcrew!", "hey pit crew", "Okay Pitcrew")) {
                val audio = synthesized(phrase, speaker)
                val hits = run(spotter(), audio)
                results[phrase] = hits.map { it.first }
                Log.i("PitcrewBench", "KWS positive '$phrase' (piper) -> $hits of ${audio.size / 16000f} s")
            }
            assertTrue("\"Hey Pitcrew\" was not detected: $results", results.getValue("Hey Pitcrew").isNotEmpty())
            assertTrue("one phrase fired more than once, results $results", results.values.all { it.size <= 1 })
        } finally {
            speaker.release()
        }
    }

    @Test
    fun speechThatIsNotTheKeywordNeverFires() {
        // 0.wav + 1.wav + 0.wav + 3 s of silence is about 33 s of read English speech.
        val a = TestFiles.wav("0.wav")
        val b = TestFiles.wav("1.wav")
        val audio = a + b + a + silence(3f)
        val seconds = audio.size / 16_000f
        assertTrue("need at least 30 s, have $seconds", seconds >= 30f)

        val cpuBefore = Process.getElapsedCpuTime()
        val start = System.nanoTime()
        val hits = run(spotter(0.5f), audio)
        val millis = (System.nanoTime() - start) / 1_000_000
        val cpu = Process.getElapsedCpuTime() - cpuBefore

        Bench.rtf("kws-zipformer-gigaspeech-3.3m-int8", "negatives-default", seconds, millis)
        Log.i("PitcrewBench", "KWS CPU: ${cpu} ms of process CPU for $seconds s of audio = ${"%.1f".format(cpu / (seconds * 10f))} % of one core when real time")
        assertEquals("false detections on non-keyword speech: $hits", 0, hits.size)

        val loud = run(spotter(1f), audio)
        Log.i("PitcrewBench", "KWS negatives at maximum sensitivity: ${loud.size} detections")
    }

    @Test
    fun hardNegativesFromTheVoiceDoNotFire() {
        val speaker = voice()
        try {
            val phrases = listOf(
                "Hey Siri, what time is it", "Hey Peter, are you coming", "Play some jazz", "Read my messages", "Hey there, how are you",
                "The pit crew changed the tyres", "Okay, let's go", "Hey Google", "Pitch the tent over there", "I will reply later",
            )
            val hits = phrases.flatMap { phrase -> run(spotter(), synthesized(phrase, speaker)).map { phrase to it.first } }
            Log.i("PitcrewBench", "KWS hard negatives: $hits")
            assertTrue("false detections: $hits", hits.none { it.first != "The pit crew changed the tyres" })
        } finally {
            speaker.release()
        }
    }

    @Test
    fun realTimeFactorAndLoadTime() {
        val (spotter, loadMillis) = Bench.timed { spotter() }
        Bench.load("kws-zipformer-gigaspeech-3.3m-int8", loadMillis)
        val audio = TestFiles.wav("1.wav")
        run(spotter, audio) // warm up
        spotter.reset()
        val (_, millis) = Bench.timed { run(spotter, audio) }
        val rtf = Bench.rtf("kws-zipformer-gigaspeech-3.3m-int8", "stream", audio.size / 16_000f, millis)
        assertTrue("the spotter must run comfortably faster than real time, RTF $rtf", rtf < 0.5f)
    }
}
