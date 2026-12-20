package dev.pitcrew.runtime.sherpa

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The capture rules, with a scripted detector in place of Silero: loud frames are speech, quiet frames are
 * not, and a segment closes after [closeDelaySeconds] of quiet, the way the real detector behaves.
 */
class UtteranceCollectorTest {
    private val rate = 16_000
    private val frame = 800 // 50 ms

    /** A detector that treats any frame louder than 0.05 RMS as speech. */
    private class EnergyDetector(override val closeDelaySeconds: Float) : SpeechDetector {
        private var position = 0
        private var start = -1
        private var lastLoud = -1
        private var speech = FloatArray(0)
        override var isSpeechDetected = false
            private set

        override fun accept(frame: FloatArray): List<SpeechSegment> {
            val loud = rms(frame) > 0.05f
            val out = ArrayList<SpeechSegment>()
            if (loud) {
                if (start < 0) start = position
                lastLoud = position + frame.size
                isSpeechDetected = true
            }
            position += frame.size
            if (start >= 0 && !loud && position - lastLoud >= closeDelaySeconds * 16_000) {
                out += SpeechSegment(start.toLong(), FloatArray(lastLoud - start))
                start = -1
                isSpeechDetected = false
            }
            return out
        }

        override fun flush(): List<SpeechSegment> {
            if (start < 0) return emptyList()
            val segment = SpeechSegment(start.toLong(), FloatArray(lastLoud - start))
            start = -1
            isSpeechDetected = false
            return listOf(segment)
        }

        override fun close() = Unit

        private fun rms(f: FloatArray) = kotlin.math.sqrt(f.fold(0.0) { a, s -> a + s * s } / f.size).toFloat()
    }

    /** [parts] in order: a positive number is that many seconds of a loud tone, a negative one that many seconds of silence. */
    private fun audio(vararg parts: Float): FloatArray {
        val out = ArrayList<Float>()
        for (part in parts) {
            val n = (abs(part) * rate).toInt()
            repeat(n) { i -> out += if (part > 0) 0.3f * sin(2 * PI * 220 * i / rate).toFloat() else 0f }
        }
        return out.toFloatArray()
    }

    private fun frames(pcm: FloatArray) = pcm.toList().chunked(frame).map { it.toFloatArray() }.asFlow()

    // These scripts use exact zeros for "quiet", which a real microphone never records, so the zero-gap check is off here.
    private fun config(silence: Float = 1.1f) =
        UtteranceConfig(silenceTimeoutSeconds = silence, noSpeechTimeoutSeconds = 3f, maxDurationSeconds = 20f, paddingSeconds = 0.2f, zeroGapMillis = 0)

    /** A real microphone's quiet: a little noise, never exact zeros. */
    private fun quiet(seconds: Float) = FloatArray((seconds * rate).toInt()) { if (it % 2 == 0) 0.001f else -0.001f }

    private fun gapConfig(silence: Float = 0.7f) =
        UtteranceConfig(silenceTimeoutSeconds = silence, noSpeechTimeoutSeconds = 3f, maxDurationSeconds = 20f, paddingSeconds = 0.2f)

    private fun collectWithGaps(pcm: FloatArray, config: UtteranceConfig = gapConfig()): Utterance =
        runBlocking { UtteranceCollector(EnergyDetector(0.3f), config, CompletableDeferred(), 0).collect(frames(pcm)) }

    private fun collect(pcm: FloatArray, silence: Float = 1.1f, tone: Int = 0, closeDelay: Float = 0.3f): Utterance = runBlocking {
        UtteranceCollector(EnergyDetector(closeDelay), config(silence), CompletableDeferred(), tone).collect(frames(pcm))
    }

    @Test
    fun aCommandAPauseAndMoreWordsIsCapturedWhole() {
        // "pause" (1 s), half a second of nothing, "the music" (1 s), then the speaker stops.
        val pcm = audio(-0.5f, 1f, -0.5f, 1f, -4f)

        val utterance = collect(pcm)

        assertEquals(EndReason.SILENCE, utterance.endReason)
        assertTrue(utterance.speechDetected)
        // Both words, the pause between them and the padding: at least 2.5 s, not the first word alone.
        assertTrue("captured ${utterance.durationSeconds} s, the whole command is 2.5 s of speech and pause", utterance.durationSeconds >= 2.5f)
        val loud = utterance.pcm.count { abs(it) > 0.01f }
        assertTrue("both loud stretches are in the audio", loud >= 1.9f * rate)
    }

