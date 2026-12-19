package dev.pitcrew.runtime.sherpa

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlin.math.abs
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Nothing here is audible: speech is generated to memory, or played with the track volume at zero. */
@RunWith(AndroidJUnit4::class)
class SpeakerTest {
    private val speaker = SherpaSpeaker(InstrumentationRegistry.getInstrumentation().targetContext).also { it.playbackVolume = 0f }

    @Before
    fun load() = runBlocking {
        val (_, millis) = Bench.timed { speaker.load(TestFiles.modelDir("piper-en-us-amy-medium")) }
        Bench.load("piper-en-us-amy-medium", millis)
    }

    @After
    fun tearDown() = speaker.release()

    @Test
    fun piperAmyGeneratesMoreThanHalfASecondForAShortGreeting() = runBlocking {
        for (run in listOf("cold", "warm")) {
            val (pcm, millis) = Bench.timed { speaker.synthesize("Hello from Pitcrew") }

            Bench.rtf("piper-en-us-amy-medium", "$run-hello", pcm.seconds, millis)
            assertTrue("expected more than 0.5 s, got ${pcm.seconds} s", pcm.seconds > 0.5f)
            assertEquals(22_050, pcm.sampleRate)
            assertTrue("audio should not be silent", pcm.samples.maxOf { abs(it) } > 0.05f)
        }
    }

    @Test
    fun wordsMissingFromTheDictionaryAreSpokenNotSkipped() = runBlocking {
        val withName = speaker.synthesize("Rahul says he will meet Pitcrew soon").seconds
        val withoutName = speaker.synthesize("Rahul says he will meet soon").seconds

        val (pcm, millis) = Bench.timed { speaker.synthesize("Tell Priyanka that I am ten minutes late. I will call you back from the car.") }
        Bench.rtf("piper-en-us-amy-medium", "sentences", pcm.seconds, millis)
        Log.i("PitcrewBench", "OOV: with name $withName s, without $withoutName s")
        assertTrue("the unknown word should add speech", withName > withoutName + 0.3f)
    }

    @Test
    fun speakPlaysThroughAudioTrackAndReturnsWhenDone() = runBlocking {
        val expected = speaker.synthesize("Hello from Pitcrew").seconds

        val (_, millis) = Bench.timed { speaker.speak("Hello from Pitcrew") }

        Log.i("PitcrewBench", "speak() took $millis ms for $expected s of audio")
        assertTrue("returned before the audio could have played: $millis ms", millis >= expected * 1000 * 0.8f)
        assertTrue("took far longer than the audio: $millis ms", millis < expected * 1000 + 3000)
    }

    @Test
    fun stopInterruptsSpeechPromptly() = runBlocking {
        val text = "This is a long reply that goes on and on. It has several sentences. Each one takes a moment to say. " +
            "So the whole thing lasts many seconds. Unless somebody stops it."
        val full = speaker.synthesize(text).seconds
        val speech = async { Bench.timed { speaker.speak(text) }.second }

        delay(600)
        val stoppedAt = System.nanoTime()
        speaker.stop()
        val total = speech.await()
        val afterStop = (System.nanoTime() - stoppedAt) / 1_000_000

        Log.i("PitcrewBench", "stop(): speak returned $afterStop ms after stop, total $total ms of $full s")
        assertTrue("speak() should return soon after stop(), took $afterStop ms", afterStop < 1_000)
        assertTrue("stopped well before the end", total < full * 1000 * 0.5f)
    }

    @Test
    fun speakingEmptyTextReturnsAtOnce() = runBlocking {
        val (_, millis) = Bench.timed { speaker.speak("   ") }

        assertTrue(millis < 100)
    }
}
