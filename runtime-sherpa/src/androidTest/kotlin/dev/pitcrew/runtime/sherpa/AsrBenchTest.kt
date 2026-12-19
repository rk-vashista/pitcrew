package dev.pitcrew.runtime.sherpa

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Measures a listener on the phone: load time, resident memory, and the time to turn 2 s, 4 s and
 * full-length clips of read speech into text, at several thread counts. Output goes to logcat, tag
 * `PitcrewBench`, lines starting `ASRBENCH`.
 *
 * Run with `-e models parakeet-tdt-0.6b-v2-int8,moonshine-base-en -e threads 2,3,4`. The clip is
 * `test_wavs/bench.wav` in the pushed model folder (any read speech of 7 s or more).
 */
@RunWith(AndroidJUnit4::class)
class AsrBenchTest {
    @Test
    fun benchmarkListeners() = runBlocking {
        val args = InstrumentationRegistry.getArguments()
        val ids = (args.getString("models") ?: "moonshine-base-en").split(',').filter { it.isNotBlank() }
        val threads = (args.getString("threads") ?: "4").split(',').map { it.trim().toInt() }
        val clip = TestFiles.wav(args.getString("clip") ?: "bench.wav")
        val seconds = clip.size / 16_000f
        fun slice(s: Float) = clip.copyOfRange(0, minOf(clip.size, (s * 16_000).toInt()))
        val clips = listOf("2s" to slice(2f), "4s" to slice(4f), "full-${"%.1f".format(seconds)}s" to clip)
        for (id in ids) for (n in threads) {
            val transcriber = SherpaTranscriber(numThreads = n)
            try {
                val rssBefore = rssMb()
                val (_, loadMs) = Bench.timed { transcriber.load(TestFiles.modelDir(id)) }
                val rssLoaded = rssMb()
                Log.i(TAG, "ASRBENCH $id threads=$n load_ms=$loadMs rss_before_mb=$rssBefore rss_loaded_mb=$rssLoaded temp_c=${tempC()}")
                // The first decode of a model is slow (allocations, caches); report it separately.
                val (firstText, firstMs) = Bench.timed { transcriber.transcribe(clips[1].second) }
                Log.i(TAG, "ASRBENCH $id threads=$n first_decode_4s_ms=$firstMs text=\"$firstText\"")
                for ((name, pcm) in clips) {
                    val times = (1..5).map { Bench.timed { transcriber.transcribe(pcm) }.second }.sorted()
                    val median = times[times.size / 2]
                    val audio = pcm.size / 16_000f
                    Log.i(
                        TAG,
                        "ASRBENCH $id threads=$n clip=$name audio_s=${"%.2f".format(audio)} median_ms=$median min_ms=${times.first()} max_ms=${times.last()} " +
                            "rtf=${"%.3f".format(median / 1000f / audio)} rss_mb=${rssMb()} temp_c=${tempC()}",
                    )
                }
            } finally {
                transcriber.release()
            }
        }
    }

    private fun rssMb(): Int = File("/proc/self/status").readLines().first { it.startsWith("VmRSS") }.filter { it.isDigit() }.toInt() / 1024

    private fun tempC(): Float {
        val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
        val intent: Intent? = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        return (intent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0) / 10f
    }

    private companion object {
        const val TAG = "PitcrewBench"
    }
}
