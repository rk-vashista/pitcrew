package dev.pitcrew.runtime.sherpa

import android.os.Process
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.pitcrew.core.Transcriber
import dev.pitcrew.core.wake.WakeMatcher
import java.io.File
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Measures the VAD-gated wake listener on the phone, with the real Silero detector and Moonshine base, in real time:
 * how long after the end of a phrase the wake fires (`WAKEBENCH latency`), the CPU it costs on silence and on
 * continuous speech (`WAKEBENCH cpu`), and whether speech that is not the phrase wakes it (`WAKEBENCH negative`).
 * Piper Amy says the phrases, which is a clean voice, not a person's: it checks the plumbing and the false-trigger
 * rate, not recall on an accent. Results go to logcat, tag `PitcrewBench`.
 *
 * Needs `moonshine-base-en`, `silero-vad`, `piper-en-us-amy-medium` and the test wavs pushed. If
 * `parakeet-tdt-0.6b-v2-int8` is pushed too it is the command transcriber, as in the app.
 */
@RunWith(AndroidJUnit4::class)
class WakeListenerBenchTest {
    private val rate = 16_000
    private val speaker = SherpaSpeaker(InstrumentationRegistry.getInstrumentation().targetContext).also { it.playbackVolume = 0f }
    private val moonshine = SherpaTranscriber()
    private var parakeet: SherpaTranscriber? = null
    private val vadModel: File get() = TestFiles.modelDir("silero-vad").resolve("silero_vad.onnx")

    @Before
    fun load() = runBlocking {
        moonshine.load(TestFiles.modelDir("moonshine-base-en"))
        speaker.load(TestFiles.modelDir("piper-en-us-amy-medium"))
        if (runCatching { TestFiles.modelDir("parakeet-tdt-0.6b-v2-int8") }.isSuccess) {
            parakeet = SherpaTranscriber().also { it.load(TestFiles.modelDir("parakeet-tdt-0.6b-v2-int8")) }
        }
    }

    @After
    fun tearDown() {
        moonshine.release()
        parakeet?.release()
        speaker.release()
    }

    private val commandModel: Transcriber get() = parakeet ?: moonshine

    private suspend fun say(text: String): FloatArray = speaker.synthesize(text).at16k()

    private fun listener(phrase: String, sensitivity: Float = 0.5f) =
        WakeListener.create(vadModel, moonshine, commandModel, WakeMatcher(phrase, sensitivity))

    /** [lead] s of silence, [speech], then [tail] s of silence, as 50 ms frames. */
    private fun frames(lead: Float, speech: FloatArray, tail: Float): List<FloatArray> {
        val pcm = FloatArray((lead * rate).toInt() + speech.size + (tail * rate).toInt())
        speech.copyInto(pcm, (lead * rate).toInt())
        return pcm.asList().chunked(800).map { it.toFloatArray() }
    }

    private class Outcome(val events: List<WakeEvent>, val firstEventMs: Long, val streamEndedMs: Long, val cpuMs: Long, val wallMs: Long, val stats: WakeStats)

    /** Plays [input] into a fresh listener at real-time speed. */
    private suspend fun play(phrase: String, input: List<FloatArray>, sensitivity: Float = 0.5f): Outcome {
        val listener = listener(phrase, sensitivity)
        val events = ArrayList<WakeEvent>()
        var firstAt = -1L
        val start = System.nanoTime()
        val cpuStart = Process.getElapsedCpuTime()
        try {
            listener.run(
                flow {
                    for (f in input) {
                        emit(f)
                        delay(50)
                    }
                },
                accepting = { true },
            ) { event ->
                if (firstAt < 0) firstAt = (System.nanoTime() - start) / 1_000_000
                events += event
            }
        } finally {
            listener.close()
        }
        val wall = (System.nanoTime() - start) / 1_000_000
        return Outcome(events, firstAt, wall, Process.getElapsedCpuTime() - cpuStart, wall, listener.stats)
    }

