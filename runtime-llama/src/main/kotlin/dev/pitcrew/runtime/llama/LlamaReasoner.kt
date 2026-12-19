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
 * [generate] start straight away. Calls are served one at a time, each answering from the prompt alone.
 * [release] frees the model. The model files are not touched.
 *
 * **Prompt-prefix cache.** A prompt that starts with the same long text every time, such as the tool
 * declarations of a function-calling model, need not be read again. Pass that text as
 * [GenerationOptions.cachePrefix] to [generate], and optionally read it ahead with
 * [prepareFixedPrefix]. The model's KV cache then keeps the prefix after each call, and the next
 * call evaluates only the tokens after it. Everything after the prefix is removed from the cache
 * when a call ends, even when it is cancelled, so replies never depend on earlier calls. A call with
 * a different prefix, no prefix, or [chat] discards what was kept. The match is made on token ids, so
 * a prefix that changes at all reuses only the part before the change.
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

    // What the native KV cache holds, and the last tokenised cachePrefix. Both are guarded by `lock`.
    private val cache = PrefixCache()
    private var lastPrefixText: String? = null
    private var lastPrefixTokens: IntArray = IntArray(0)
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
            Prompt(NativeLlama.tokenize(model, prompt, addSpecial = true), prefix = null)
        }
    }

    override fun generate(prompt: String, options: GenerationOptions): Flow<String> {
        require(prompt.isNotEmpty()) { "prompt must not be empty" }
        // The prompt is used as written, including its own BOS if the model wants one.
        return stream(options, renderSpecial = true) { model ->
            Prompt(tokenize(model, prompt), prefix = prefixTokens(model, prompt, options.cachePrefix))
        }
    }

    /**
     * Reads [prefix] into the KV cache now and keeps it there, so that the next [generate] call with
     * the same [GenerationOptions.cachePrefix] starts from it. Does nothing if it is already cached.
     * Takes as long as evaluating the prefix, about a second for a few hundred tokens on a phone.
     * Cancelling the caller stops it early; what was read so far is kept for the next attempt.
     */
    override suspend fun prepareFixedPrefix(prefix: String) {
        require(prefix.isNotEmpty()) { "prefix must not be empty" }
        stream(GenerationOptions(maxTokens = 1, greedy = true), renderSpecial = true, prefillOnly = true) { model ->
            val tokens = tokenize(model, prefix)
            Prompt(tokens, prefix = tokens)
        }.collect { }
    }

    /** Frees the model and aborts any generation in flight. Blocks briefly until native code lets go. */
    override fun release() {
        running.forEach { it.cancel() }
        lock.withLock { freeModel() }
    }

    /** A tokenised prompt, and the leading [prefix] tokens of it to keep cached afterwards, if any. */
    private class Prompt(val tokens: IntArray, val prefix: IntArray?)

    /** Callers hold [lock]. Prompt text is used as written: no BOS is added, special tokens are read. */
    private fun tokenize(model: Long, text: String): IntArray =
        NativeLlama.tokenize(model, text.toByteArray(Charsets.UTF_8), addSpecial = false)

    /** Callers hold [lock]. Tokens of [cachePrefix] when it is an exact start of [prompt], else null. */
    private fun prefixTokens(model: Long, prompt: String, cachePrefix: String?): IntArray? {
        if (cachePrefix == null || !prompt.startsWith(cachePrefix)) return null
        if (cachePrefix != lastPrefixText) {
            lastPrefixTokens = tokenize(model, cachePrefix)
            lastPrefixText = cachePrefix
        }
        return lastPrefixTokens
    }

    /** With [prefillOnly], the call reads the prompt into the cache and samples nothing. */
    private fun stream(
        options: GenerationOptions,
        renderSpecial: Boolean,
        prefillOnly: Boolean = false,
        prepare: (model: Long) -> Prompt,
    ): Flow<String> = channelFlow {
        val sampling = options.toNativeSampling().let { if (prefillOnly) it.copy(maxTokens = 0) else it }
        val cancel = CancelFlag()
        running += cancel
        try {
            val work = async(dispatcher) {
                lock.withLock {
                    check(handle != 0L) { "No model is loaded. Call load() first." }
                    val prompt = prepare(handle)
                    if (prefillOnly && cache.covers(prompt.tokens)) return@withLock null
                    val plan = cache.plan(prompt.tokens, prompt.prefix)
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
                    val raw = try {
                        NativeLlama.generate(
                            handle, prompt.tokens, plan.keep, plan.retain, renderSpecial,
                            sampling.maxTokens, sampling.temperature, sampling.topP, sampling.minP,
                            sampling.seed, sampling.greedy, cancel.nativeHandle,
                            object : TokenSink {
                                override fun onPiece(bytes: ByteArray): Boolean = emit(assembler.append(bytes))
                            },
                        )
                    } catch (e: Throwable) {
                        cache.reset() // the native side empties its cache on errors
                        throw e
                    }
                    cache.record(prompt.tokens, raw[6].toInt())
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
            reusedTokens = raw[5].toInt(),
        )
    }

    /** Callers hold [lock]. */
    private fun freeModel() {
        if (handle != 0L) {
            NativeLlama.free(handle)
            handle = 0L
        }
        cache.reset()
        lastPrefixText = null
        lastPrefixTokens = IntArray(0)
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
        "prompt=$promptTokens reused=$reusedTokens gen=$generatedTokens prefill=${"%.0f".format(prefillTokensPerSecond)} tok/s " +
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
