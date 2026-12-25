package dev.pitcrew.runtime.sherpa

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith

/**
 * What the wake phrase's second opinion costs on the phone: Moonshine base and Parakeet loaded together, as in a session,
 * and each timed on bursts of the lengths the wake listener judges. It also shows that the current Parakeet archive (with
 * its weights in a separate file) loads here. Output goes to logcat, tag `PitcrewBench`, lines starting `WAKE2BENCH`.
 *
 * Push `moonshine-base-en`, `parakeet-tdt-0.6b-v2-int8` and `test_wavs/bench.wav` (read speech, 3 s or more), then run
 * with `-e class dev.pitcrew.runtime.sherpa.SecondOpinionBenchTest`.
 */
@RunWith(AndroidJUnit4::class)
class SecondOpinionBenchTest {
    @Test
    fun benchmarkSecondOpinion() = runBlocking {
        val threads = InstrumentationRegistry.getArguments().getString("threads")?.toInt() ?: SherpaTranscriber.DEFAULT_THREADS
        val clip = TestFiles.wav("bench.wav")
        val bursts = listOf(1.0f, 1.8f, 2.8f).map { it to clip.copyOfRange(0, minOf(clip.size, (it * 16_000).toInt())) }
        val wake = SherpaTranscriber(numThreads = threads)
        val main = SherpaTranscriber(numThreads = threads)
        try {
            for ((name, transcriber, id) in listOf(Triple("moonshine", wake, "moonshine-base-en"), Triple("parakeet", main, "parakeet-tdt-0.6b-v2-int8"))) {
                val before = rssMb()
                val (_, loadMs) = Bench.timed { transcriber.load(TestFiles.modelDir(id)) }
                // Without bpe.vocab the transcriber decodes greedily, and these times would not be the app's.
                val mode = if (File(TestFiles.modelDir(id), "bpe.vocab").isFile) "beam+hotwords" else "greedy"
                Log.i(TAG, "WAKE2BENCH load $name decode=$mode threads=$threads ms=$loadMs rss_added_mb=${rssMb() - before}")
                for ((seconds, pcm) in bursts) {
                    val times = (1..7).map { Bench.timed { transcriber.transcribe(pcm) }.second }.sorted()
                    Log.i(TAG, "WAKE2BENCH decode $name burst_s=$seconds median_ms=${times[times.size / 2]} max_ms=${times.last()}")
                }
            }
            Log.i(TAG, "WAKE2BENCH both loaded rss_mb=${rssMb()}")
        } finally {
            wake.release()
            main.release()
        }
    }

    private fun rssMb(): Int = File("/proc/self/status").readLines().first { it.startsWith("VmRSS") }.filter { it.isDigit() }.toInt() / 1024

    private companion object {
        const val TAG = "PitcrewBench"
    }
}
