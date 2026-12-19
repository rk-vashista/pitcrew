package dev.pitcrew.runtime.sherpa

import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import java.io.File

/** A stretch of speech found by [SherpaVad]. [startSample] counts from the last [SherpaVad.reset]. */
internal class SpeechSegment(val startSample: Long, val samples: FloatArray) {
    val endSample: Long get() = startSample + samples.size
}

/**
 * What [UtteranceCollector] needs from a voice activity detector, so the capture logic runs in JVM tests
 * with a scripted one. [SherpaVad] is the real thing.
 */
internal interface SpeechDetector : AutoCloseable {
    /** True while speech has been heard and its segment has not been closed yet. */
    val isSpeechDetected: Boolean

    /**
     * How long after speech stops the detector keeps reporting speech before it closes the segment, in
     * seconds. That wait counts as silence when the collector decides the speaker has finished.
     */
    val closeDelaySeconds: Float

    /** Feeds [frame] and returns the segments completed by it, usually none. */
    fun accept(frame: FloatArray): List<SpeechSegment>

    /** Ends the stream: returns the segment still in progress, if any. */
    fun flush(): List<SpeechSegment>

    /** Forgets all audio and state so the detector can start a new stream. The default does nothing. */
    fun reset() {}
}

/** Tuning for [SherpaVad], with durations in seconds. */
internal data class VadSettings(
    val threshold: Float = 0.5f,
    val minSilenceSeconds: Float = 0.5f,
    val minSpeechSeconds: Float = 0.25f,
    val maxSpeechSeconds: Float = 28f,
    val numThreads: Int = 1,
)

/**
 * Silero voice activity detector. Feed 16 kHz mono frames of any length to [accept]; a
 * segment is returned once speech has been followed by [VadSettings.minSilenceSeconds] of
 * silence. Not thread safe: use it from one coroutine at a time.
 */
internal class SherpaVad(modelFile: File, private val settings: VadSettings = VadSettings()) : SpeechDetector {
    private val vad = Vad(
        config = VadModelConfig(
            sileroVadModelConfig = SileroVadModelConfig(
                model = modelFile.path,
                threshold = settings.threshold,
                minSilenceDuration = settings.minSilenceSeconds,
                minSpeechDuration = settings.minSpeechSeconds,
                windowSize = WINDOW_SIZE,
                maxSpeechDuration = settings.maxSpeechSeconds,
            ),
            sampleRate = SAMPLE_RATE,
            numThreads = settings.numThreads,
            provider = "cpu",
        ),
    )

    /** True while the latest audio contains speech that has not yet ended in a segment. */
    override val isSpeechDetected: Boolean get() = vad.isSpeechDetected()

    override val closeDelaySeconds: Float get() = settings.minSilenceSeconds

    override fun accept(frame: FloatArray): List<SpeechSegment> {
        vad.acceptWaveform(frame)
        return drain()
    }

    override fun flush(): List<SpeechSegment> {
        vad.flush()
        return drain()
    }

    /** Forgets all audio and state so the detector can start a new stream. */
    override fun reset() {
        vad.reset()
    }

    /** Runs [pcm] through the detector from the start and returns every speech segment. */
    fun detect(pcm: FloatArray, frameSize: Int = WINDOW_SIZE): List<SpeechSegment> {
        reset()
        val found = ArrayList<SpeechSegment>()
        var offset = 0
        while (offset < pcm.size) {
            val end = minOf(offset + frameSize, pcm.size)
            found += accept(pcm.copyOfRange(offset, end))
            offset = end
        }
        found += flush()
        return found
    }

    override fun close() {
        vad.release()
    }

    private fun drain(): List<SpeechSegment> {
        if (vad.empty()) return emptyList()
        val out = ArrayList<SpeechSegment>()
        while (!vad.empty()) {
            val segment = vad.front()
            out += SpeechSegment(segment.start, segment.samples)
            vad.pop()
        }
        return out
    }

    private companion object {
        const val SAMPLE_RATE = 16_000
        const val WINDOW_SIZE = 512
    }
}
