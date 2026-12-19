package dev.pitcrew.runtime.sherpa

import android.content.Context
import dev.pitcrew.core.log.PitcrewLog
import com.k2fsa.sherpa.onnx.GenerationConfig
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import dev.pitcrew.core.Speaker
import java.io.File
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Text to speech with a Piper voice running in sherpa-onnx.
 *
 * Speech is generated sentence by sentence and played while the next sentence is still being
 * generated, so the first words start quickly. While speaking it holds transient audio focus
 * that lets other audio duck, and it gives focus back afterwards. Inference runs on
 * [Dispatchers.Default]; playback is non-blocking. The caller must be visible or running a
 * foreground service, otherwise Android 15+ refuses focus and Android 17 mutes the output.
 *
 * @param context any context; only the application context is kept.
 * @param speed speaking rate, 1.0 is normal.
 * @param numThreads threads used by the voice model.
 */
public class SherpaSpeaker(
    context: Context,
    private val speed: Float = 1.0f,
    private val numThreads: Int = DEFAULT_THREADS,
) : Speaker {
    private val appContext = context.applicationContext
    private val voice = AtomicReference<LoadedVoice?>(null)
    private val loadLock = Mutex()
    private val speakLock = Mutex()
    private val current = AtomicReference<PcmPlayer?>(null)
    private val focus = SpeechAudioFocus(appContext) { stop() }

    /** Output volume of the audio track, `0..1`. Device tests set 0 to run the playback path silently. */
    @Volatile
    public var playbackVolume: Float = 1f

    /** Mono float PCM as produced by the voice. */
    public class Pcm(public val samples: FloatArray, public val sampleRate: Int) {
        public val seconds: Float get() = samples.size / sampleRate.toFloat()

        /** The samples at 16 kHz, resampled by linear interpolation, ready to feed a transcriber or the wake word. */
        public fun at16k(): FloatArray {
            if (sampleRate == 16_000) return samples
            val out = FloatArray((samples.size.toLong() * 16_000 / sampleRate).toInt())
            val ratio = sampleRate / 16_000.0
            for (i in out.indices) {
                val x = i * ratio
                val i0 = x.toInt().coerceAtMost(samples.size - 1)
                val i1 = (i0 + 1).coerceAtMost(samples.size - 1)
                val f = (x - i0).toFloat()
                out[i] = samples[i0] * (1 - f) + samples[i1] * f
            }
            return out
        }
    }

    private class LoadedVoice(val tts: NativeResource<OfflineTts>, val language: String, val usesPhonemizer: Boolean)

    override suspend fun load(modelDir: File) {
        withContext(Dispatchers.Default) {
            loadLock.withLock {
                val files = PiperVoiceFiles.detect(modelDir)
                val started = System.nanoTime()
                val tts = OfflineTts(config = ttsConfig(files))
                val language = tts.lang().ifEmpty { "en-us" }
                files.espeakData?.let(PiperPhonemizer::initialize)
                PitcrewLog.i(TAG, "Loaded voice in ${(System.nanoTime() - started) / 1_000_000} ms")
                val loaded = LoadedVoice(NativeResource(tts, OfflineTts::release), language, files.espeakData != null)
                voice.getAndSet(loaded)?.tts?.close()
            }
        }
    }

    override suspend fun speak(text: String) {
        val spoken = text.trim()
        if (spoken.isEmpty()) return
        speakLock.withLock {
            val loaded = checkNotNull(voice.get()) { "Call load() before speak()" }
            focus.request()
            try {
                play(loaded, spoken)
            } finally {
                focus.abandon()
            }
        }
    }

    override fun stop() {
        current.get()?.stop()
    }

    override fun release() {
        stop()
        voice.getAndSet(null)?.tts?.close()
    }

    private suspend fun play(loaded: LoadedVoice, text: String) = coroutineScope {
        val job = currentCoroutineContext()[Job]!!
        val sampleRate = loaded.tts.use { it.sampleRate() }
        val player = PcmPlayer(sampleRate, SpeechAudioFocus.ATTRIBUTES, playbackVolume)
        current.set(player)
        val chunks = Channel<FloatArray>(Channel.UNLIMITED)
        val playback = launch(Dispatchers.IO) {
            for (chunk in chunks) player.write(chunk)
            player.awaitFinished()
        }
        try {
            withContext(Dispatchers.Default) {
                loaded.tts.use { tts ->
                    val request = request(loaded, text)
                    tts.generateWithConfigAndCallback(request.text, request.config) { samples ->
                        if (job.isActive && !player.isStopped && chunks.trySend(samples).isSuccess) CONTINUE else STOP
                    }
                }
            }
        } finally {
            withContext(NonCancellable) {
                chunks.close()
                if (!job.isActive) player.stop()
                // Waits for the queued audio to be heard, unless stop() or cancellation cut it short.
                playback.join()
                current.compareAndSet(player, null)
                player.release()
            }
        }
    }

    /** Generates the whole of [text] without playing it. Used to measure the voice and to make test audio. */
    public suspend fun synthesize(text: String): Pcm = withContext(Dispatchers.Default) {
        val loaded = checkNotNull(voice.get()) { "Call load() before synthesize()" }
        loaded.tts.use { tts ->
            val request = request(loaded, text.trim())
            val audio = tts.generateWithConfig(request.text, request.config)
            Pcm(audio.samples, audio.sampleRate)
        }
    }

    private class Request(val text: String, val config: GenerationConfig)

    /** Phonemizes [text] outside sherpa-onnx when the voice has espeak data, else passes it through. */
    private fun request(loaded: LoadedVoice, text: String): Request {
        val sentences = if (loaded.usesPhonemizer) PiperPhonemizer.phonemize(text, loaded.language) else null
        return Request(if (sentences == null) text else "", GenerationConfig(speed = speed, phonemeCodepoints = sentences))
    }

    private fun ttsConfig(files: PiperVoiceFiles) = OfflineTtsConfig(
        model = OfflineTtsModelConfig(
            vits = OfflineTtsVitsModelConfig(
                model = files.model.path,
                tokens = files.tokens.path,
                // Only used when the voice has no espeak-ng-data to phonemize with.
                lexicon = if (files.espeakData == null) files.lexicon?.path.orEmpty() else "",
            ),
            numThreads = numThreads,
            provider = "cpu",
        ),
        maxNumSentences = 1,
    )

    public companion object {
        /** Threads used by the voice model. */
        public const val DEFAULT_THREADS: Int = 2
        private const val CONTINUE = 1
        private const val STOP = 0
        private const val TAG = PitcrewLog.SPEECH
    }
}
