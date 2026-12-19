package dev.pitcrew.runtime.llama

import android.content.Context
import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import dev.pitcrew.core.ChatMessage
import dev.pitcrew.core.GenerationOptions
import dev.pitcrew.core.Reasoner
import java.io.File
import kotlinx.coroutines.flow.toList
import org.junit.Assert.assertTrue

/**
 * Models are too big for the APK. Push them before running, for example
 * `adb push functiongemma-270m-it-Q4_K_M.gguf /sdcard/Android/data/dev.pitcrew.runtime.llama.test/files/models/<id>/`.
 */
internal object LlamaTestSupport {
    const val BENCH_TAG = "LlamaBench"

    val context: Context get() = InstrumentationRegistry.getInstrumentation().context

    fun modelDir(id: String): File {
        val dir = File(requireNotNull(context.getExternalFilesDir("models")) { "no external files dir" }, id)
        assertTrue(
            "Model '$id' is not on the device. Push its .gguf to ${dir.path}",
            dir.listFiles { f -> f.extension == "gguf" }?.isNotEmpty() == true,
        )
        return dir
    }

    /** Peak and current resident memory of this process, from /proc/self/status. */
    fun memory(): String {
        val lines = File("/proc/self/status").readLines()
        fun kb(key: String) = lines.first { it.startsWith(key) }.filter { it.isDigit() }.toLong() / 1024
        return "peakRssMb=${kb("VmHWM")} rssMb=${kb("VmRSS")}"
    }

    fun logStats(label: String, stats: LlamaStats) {
        Log.i(
            BENCH_TAG,
            "$label load=${stats.loadMs}ms prompt=${stats.promptTokens}tok " +
                "prefill=${"%.1f".format(stats.prefillTokensPerSecond)}tok/s (${"%.0f".format(stats.prefillMs)}ms) " +
                "generated=${stats.generatedTokens}tok decode=${"%.1f".format(stats.decodeTokensPerSecond)}tok/s " +
                "(${"%.0f".format(stats.decodeMs)}ms) finish=${stats.finishReason} ${memory()}",
        )
    }

    suspend fun Reasoner.chatText(messages: List<ChatMessage>, options: GenerationOptions): String =
        chat(messages, options).toList().joinToString("")

    suspend fun Reasoner.generateText(prompt: String, options: GenerationOptions): String =
        generate(prompt, options).toList().joinToString("")
}