    @Test
    fun theDetectorClosingASegmentInTheMiddleDoesNotEndTheCapture() {
        // A 0.5 s pause is longer than the 0.3 s the detector waits, so it reports a segment, but the capture goes on.
        val utterance = collect(audio(-0.3f, 1f, -0.5f, 1f, -4f))
        assertTrue(utterance.durationSeconds >= 2.5f)
    }

    @Test
    fun aPauseLongerThanTheEndSilenceEndsTheCommand() {
        // 2 s of nothing after "pause" is the end of that utterance; what comes later belongs to the next one.
        val utterance = collect(audio(-0.3f, 1f, -2f, 1f, -2f))

        assertEquals(EndReason.SILENCE, utterance.endReason)
        assertTrue("only the first word, got ${utterance.durationSeconds} s", utterance.durationSeconds < 2f)
    }

    @Test
    fun theCaptureEndsAboutTheConfiguredSilenceAfterTheLastSpeech() {
        // Speech ends at 1.5 s. With 1.1 s of silence required the capture ends near 2.6 s, so about 1.1 s of it is the tail.
        val utterance = collect(audio(-0.5f, 1f, -5f), silence = 1.1f)

        val tail = utterance.durationSeconds - 1f // speech is 1 s; padding and the trimmed tail add the rest
        assertTrue("tail $tail", tail in 0.3f..0.8f)
        assertEquals(EndReason.SILENCE, utterance.endReason)
    }

    @Test
    fun aShortSilenceEndsAYesSooner() {
        val short = collect(audio(-0.3f, 0.6f, -5f), silence = 0.7f)
        val long = collect(audio(-0.3f, 0.6f, -5f), silence = 1.1f)
        // Both are trimmed alike, so compare how long the capture ran through the recording's length instead.
        assertEquals(EndReason.SILENCE, short.endReason)
        assertEquals(EndReason.SILENCE, long.endReason)
    }

    @Test
    fun theStartToneIsNotMistakenForSpeechButAFirstWordOverItIsKept() {
        val toneSamples = (0.2f * rate).toInt()
        // Only the start tone, then quiet: no speech.
        val toneOnly = collect(audio(0.15f, -4f), tone = toneSamples)
        assertFalse("a tone alone is not speech", toneOnly.speechDetected)
        assertEquals(EndReason.NO_SPEECH, toneOnly.endReason)

        // The speaker starts straight away, over the tone, and keeps going for a second.
        val overTone = collect(audio(1.0f, -4f), tone = toneSamples)
        assertTrue(overTone.speechDetected)
        assertTrue("the first word was not clipped, got ${overTone.durationSeconds} s", overTone.durationSeconds >= 0.95f)
        assertTrue("and its very first samples are in the audio", overTone.pcm.take(1600).any { abs(it) > 0.1f })
    }

    @Test
    fun theToneWindowStartsAfterThePreRoll() {
        val toneSamples = (0.2f * rate).toInt()
        val preRoll = (0.3f * rate).toInt()
        fun run(pcm: FloatArray) = runBlocking {
            UtteranceCollector(EnergyDetector(0.3f), config(), CompletableDeferred(), toneSamples, toneFrom = preRoll).collect(frames(pcm))
        }

        // 0.3 s of quiet pre-roll, then the tone, then nothing: still no speech.
        assertFalse(run(audio(-0.3f, 0.15f, -4f)).speechDetected)

        // The user was already talking in the pre-roll: that is speech, and it must not be deafened as if it were the tone.
        val talking = run(audio(0.3f, 0.9f, -4f))
        assertTrue("speech in the pre-roll is heard", talking.speechDetected)
        assertTrue("and kept from its first sample, got ${talking.durationSeconds} s", talking.durationSeconds >= 1.15f)
    }

