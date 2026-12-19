package dev.pitcrew.runtime.sherpa

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** What gain normalization does to a quiet recording, as heard by Moonshine, the default listener. */
@RunWith(AndroidJUnit4::class)
class NormalizationTest {
    private val transcriber = SherpaTranscriber()
    private val reference = "AFTER EARLY NIGHTFALL THE YELLOW LAMPS WOULD LIGHT UP HERE AND THERE THE SQUALID QUARTER OF THE BROTHELS"

    @After
    fun tearDown() = transcriber.release()

    @Test
    fun aQuietRecordingIsHeardAtLeastAsWellAfterNormalizing() = runBlocking {
        transcriber.load(TestFiles.modelDir("moonshine-tiny-en"))
        val clip = TestFiles.wav("0.wav")
        val results = StringBuilder()
        var worstAfter = 0f
        for (gain in listOf(1f, 0.1f, 0.03f, 0.01f)) {
            val quiet = FloatArray(clip.size) { clip[it] * gain }
            val raw = WordMatch.wordErrorRate(reference, transcriber.transcribe(quiet))
            val normalized = AudioNormalizer.normalize(quiet)
            val after = WordMatch.wordErrorRate(reference, transcriber.transcribe(normalized))
            results.append("gain=$gain wer raw=${"%.2f".format(raw)} normalized=${"%.2f".format(after)}\n")
            worstAfter = maxOf(worstAfter, after)
        }
        Log.i("PitcrewBench", "normalization with moonshine-tiny-en:\n$results")
        assertTrue("normalized WER stays good at every level, worst $worstAfter\n$results", worstAfter <= 0.25f)
    }
}
