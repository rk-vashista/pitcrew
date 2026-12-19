package dev.pitcrew.app.benchmark

import android.content.Context
import dev.pitcrew.core.ChatMessage
import dev.pitcrew.core.GenerationOptions
import dev.pitcrew.core.Role
import dev.pitcrew.runtime.llama.LlamaReasoner
import dev.pitcrew.runtime.sherpa.SherpaSpeaker
import dev.pitcrew.runtime.sherpa.SherpaTranscriber
import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.time.TimeSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/** What one run measured. See [BenchmarkResult] for which fields each slot fills. */
data class Measurement(
    val loadMs: Long,
    val audioSeconds: Double? = null,
    val transcribeMs: Double? = null,
    val promptTokens: Int? = null,
    val generatedTokens: Int? = null,
    val prefillMs: Double? = null,
    val decodeMs: Double? = null,
    val synthesizeMs: Double? = null,
)

/** Loads one model, times it and frees it again. */
interface BenchmarkEngine {
    /**
     * Measures the model in [modelDir] for [slot]. The model is released before this returns or throws,
     * and also when the caller is cancelled.
     */
    suspend fun measure(slot: BenchSlot, modelDir: File): Measurement
}

/** The prompt every thinker gets, so results compare. It asks for a reply longer than the 64-token limit. */
internal const val ThinkerPrompt = "Explain in simple words why the sky is blue."
internal const val ThinkerMaxTokens = 64
/** The sentence every voice speaks, so results compare. About ten seconds of speech at a normal rate. */
internal const val VoicePrompt =
    "Rahul says: where are you. Tell him I'm ten minutes away, stuck behind a bus on the ring road, and I will call when I park."
private const val SampleAsset = "benchmark/sample.wav"

/**
 * Runs the real runtimes: sherpa-onnx for the listener and the voice, llama.cpp for the thinker.
 *
 * - Listener: transcribes a bundled 6.6 s clip once to warm up, then again to time it.
 * - Thinker: generates at most 64 tokens greedily and reads the runtime's own prefill and decode timings.
 * - Voice: synthesises [VoicePrompt] once to warm up, then again to time it. Nothing is played, so the
 *   real-time factor is the speed of the voice alone, not of the speakers.
 */
class AndroidBenchmarkEngine(private val context: Context) : BenchmarkEngine {
    override suspend fun measure(slot: BenchSlot, modelDir: File): Measurement = when (slot) {
        BenchSlot.LISTENER -> measureListener(modelDir)
        BenchSlot.THINKER -> measureThinker(modelDir)
        BenchSlot.VOICE -> measureVoice(modelDir)
    }

    private suspend fun measureListener(modelDir: File): Measurement {
        val samples = context.assets.open(SampleAsset).use { readWav16kMono(it) }
        val transcriber = SherpaTranscriber()
        try {
            val loadMs = timed { transcriber.load(modelDir) }
            transcriber.transcribe(samples)
            val transcribeMs = timed { transcriber.transcribe(samples) }
            return Measurement(
                loadMs = loadMs,
                audioSeconds = samples.size / SAMPLE_RATE.toDouble(),
                transcribeMs = transcribeMs.toDouble(),
            )
        } finally {
            transcriber.release()
        }
    }

    private suspend fun measureThinker(modelDir: File): Measurement {
        val reasoner = LlamaReasoner(context)
        try {
            reasoner.load(modelDir)
            reasoner.chat(
                listOf(ChatMessage(Role.USER, ThinkerPrompt)),
                GenerationOptions(maxTokens = ThinkerMaxTokens, greedy = true),
            ).collect { }
            val stats = checkNotNull(reasoner.lastStats) { "The model produced no timings" }
            return Measurement(
                loadMs = stats.loadMs,
                promptTokens = stats.promptTokens,
                generatedTokens = stats.generatedTokens,
                prefillMs = stats.prefillMs,
                decodeMs = stats.decodeMs,
            )
        } finally {
            // release() waits for native code, and must also run when the run was cancelled.
            withContext(NonCancellable + Dispatchers.IO) { reasoner.release() }
        }
    }

    private suspend fun measureVoice(modelDir: File): Measurement {
        val speaker = SherpaSpeaker(context)
        try {
            val loadMs = timed { speaker.load(modelDir) }
            speaker.synthesize(VoicePrompt)
            val start = TimeSource.Monotonic.markNow()
            val speech = speaker.synthesize(VoicePrompt)
            val synthesizeMs = start.elapsedNow().inWholeNanoseconds / NANOS_PER_MILLI
            return Measurement(loadMs = loadMs, audioSeconds = speech.seconds.toDouble(), synthesizeMs = synthesizeMs)
        } finally {
            speaker.release()
        }
    }

    private suspend inline fun timed(block: () -> Unit): Long {
        val start = TimeSource.Monotonic.markNow()
        block()
        return start.elapsedNow().inWholeMilliseconds
    }
}

private const val NANOS_PER_MILLI = 1_000_000.0
private const val SAMPLE_RATE = 16_000
private const val WAV_HEADER_BYTES = 44

/**
 * Reads a 16 kHz, mono, 16-bit PCM WAV file into samples in -1..1. The benchmark clip is generated in
 * that format, so anything else is a packaging mistake and fails loudly.
 */
internal fun readWav16kMono(input: InputStream): FloatArray {
    val bytes = input.readBytes()
    val header = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
    require(bytes.size > WAV_HEADER_BYTES && String(bytes, 0, 4) == "RIFF" && String(bytes, 8, 4) == "WAVE") { "Not a WAV file" }
    var offset = 12
    var dataOffset = -1
    var dataLength = 0
    while (offset + 8 <= bytes.size) {
        val id = String(bytes, offset, 4)
        val length = header.getInt(offset + 4)
        if (id == "fmt ") {
            require(header.getShort(offset + 8).toInt() == 1) { "WAV is not PCM" }
            require(header.getShort(offset + 10).toInt() == 1) { "WAV is not mono" }
            require(header.getInt(offset + 12) == SAMPLE_RATE) { "WAV is not 16 kHz" }
            require(header.getShort(offset + 22).toInt() == 16) { "WAV is not 16-bit" }
        }
        if (id == "data") {
            dataOffset = offset + 8
            dataLength = minOf(length, bytes.size - dataOffset)
            break
        }
        offset += 8 + length + (length and 1)
    }
    require(dataOffset >= 0) { "WAV has no data chunk" }
    val samples = FloatArray(dataLength / 2)
    for (i in samples.indices) samples[i] = header.getShort(dataOffset + i * 2) / 32768f
    return samples
}