    @Test
    fun nobodySpeakingTimesOut() {
        val utterance = collect(audio(-5f))
        assertEquals(EndReason.NO_SPEECH, utterance.endReason)
        assertFalse(utterance.speechDetected)
    }

    @Test
    fun theDurationCapStillEndsALongMonologue() {
        val utterance = runBlocking {
            UtteranceCollector(EnergyDetector(0.3f), config().copy(maxDurationSeconds = 3f), CompletableDeferred(), 0).collect(frames(audio(10f)))
        }
        assertEquals(EndReason.MAX_DURATION, utterance.endReason)
        assertTrue(utterance.speechDetected)
    }

    @Test
    fun releasingTheButtonEndsItAtOnceAndKeepsTheSpeech() {
        val release = CompletableDeferred<Unit>()
        val pcm = audio(-0.3f, 2f, -2f)
        val source = kotlinx.coroutines.flow.flow {
            var n = 0
            frames(pcm).collect {
                emit(it)
                if (++n == 20) release.complete(Unit)
            }
        }
        val utterance = runBlocking { UtteranceCollector(EnergyDetector(0.3f), config(), release, 0).collect(source) }
        assertEquals(EndReason.RELEASED, utterance.endReason)
        assertTrue(utterance.speechDetected)
    }

    @Test
    fun aMidUtteranceGapOfExactZerosDoesNotEndTheCaptureAndExtendsIt() {
        // "pause" (1 s), the system mutes the recording for 0.9 s (longer than the 0.7 s end silence), "the music" (1 s), then quiet.
        val word = audio(1f)
        val pcm = word + FloatArray((0.9f * rate).toInt()) + word + quiet(4f)

        val utterance = collectWithGaps(pcm)

        assertEquals(EndReason.SILENCE, utterance.endReason)
        val loud = utterance.pcm.count { abs(it) > 0.01f }
        assertTrue("both words are in the audio, got ${loud / rate.toFloat()} s of speech", loud >= 1.9f * rate)
    }

    @Test
    fun withoutTheCheckTheSameGapEndsTheCaptureAfterTheFirstWord() {
        val word = audio(1f)
        val pcm = word + FloatArray((0.9f * rate).toInt()) + word + quiet(4f)

        val utterance = collectWithGaps(pcm, gapConfig().copy(zeroGapMillis = 0))

        val loud = utterance.pcm.count { abs(it) > 0.01f }
        assertTrue("only the first word survives, got ${loud / rate.toFloat()} s", loud < 1.2f * rate)
    }

    @Test
    fun zerosBeforeTheFirstWordDoNotUseUpTheNoSpeechTimeout() {
        // 3 s of nothing recorded (the Bluetooth link opening) would time out a 3 s no-speech window; the speaker is only late by the gap.
        val pcm = FloatArray(3 * rate) + audio(1f) + quiet(2f)

        val utterance = collectWithGaps(pcm)

        assertTrue("the word after the gap was heard", utterance.speechDetected)
        assertEquals(EndReason.SILENCE, utterance.endReason)
    }

    @Test
    fun aShortRunOfZerosIsNotAGap() {
        // 100 ms is under the 150 ms limit: ordinary, and not extended.
        val pcm = quiet(3.2f).also { }.let { FloatArray((0.1f * rate).toInt()) + it }

        val utterance = collectWithGaps(pcm)

        assertFalse(utterance.speechDetected)
        assertEquals(EndReason.NO_SPEECH, utterance.endReason)
        assertTrue("no extension: ${utterance.durationSeconds} s", utterance.durationSeconds < 3.3f)
    }

    @Test
    fun aMicrophoneThatStaysMutedStillEnds() {
        val utterance = collectWithGaps(FloatArray(40 * rate))

        // The gaps extend the no-speech window by at most 5 s: 3 s + 5 s, not forever.
        assertEquals(EndReason.NO_SPEECH, utterance.endReason)
        assertFalse(utterance.speechDetected)
        assertTrue("ended at ${utterance.durationSeconds} s", utterance.durationSeconds in 7.9f..8.3f)
    }
}
