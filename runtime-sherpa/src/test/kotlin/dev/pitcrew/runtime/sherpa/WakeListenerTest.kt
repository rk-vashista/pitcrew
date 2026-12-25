package dev.pitcrew.runtime.sherpa

import dev.pitcrew.core.Transcriber
import dev.pitcrew.core.wake.JudgedBurst
import dev.pitcrew.core.wake.WakeBurstObserver
import dev.pitcrew.core.wake.WakeBurstTap
import dev.pitcrew.core.wake.WakeMatcher
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The wake listener's rules, with an energy detector instead of Silero and scripted transcribers: a loud tone is
 * "speech", and the transcriber answers by the order in which it is asked.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class WakeListenerTest {
    private val rate = 16_000

    /** Speech while the frame is loud; closes [closeDelaySeconds] after the last loud frame, like Silero. */
    private class EnergyDetector(override val closeDelaySeconds: Float = 0.45f) : SpeechDetector {
        private var quietFrames = 0
        override var isSpeechDetected = false
            private set
        var resets = 0

        override fun accept(frame: FloatArray): List<SpeechSegment> {
            val loud = frame.any { abs(it) > 0.1f }
            if (loud) {
                isSpeechDetected = true
                quietFrames = 0
            } else if (isSpeechDetected && ++quietFrames * 0.05f >= closeDelaySeconds) {
                isSpeechDetected = false
            }
            return emptyList()
        }

        override fun flush() = emptyList<SpeechSegment>()
        override fun reset() {
            resets++
            isSpeechDetected = false
            quietFrames = 0
        }
        override fun close() = Unit
    }

    private class ScriptedTranscriber(private val answers: (Int, Int) -> String) : Transcriber {
        val seen = ArrayList<Int>() // samples of each call
        override suspend fun load(modelDir: File) = Unit
        override suspend fun transcribe(pcm: FloatArray): String {
            seen += pcm.size
            return answers(seen.size, pcm.size)
        }
        override fun release() = Unit
    }

    /** Frames of [seconds] of speech (loud) or silence, 50 ms each. */
    private fun frames(vararg parts: Float): List<FloatArray> = buildList {
        for (part in parts) {
            val n = (abs(part) * 20).toInt()
            repeat(n) { i ->
                add(if (part > 0) FloatArray(800) { 0.3f * sin(2 * PI * 220 * (it + i * 800) / rate).toFloat() } else FloatArray(800))
            }
        }
    }

    private class Harness(
        val wake: ScriptedTranscriber,
        val command: Transcriber,
        val detector: EnergyDetector = EnergyDetector(),
        phrase: String = "Hey Pitcrew",
    ) {
        var now = 0L
        var accepting = true
        val events = ArrayList<WakeEvent>()
        val listener = WakeListener(detector, wake, command, WakeMatcher(phrase), WakeListenerConfig(), clock = { now })
    }

    private fun TestScope.play(h: Harness, input: List<FloatArray>, perFrame: (Int) -> Unit = {}): Job = launch {
        h.listener.run(
            flow {
                for ((i, f) in input.withIndex()) {
                    perFrame(i)
                    h.now += 50
                    emit(f)
                    delay(50)
                }
            },
            accepting = { h.accepting },
            onWake = { h.events += it },
        )
    }

    @Test
    fun theBarePhraseWakesWithoutACommand() = runTest(StandardTestDispatcher()) {
        val h = Harness(ScriptedTranscriber { _, _ -> "Hey, pit crew." }, ScriptedTranscriber { _, _ -> "unused" })
        h.command.let { }
        val job = play(h, frames(-1f, 1.0f, -2f))
        advanceUntilIdle()
        job.cancel()

        assertEquals(1, h.events.size)
        assertEquals("", h.events[0].command)
        assertTrue(h.events[0].preRollSeconds in 0.3f..1.5f)
        assertEquals("hey phrase spoken once means one decode", 1, h.wake.seen.size)
    }

    @Test
    fun speechThatIsNotThePhraseIsDecodedOnceAndIgnored() = runTest(StandardTestDispatcher()) {
        val h = Harness(ScriptedTranscriber { _, _ -> "what time is it" }, ScriptedTranscriber { _, _ -> "x" })
        val job = play(h, frames(-1f, 1.5f, -2f))
        advanceUntilIdle()
        job.cancel()

        assertTrue(h.events.isEmpty())
        assertEquals(1, h.wake.seen.size)
    }

    @Test
    fun aCommandInTheSameBreathIsRetranscribedByTheMainListenerAndTheCuttingOffThePhrase() = runTest(StandardTestDispatcher()) {
        val main = ScriptedTranscriber { _, _ -> "Hey Pitcrew, pause the music." }
        val h = Harness(ScriptedTranscriber { _, _ -> "hey pit crew pause the muse" }, main)
        val job = play(h, frames(-1f, 2.0f, -2f))
        advanceUntilIdle()
        job.cancel()

        assertEquals(1, h.events.size)
        assertEquals("pause the music.", h.events[0].command)
        assertEquals(1, main.seen.size)
    }

    @Test
    fun whenTheWakeModelIsAlsoTheListenerTheCommandIsNotDecodedTwice() = runTest(StandardTestDispatcher()) {
        val one = ScriptedTranscriber { _, _ -> "Hey Pitcrew, next song" }
        val h = Harness(one, one)
        val job = play(h, frames(-1f, 2.0f, -2f))
        advanceUntilIdle()
        job.cancel()

        assertEquals("next song", h.events.single().command)
        assertEquals(1, one.seen.size)
    }

    @Test
    fun ifTheMainListenerDoesNotHearThePhraseTheWakeModelsCommandIsUsed() = runTest(StandardTestDispatcher()) {
        val h = Harness(ScriptedTranscriber { _, _ -> "hey pitcrew skip this song" }, ScriptedTranscriber { _, _ -> "Okay, skip this song." })
        val job = play(h, frames(-1f, 2.0f, -2f))
        advanceUntilIdle()
        job.cancel()

        assertEquals("skip this song", h.events.single().command)
    }

    @Test
    fun aLongBurstIsJudgedOnItsFirstSecondsAndThenCollectedToTheEndWhenItMatches() = runTest(StandardTestDispatcher()) {
        val wake = ScriptedTranscriber { _, _ -> "hey pitcrew read my messages and then" }
        val main = ScriptedTranscriber { _, _ -> "Hey Pitcrew, read my messages and then reply that I am driving." }
        val h = Harness(wake, main)
        val job = play(h, frames(-1f, 6f, -2f))
        advanceUntilIdle()
        job.cancel()

        assertEquals("the preview is about 2.8 s with lead-in, not the whole 6 s", 1, wake.seen.size)
        assertTrue(wake.seen[0] < 2.9f * rate)
        assertEquals("read my messages and then reply that I am driving.", h.events.single().command)
        assertTrue("the main listener got the whole burst", main.seen.single() > 5.5f * rate)
    }

    @Test
    fun aLongBurstThatDoesNotMatchIsNeverDecodedBeyondItsPreview() = runTest(StandardTestDispatcher()) {
        val h = Harness(ScriptedTranscriber { _, _ -> "and then the senator said that the economy" }, ScriptedTranscriber { _, _ -> "x" })
        val job = play(h, frames(-1f, 10f, -2f))
        advanceUntilIdle()
        job.cancel()

        assertTrue(h.events.isEmpty())
        assertEquals(1, h.wake.seen.size)
        assertTrue((h.command as ScriptedTranscriber).seen.isEmpty())
    }

    @Test
    fun aNearMissByTheWakeModelWakesWhenTheMainListenerHearsThePhrase() = runTest(StandardTestDispatcher()) {
        // "A pick curve" is what Moonshine wrote for a synthetic "Hey Pitcrew".
        val main = ScriptedTranscriber { _, _ -> "Hey Pitcrew, pause." }
        val h = Harness(ScriptedTranscriber { _, _ -> "a pick curve" }, main)
        val job = play(h, frames(-1f, 1.5f, -2f))
        advanceUntilIdle()
        job.cancel()

        assertEquals("pause.", h.events.single().command)
        assertEquals("the second opinion is not asked for twice", 1, main.seen.size)
    }

    @Test
    fun aNearMissThatTheMainListenerAlsoMissesStaysAMiss() = runTest(StandardTestDispatcher()) {
        val main = ScriptedTranscriber { _, _ -> "A pick curve." }
        val h = Harness(ScriptedTranscriber { _, _ -> "a pick curve" }, main)
        val job = play(h, frames(-1f, 1.5f, -2f))
        advanceUntilIdle()
        job.cancel()

        assertTrue(h.events.isEmpty())
        assertEquals(1, main.seen.size)
    }

    @Test
    fun speechThatIsNowhereNearThePhraseIsNotCheckedAgain() = runTest(StandardTestDispatcher()) {
        val main = ScriptedTranscriber { _, _ -> "Hey Pitcrew" }
        val h = Harness(ScriptedTranscriber { _, _ -> "tomorrow" }, main)
        val job = play(h, frames(-1f, 1.5f, -2f))
        advanceUntilIdle()
        job.cancel()

        assertTrue(h.events.isEmpty())
        assertTrue(main.seen.isEmpty())
    }

    @Test
    fun speechTooShortToHoldATwoWordPhraseIsNotDecoded() = runTest(StandardTestDispatcher()) {
        val h = Harness(ScriptedTranscriber { _, _ -> "hey pitcrew" }, ScriptedTranscriber { _, _ -> "x" })
        val job = play(h, frames(-1f, 0.25f, -2f))
        advanceUntilIdle()
        job.cancel()

        assertTrue(h.wake.seen.isEmpty())
        assertTrue(h.events.isEmpty())
    }

    @Test
    fun noWakeWhileATurnRunsAndNotForAMomentAfter() = runTest(StandardTestDispatcher()) {
        val h = Harness(ScriptedTranscriber { _, _ -> "hey pitcrew" }, ScriptedTranscriber { _, _ -> "x" })
        // The first 2 s are busy: speech at 1 s..2 s is Pitcrew's own voice. The phrase at 2.4 s starts inside the settle time and is not judged from its middle.
        val job = play(h, frames(-1f, 1f, -0.4f, 1f, -3f), perFrame = { i -> h.accepting = i >= 40 })
        advanceUntilIdle()
        job.cancel()

        assertTrue("the voice and its tail are not a wake: ${h.events}", h.events.isEmpty())
        assertTrue(h.detector.resets >= 1)
        assertTrue(h.wake.seen.isEmpty())
    }

    @Test
    fun afterTheSettleTimeTheNextPhraseWakes() = runTest(StandardTestDispatcher()) {
        val h = Harness(ScriptedTranscriber { _, _ -> "hey pitcrew" }, ScriptedTranscriber { _, _ -> "x" })
        val job = play(h, frames(-1f, 1f, -4f, 1f, -2f), perFrame = { i -> h.accepting = i >= 40 })
        advanceUntilIdle()
        job.cancel()

        assertEquals(1, h.events.size)
    }

    @Test
    fun aSecondPhraseRightAfterAWakeIsDebounced() = runTest(StandardTestDispatcher()) {
        val h = Harness(ScriptedTranscriber { _, _ -> "hey pitcrew" }, ScriptedTranscriber { _, _ -> "x" })
        val job = play(h, frames(-1f, 1f, -0.6f, 0.6f, -2f, 1f, -2f))
        advanceUntilIdle()
        job.cancel()

        assertEquals("the second one is inside the cooldown, the third is not", 2, h.events.size)
    }

    @Test
    fun aRecogniserThatThrowsCostsOneBurstNotTheListener() = runTest(StandardTestDispatcher()) {
        val broken = ScriptedTranscriber { n, _ -> if (n == 1) error("Call load() before transcribe()") else "hey pitcrew" }
        val h = Harness(broken, ScriptedTranscriber { _, _ -> "x" })
        val job = play(h, frames(-1f, 1f, -1.5f, 1f, -3f))
        advanceUntilIdle()
        job.cancel()

        assertEquals("the first burst failed, the second still woke", 1, h.events.size)
    }

    @Test
    fun ifTheMainListenerThrowsTheWakeModelsCommandIsUsed() = runTest(StandardTestDispatcher()) {
        val h = Harness(
            ScriptedTranscriber { _, _ -> "hey pitcrew next song" },
            object : Transcriber {
                override suspend fun load(modelDir: File) = Unit
                override suspend fun transcribe(pcm: FloatArray): String = error("released")
                override fun release() = Unit
            },
        )
        val job = play(h, frames(-1f, 2f, -3f))
        advanceUntilIdle()
        job.cancel()

        assertEquals("next song", h.events.single().command)
    }

    @Test
    fun statsCountBurstsAndDecodes() = runTest(StandardTestDispatcher()) {
        val h = Harness(ScriptedTranscriber { _, _ -> "nothing" }, ScriptedTranscriber { _, _ -> "x" })
        val job = play(h, frames(-1f, 1f, -1f, 1f, -2f))
        advanceUntilIdle()
        job.cancel()

        assertEquals(2, h.listener.stats.bursts)
        assertEquals(2, h.listener.stats.decoded)
        assertEquals(0, h.listener.stats.wakes)
    }

    private fun TestScope.judged(h: Harness, input: List<FloatArray>): List<JudgedBurst> {
        val seen = ArrayList<JudgedBurst>()
        WakeBurstTap.observer = WakeBurstObserver { seen += it }
        try {
            val job = play(h, input)
            advanceUntilIdle()
            job.cancel()
        } finally {
            WakeBurstTap.observer = null
        }
        return seen
    }

    @Test
    fun everyJudgedBurstIsReportedWithTheDecisionAfterTheSecondOpinion() = runTest(StandardTestDispatcher()) {
        val h = Harness(ScriptedTranscriber { _, _ -> "a pick curve" }, ScriptedTranscriber { _, _ -> "Hey Pitcrew, pause." })

        val burst = judged(h, frames(-1f, 1.5f, -2f)).single()

        assertTrue(burst.accepted)
        assertEquals("Hey Pitcrew, pause.", burst.heard)
        assertTrue(burst.score >= burst.threshold)
        assertEquals("COMPLETE", burst.kind)
    }

    @Test
    fun aMissIsReportedToo() = runTest(StandardTestDispatcher()) {
        val h = Harness(ScriptedTranscriber { _, _ -> "what time is it" }, ScriptedTranscriber { _, _ -> "x" })

        val burst = judged(h, frames(-1f, 1.5f, -2f)).single()

        assertEquals(false, burst.accepted)
        assertEquals("what time is it", burst.heard)
    }

    @Test
    fun aLongBurstIsReportedOnceAsItsPreview() = runTest(StandardTestDispatcher()) {
        val h = Harness(ScriptedTranscriber { _, _ -> "hey pitcrew read my messages" }, ScriptedTranscriber { _, _ -> "Hey Pitcrew, read my messages." })

        assertEquals(listOf("PREVIEW"), judged(h, frames(-1f, 6f, -2f)).map { it.kind })
    }

    @Test
    fun theDeciderGivesTheListenersVerdictForANearMiss() = runTest {
        // What "Test it" runs: the same decider on the same audio must say what driving says.
        val audio = FloatArray(rate)
        for ((main, woke) in listOf("Hey Pitcrew." to true, "A pick curve." to false)) {
            var asked = 0
            val decision = WakeDecider(
                WakeMatcher("Hey Pitcrew"),
                ScriptedTranscriber { _, _ -> "a pick curve" },
                { asked++; ScriptedTranscriber { _, _ -> main } },
            ).decide(audio)

            assertEquals(woke, decision.match != null)
            assertEquals(woke, decision.fromSecondOpinion)
            assertEquals(1, asked)
        }
    }

    @Test
    fun theMainListenerIsNotEvenAskedForWhenItIsNotNeeded() = runTest {
        for (heard in listOf("Hey, pit crew.", "tomorrow")) {
            var asked = 0
            WakeDecider(WakeMatcher("Hey Pitcrew"), ScriptedTranscriber { _, _ -> heard }, { asked++; null }).decide(FloatArray(rate))
            assertEquals(heard, 0, asked)
        }
    }

    @Test
    fun testItJudgesNoMoreOfACaptureThanDrivingWould() {
        assertEquals((2.8f * rate).toInt(), WakeDecider.judgedPart(FloatArray(4 * rate)).size)
        assertEquals(rate, WakeDecider.judgedPart(FloatArray(rate)).size)
    }
}
