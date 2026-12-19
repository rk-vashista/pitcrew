package dev.pitcrew.runtime.llama

import android.content.Context
import android.content.pm.ApplicationInfo
import android.util.Log
import dev.pitcrew.core.ChatMessage
import dev.pitcrew.core.GenerationOptions
import dev.pitcrew.core.Reasoner
import dev.pitcrew.core.Role
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlin.time.TimeSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.withContext

/**
 * A [Reasoner] that runs a GGUF model on-device with llama.cpp.
 *
 * [load] maps the single `.gguf` file in the model directory and keeps it resident, so [chat] and
 * [generate] start straight away. Calls are served one at a time, each from an empty context.
 * [release] frees the model. The model files are not touched.
 *
 * Prompts and replies are never logged. Only sizes and timings are, and only in debuggable builds.
 *
 * The app must be packaged with `packaging.jniLibs.useLegacyPackaging = true` so that ggml's CPU
 * backends exist as files in the native library directory.
 *
 * @param context any context, used for the native library directory.
 * @param config how the model is loaded, see [LlamaConfig].
 * @param onStats called on a background thread after every generation, see also [lastStats].
 */
public class LlamaReasoner(
    context: Context,
    private val config: LlamaConfig = LlamaConfig(),
    private val onStats: ((LlamaStats) -> Unit)? = null,
) : Reasoner {
    private val nativeLibDir: String = context.applicationInfo.nativeLibraryDir
    private val debuggable: Boolean = context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0

    // Guards `handle`. Every native call on the model runs under it, so release() cannot free the
    // model while a generation is using it.
    private val lock = ReentrantLock()
    private var handle: Long = 0L
    private var loadMs: Long = 0L
    private val running: MutableSet<CancelFlag> = ConcurrentHashMap.newKeySet()

    @OptIn(ExperimentalCoroutinesApi::class)
    private val dispatcher = Dispatchers.IO.limitedParallelism(1)

    @Volatile
    private var latestStats: LlamaStats? = null

    /** Timings of the most recent generation, or null before the first one. */
    public val lastStats: LlamaStats?
        get() = latestStats

    /** The CPU features ggml picked for this phone, for example `NEON = 1 | MATMUL_INT8 = 1`. Needs [load]. */
    public val systemInfo: String
        get() = NativeLlama.systemInfo()

    /**
     * Loads the only `.gguf` file in [modelDir], replacing any loaded model.
     *
     * @throws LlamaException if there is not exactly one model file or it fails to load, for
     *   example when the phone is out of memory.
     */
    override suspend fun load(modelDir: File) {
        val file = findModelFile(modelDir)
        withContext(dispatcher) {
            NativeLlama.init(nativeLibDir, debuggable)
            lock.withLock {
                freeModel()
                val start = TimeSource.Monotonic.markNow()
                handle = NativeLlama.load(
                    file.path.toByteArray(Charsets.UTF_8),
                    config.contextSize,
                    config.batchSize,
                    config.threads,
                    config.useMmap,
                )
                loadMs = start.elapsedNow().inWholeMilliseconds
            }
        }
        if (debuggable) Log.i(TAG, "Loaded ${file.name} (${file.length() shr 20} MiB) in $loadMs ms")
    }

    override fun chat(messages: List<ChatMessage>, options: GenerationOptions): Flow<String> {
        require(messages.isNotEmpty()) { "messages must not be empty" }
        return stream(options, renderSpecial = false) { model ->
            val prompt = NativeLlama.applyChatTemplate(
                model,
                Array(messages.size) { messages[it].role.templateName },
                Array(messages.size) { messages[it].content.toByteArray(Charsets.UTF_8) },
            )
            Prompt(prompt, addSpecial = true)
        }
    }

    override fun generate(prompt: String, options: GenerationOptions): Flow<String> {
        require(prompt.isNotEmpty()) { "prompt must not be empty" }
        // The prompt is used as written, including its own BOS if the model wants one.
        return stream(options, renderSpecial = true) { Prompt(prompt.toByteArray(Charsets.UTF_8), addSpecial = false) }
    }

    /** Frees the model and aborts any generation in flight. Blocks briefly until native code lets go. */
    override fun release() {
        running.forEach { it.cancel() }
        lock.withLock { freeModel() }
    }

    private class Prompt(val bytes: ByteArray, val addSpecial: Boolean)

    private fun stream(
        options: GenerationOptions,
        renderSpecial: Boolean,
        prepare: (model: Long) -> Prompt,
    ): Flow<String> = channelFlow {
        val sampling = options.toNativeSampling()
        val cancel = CancelFlag()
        running += cancel
        try {
            val work = async(dispatcher) {
                lock.withLock {
                    check(handle != 0L) { "No model is loaded. Call load() first." }
                    val prompt = prepare(handle)
                    val assembler = Utf8ChunkAssembler()
                    val stop = StopFilter(options.stop)
                    var stopped = false
                    // Returns false to end generation, for a stop string or a gone collector.
                    fun emit(text: String): Boolean {
                        val result = stop.push(text)
                        if (result.emit.isNotEmpty() && trySend(result.emit).isClosed) return false
                        stopped = result.stopped
                        return !result.stopped
                    }
                    val raw = NativeLlama.generate(
                        handle, prompt.bytes, prompt.addSpecial, renderSpecial,
                        sampling.maxTokens, sampling.temperature, sampling.topP, sampling.minP,
                        sampling.seed, sampling.greedy, cancel.nativeHandle,
                        object : TokenSink {
                            override fun onPiece(bytes: ByteArray): Boolean = emit(assembler.append(bytes))
                        },
                    )
                    if (!stopped) {
                        emit(assembler.flush())
                        if (!stopped) trySend(stop.flush())
                    }
                    toStats(raw, stopped).also { record(it) }
                }
            }
            try {
                work.await()
            } catch (e: CancellationException) {
                // The collector went away. Raise the flag that the native loop polls once per
                // token, and inside long prompt evaluations, so that the blocked thread returns.
                cancel.cancel()
                // The flag must outlive the native call that polls it.
                withContext(NonCancellable) { work.join() }
                throw e
            }
        } finally {
            running -= cancel
            cancel.close()
        }
    }.buffer(Channel.UNLIMITED)

    private fun record(stats: LlamaStats) {
        latestStats = stats
        onStats?.invoke(stats)
        if (debuggable) Log.i(TAG, stats.summary())
    }

    private fun toStats(raw: DoubleArray, stopped: Boolean): LlamaStats {
        val reason = when (raw[4].toInt()) {
            0 -> FinishReason.END_OF_TEXT
            1 -> FinishReason.LENGTH
            // The sink ends generation for a stop string, or because the collector went away.
            2 -> if (stopped) FinishReason.STOP_STRING else FinishReason.CANCELLED
            3 -> FinishReason.CANCELLED
            else -> FinishReason.CONTEXT_FULL
        }
        return LlamaStats(
            promptTokens = raw[0].toInt(),
            generatedTokens = raw[1].toInt(),
            prefillMs = raw[2],
            decodeMs = raw[3],
            loadMs = loadMs,
            finishReason = reason,
        )
    }

    /** Callers hold [lock]. */
    private fun freeModel() {
        if (handle != 0L) {
            NativeLlama.free(handle)
            handle = 0L
        }
    }

    private fun findModelFile(modelDir: File): File {
        val files = modelDir.listFiles { file -> file.isFile && file.extension.equals("gguf", ignoreCase = true) }
            ?: throw LlamaException("Model directory '${modelDir.path}' does not exist or is not readable")
        return when (files.size) {
            1 -> files.single()
            0 -> throw LlamaException("No .gguf model file in '${modelDir.path}'")
            else -> throw LlamaException(
                "Expected one .gguf model file in '${modelDir.path}' but found ${files.size}: " +
                    files.joinToString { it.name },
            )
        }
    }

    private fun LlamaStats.summary(): String =
        "prompt=$promptTokens gen=$generatedTokens prefill=${"%.0f".format(prefillTokensPerSecond)} tok/s " +
            "decode=${"%.1f".format(decodeTokensPerSecond)} tok/s finish=$finishReason"

    private companion object {
        const val TAG = "PitcrewLlama"
    }
}

private val Role.templateName: String
    get() = when (this) {
        Role.SYSTEM -> "system"
        Role.USER -> "user"
        Role.ASSISTANT -> "assistant"
    }
