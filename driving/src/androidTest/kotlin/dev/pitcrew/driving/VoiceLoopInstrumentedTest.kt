package dev.pitcrew.driving

import android.Manifest
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.rule.GrantPermissionRule
import dev.pitcrew.core.assistant.AssistantState
import dev.pitcrew.core.assistant.TurnRole
import dev.pitcrew.driving.engine.TestHooks
import dev.pitcrew.driving.service.DrivingControllerImpl
import dev.pitcrew.runtime.sherpa.SherpaSpeaker
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The whole voice loop on a device, with no microphone and no sound: a spoken command (synthesised with
 * Piper, resampled to 16 kHz) is injected as the next utterance and goes through transcription, the rules
 * router, the tools and the voice, played at volume zero. Latency is read from the session's own timing.
 * Needs the models pushed by `driving/scripts/push-test-models.sh`.
 */
@RunWith(AndroidJUnit4::class)
class VoiceLoopInstrumentedTest {
    @get:Rule
    val permissions: GrantPermissionRule = GrantPermissionRule.grant(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS)

    private val session get() = (DeviceRig.controller as DrivingControllerImpl).sessionForDebug

    @Before
    fun loadModels() = runBlocking {
        TestHooks.voiceVolume = 0f
        withTimeout(60_000) { session.start() }
        val crew = session.crewStatus.value
        Log.i(TAG, "crew after start: listener=${crew.listener} voice=${crew.voice} thinker=${crew.thinker}")
        assertEquals("listener must load", dev.pitcrew.core.assistant.LoadState.LOADED, crew.listener.state)
    }

    private fun say(command: String): Pair<List<String>, Long?> {
        val voice = SherpaSpeaker(DeviceRig.context).also { runBlocking { it.load(DeviceRig.modelRoot().resolve("piper-en-us-amy-medium")) } }
        val pcm = try {
            runBlocking { voice.synthesize(command) }.at16k()
        } finally {
            voice.release()
        }
        TestHooks.nextUtterance = FloatArray(8_000) + pcm + FloatArray(8_000)
        val before = session.transcript.value.size
        session.pushToTalkDown()
        val deadline = System.currentTimeMillis() + 20_000
        while (System.currentTimeMillis() < deadline) {
            val turns = session.transcript.value
            if (turns.size >= before + 2 && session.state.value is AssistantState.Idle) break
            Thread.sleep(50)
        }
        val turns = session.transcript.value.drop(before)
        return turns.map { "${it.role}: ${it.text}" } to session.lastTiming?.captureEndToSpeakMillis
    }

    @Test
    fun aRulesCommandIsHeardRoutedAndAnswered() {
        val (turns, _) = say("what time is it")
        Log.i(TAG, "turns: $turns")
        assertTrue("the command was not heard as the time request: $turns", turns.any { it.startsWith("USER") })
        assertTrue("no spoken answer: $turns", turns.any { it.startsWith("ASSISTANT: It's") })
    }

    @Test
    fun rulesRoutedLatencyIsWithinTheBudget() {
        say("what time is it") // warm up the models
        val samples = (1..5).map { say("what time is it").second ?: error("no timing recorded") }
        val timing = session.lastTiming!!
        Log.i(TAG, "RULES latency, capture end to the voice being asked to speak: $samples ms; last transcribe=${timing.transcribeMillis} route=${timing.routeMillis} source=${timing.source}")
        assertTrue("median ${samples.sorted()[2]} ms is over the 1500 ms target (the VAD adds about 700 ms before capture end)", samples.sorted()[2] < 1500)
    }

    @Test
    fun aMediaCommandReachesTheTool() {
        DeviceRig.media.calls.clear()
        val (turns, _) = say("pause the music")
        Log.i(TAG, "turns: $turns")
        assertTrue("media tool not called: ${DeviceRig.media.calls} $turns", "pause" in DeviceRig.media.calls)
    }

    @Test
    fun transcriptRecordsBothSidesOfTheTurn() {
        say("what time is it")
        val roles = session.transcript.value.map { it.role }
        assertTrue(TurnRole.USER in roles && TurnRole.ASSISTANT in roles)
    }

    private companion object {
        const val TAG = "PitcrewVoiceLoop"
    }
}
