package dev.pitcrew.runtime.sherpa

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Transcribes the sherpa-onnx sample recordings on the device. The reference texts come from
 * the `test_wavs/trans.txt` of the model repository.
 */
@RunWith(AndroidJUnit4::class)
class TranscriberTest {
    private val transcriber = SherpaTranscriber()

    private val shortReference = "AFTER EARLY NIGHTFALL THE YELLOW LAMPS WOULD LIGHT UP HERE AND THERE THE SQUALID QUARTER OF THE BROTHELS"
    private val longReference =
        "GOD AS A DIRECT CONSEQUENCE OF THE SIN WHICH MAN THUS PUNISHED HAD GIVEN HER A LOVELY CHILD WHOSE PLACE WAS ON THAT SAME " +
            "DISHONOURED BOSOM TO CONNECT HER PARENT FOR EVER WITH THE RACE AND DESCENT OF MORTALS AND TO BE FINALLY A BLESSED SOUL IN HEAVEN"
    private val keyWords = listOf("nightfall", "yellow", "lamps", "squalid", "quarter", "brothels")

    @After
    fun tearDown() = transcriber.release()

    @Test
    fun whisperTinyEnglishTranscribesKnownRecordings() = runBlocking {
        checkModel("whisper-tiny-en", maxWer = 0.25f)
    }

    @Test
    fun moonshineTinyEnglishTranscribesKnownRecordings() = runBlocking {
        checkModel("moonshine-tiny-en", maxWer = 0.25f)
    }

    @Test
    fun whisperJoinsChunksOfAudioLongerThanThirtySeconds() = runBlocking {
        transcriber.load(TestFiles.modelDir("whisper-tiny-en"))
        val clip = TestFiles.wav("0.wav")
        val long = FloatArray(clip.size * 5)
        repeat(5) { clip.copyInto(long, it * clip.size) } // about 33 s, more than Whisper accepts at once

        val (text, millis) = Bench.timed { transcriber.transcribe(long) }

        Bench.rtf("whisper-tiny-en", "long-33s-2-chunks", long.size / 16_000f, millis)
        val lamps = Regex("lamps", RegexOption.IGNORE_CASE).findAll(text).count()
        assertTrue("every repetition should survive chunking, got $lamps in: $text", lamps >= 4)
    }

    private suspend fun checkModel(id: String, maxWer: Float) {
        val (_, loadMillis) = Bench.timed { transcriber.load(TestFiles.modelDir(id)) }
        Bench.load(id, loadMillis)

        val short = TestFiles.wav("0.wav")
        val long = TestFiles.wav("1.wav")
        for (run in listOf("cold", "warm")) {
            val (shortText, shortMillis) = Bench.timed { transcriber.transcribe(short) }
            val (longText, longMillis) = Bench.timed { transcriber.transcribe(long) }
            Bench.rtf(id, "$run-0.wav", short.size / 16_000f, shortMillis)
            Bench.rtf(id, "$run-1.wav", long.size / 16_000f, longMillis)
            if (run == "cold") {
                // Test-only output: the sample recordings are public domain audiobook text.
                Log.i("PitcrewBench", "TEXT $id 0.wav: $shortText")
                Log.i("PitcrewBench", "TEXT $id 1.wav: $longText")
                val shortWer = WordMatch.wordErrorRate(shortReference, shortText)
                val longWer = WordMatch.wordErrorRate(longReference, longText)
                Log.i("PitcrewBench", "BENCH wer   | $id | 0.wav=${"%.3f".format(shortWer)} 1.wav=${"%.3f".format(longWer)}")
                val heard = WordMatch.words(shortText)
                val missing = keyWords.filter { it !in heard }
                assertTrue("$id missed key words $missing in: $shortText", missing.size <= 1)
                assertTrue("$id WER on 0.wav was $shortWer: $shortText", shortWer <= maxWer)
                assertTrue("$id WER on 1.wav was $longWer: $longText", longWer <= maxWer)
            }
        }
    }
}