    @Test
    fun theUsersPhrasesWakeAndTheLatencyIsMeasured() = runBlocking {
        val cases = listOf(
            "Hey Pitcrew" to "Hey Pitcrew",
            "Hey Pitcrew" to "Hey Pit Crew",
            "OK Crew" to "OK Crew",
            "Hey Copilot" to "Hey Copilot",
            "Hey Pitcrew" to "Hey Pitcrew, pause the music.",
            "Hey Pitcrew" to "Hey Pitcrew, read my messages.",
        )
        for ((phrase, said) in cases) {
            val speech = say(said)
            val lead = 1f
            val outcome = play(phrase, frames(lead, speech, tail = 3f))
            val speechEndsMs = ((lead + speech.size / rate.toFloat()) * 1000).toLong()
            val event = outcome.events.firstOrNull()
            Log.i(
                TAG,
                "WAKEBENCH latency | phrase=\"$phrase\" said=\"$said\" woke=${event != null} " +
                    "end_of_speech_to_wake_ms=${if (event != null) outcome.firstEventMs - speechEndsMs else -1} " +
                    "decode_ms=${event?.decodeMillis} command=\"${event?.command}\" heard=\"${event?.heard}\" score=${event?.score} " +
                    "bursts=${outcome.stats.bursts} decoded=${outcome.stats.decoded} cpu_ms=${outcome.cpuMs} wall_ms=${outcome.wallMs}",
            )
        }
    }

    @Test
    fun speechThatIsNotThePhraseDoesNotWake() = runBlocking {
        val sentences = listOf(
            "Okay cool", "Hey there", "Hey everyone, look at this", "What time is it", "Pause the music", "Play some music please",
            "I need a crew for the weekend", "Okay, then", "Hey, nice car", "Pitch the crew a new idea", "Next song", "Call mum",
        )
        for (phrase in listOf("Hey Pitcrew", "OK Crew", "Hey Copilot")) {
            var wakes = 0
            var bursts = 0L
            val shown = ArrayList<String>()
            for (sentence in sentences) {
                val o = play(phrase, frames(0.6f, say(sentence), tail = 1.5f))
                wakes += o.events.size
                bursts += o.stats.bursts
                if (o.events.isNotEmpty()) shown += "\"$sentence\" -> \"${o.events.first().heard}\""
            }
            Log.i(TAG, "WAKEBENCH negative | phrase=\"$phrase\" sentences=${sentences.size} bursts=$bursts false_wakes=$wakes ${shown.joinToString()}")
            if (phrase == "Hey Pitcrew") assertEquals("false wakes on: $shown", 0, wakes)
        }
    }

    @Test
    fun continuousSpeechAndSilenceCostLittle() = runBlocking {
        val read = TestFiles.wav("1.wav") // about 27 s of read speech: the worst case for a VAD-gated recogniser
        val speech = play("Hey Pitcrew", frames(0f, read, tail = 2f))
        Log.i(
            TAG,
            "WAKEBENCH cpu | scenario=continuous-speech audio_s=${read.size / rate} wall_ms=${speech.wallMs} cpu_ms=${speech.cpuMs} " +
                "cpu_pct_of_one_core=${100 * speech.cpuMs / speech.wallMs} bursts=${speech.stats.bursts} decoded=${speech.stats.decoded} " +
                "decode_ms_total=${speech.stats.decodeMillis} slowest_ms=${speech.stats.slowestMillis} wakes=${speech.events.size}",
        )
        assertEquals("read speech must not wake the assistant", 0, speech.events.size)

        val silence = play("Hey Pitcrew", frames(0f, FloatArray(0), tail = 20f))
        Log.i(
            TAG,
            "WAKEBENCH cpu | scenario=silence wall_ms=${silence.wallMs} cpu_ms=${silence.cpuMs} cpu_pct_of_one_core=${100 * silence.cpuMs / silence.wallMs} " +
                "bursts=${silence.stats.bursts}",
        )
    }

    private companion object {
        const val TAG = "PitcrewBench"
    }
}
