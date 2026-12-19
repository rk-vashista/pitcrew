package dev.pitcrew.tools

import android.media.session.PlaybackState
import android.view.KeyEvent
import dev.pitcrew.core.tools.FailureReason
import dev.pitcrew.core.tools.ToolResult
import dev.pitcrew.tools.media.MediaActions
import dev.pitcrew.tools.media.MediaCommand
import dev.pitcrew.tools.media.MediaCommander
import dev.pitcrew.tools.media.MediaSessionPort
import dev.pitcrew.tools.media.PlaybackSnapshot
import dev.pitcrew.tools.media.Plan
import dev.pitcrew.tools.media.TransportCall
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaCommanderTest {
    private val own = "dev.pitcrew.app"

    // What Apple Music advertised in the failing case: everything except ACTION_PAUSE.
    private val appleActions = 7340029L

    private fun snapshot(state: Int, actions: Long, position: Long = 10_000, track: String? = "song-1") = PlaybackSnapshot(state, actions, position, track)

    /** A scripted session. [react] runs when a call arrives and may change [current]; a session that ignores calls changes nothing. */
    private class FakePort(
        override val packageName: String,
        override val label: String,
        var current: PlaybackSnapshot?,
        var react: FakePort.(String) -> Unit = {},
    ) : MediaSessionPort {
        val calls = mutableListOf<String>()
        var keyAccepted = true
        var throwOnCall = false
        override fun snapshot() = current
        override fun send(call: TransportCall) {
            calls += "transport:$call"
            if (throwOnCall) throw IllegalStateException("dead session")
            react("transport:$call")
        }
        override fun sendKey(keyCode: Int): Boolean {
            calls += "key:$keyCode"
            react("key:$keyCode")
            return keyAccepted
        }
        override fun sendSystemKey(keyCode: Int): Boolean {
            calls += "system:$keyCode"
            react("system:$keyCode")
            return true
        }
    }

    private fun commander(vararg ports: MediaSessionPort) = MediaCommander({ ports.toList() }, own)

    // ------------------------------------------------------------------ choosing the call

    @Test
    fun appleMusicAdvertisesNoPauseSoPauseIsPlayPauseOnThatSession() {
        val playing = snapshot(PlaybackState.STATE_PLAYING, appleActions)
        assertEquals(0L, appleActions and PlaybackState.ACTION_PAUSE)
        assertEquals(Plan.Key(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE), MediaActions.plan(MediaCommand.PAUSE, playing))
    }

    @Test
    fun pauseUsesPauseWhenTheAppAdvertisesIt() {
        val actions = PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_STOP
        assertEquals(Plan.Transport(TransportCall.PAUSE), MediaActions.plan(MediaCommand.PAUSE, snapshot(PlaybackState.STATE_PLAYING, actions)))
    }

    @Test
    fun pauseFallsBackToStopWhenThatIsAllThereIs() {
        val actions = PlaybackState.ACTION_STOP or PlaybackState.ACTION_PLAY
        assertEquals(Plan.Transport(TransportCall.STOP), MediaActions.plan(MediaCommand.PAUSE, snapshot(PlaybackState.STATE_PLAYING, actions)))
    }

    @Test
    fun pausingWhatIsNotPlayingNeverSendsAToggle() {
        // A play/pause key on a paused session would start the music.
        assertEquals(Plan.AlreadyDone, MediaActions.plan(MediaCommand.PAUSE, snapshot(PlaybackState.STATE_PAUSED, appleActions)))
        assertEquals(Plan.AlreadyDone, MediaActions.plan(MediaCommand.PAUSE, snapshot(PlaybackState.STATE_STOPPED, appleActions)))
    }

    @Test
    fun playingWhatIsAlreadyPlayingDoesNothing() {
        assertEquals(Plan.AlreadyDone, MediaActions.plan(MediaCommand.PLAY, snapshot(PlaybackState.STATE_PLAYING, appleActions)))
    }

    @Test
    fun playUsesPlayWhenAdvertisedAndPlayPauseOtherwise() {
        assertEquals(Plan.Transport(TransportCall.PLAY), MediaActions.plan(MediaCommand.PLAY, snapshot(PlaybackState.STATE_PAUSED, appleActions)))
        val onlyToggle = PlaybackState.ACTION_PLAY_PAUSE
        assertEquals(Plan.Key(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE), MediaActions.plan(MediaCommand.PLAY, snapshot(PlaybackState.STATE_PAUSED, onlyToggle)))
    }

    @Test
    fun nextAndPreviousUseTheTransportOrFallBackToTheKey() {
        val both = PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS
        assertEquals(Plan.Transport(TransportCall.NEXT), MediaActions.plan(MediaCommand.NEXT, snapshot(PlaybackState.STATE_PLAYING, both)))
        assertEquals(Plan.Transport(TransportCall.PREVIOUS), MediaActions.plan(MediaCommand.PREVIOUS, snapshot(PlaybackState.STATE_PLAYING, both)))
        val neither = PlaybackState.ACTION_PLAY_PAUSE
        assertEquals(Plan.Key(KeyEvent.KEYCODE_MEDIA_NEXT), MediaActions.plan(MediaCommand.NEXT, snapshot(PlaybackState.STATE_PLAYING, neither)))
        assertEquals(Plan.Key(KeyEvent.KEYCODE_MEDIA_PREVIOUS), MediaActions.plan(MediaCommand.PREVIOUS, snapshot(PlaybackState.STATE_PLAYING, neither)))
    }

    @Test
    fun anAppThatAdvertisesNothingGetsThePlainCall() {
        assertEquals(Plan.Transport(TransportCall.PAUSE), MediaActions.plan(MediaCommand.PAUSE, snapshot(PlaybackState.STATE_PLAYING, 0)))
        assertEquals(Plan.Transport(TransportCall.PLAY), MediaActions.plan(MediaCommand.PLAY, snapshot(PlaybackState.STATE_PAUSED, 0)))
    }

    @Test
    fun anAppWithNoWayToPauseIsUnsupported() {
        assertEquals(Plan.Unsupported, MediaActions.plan(MediaCommand.PAUSE, snapshot(PlaybackState.STATE_PLAYING, PlaybackState.ACTION_SKIP_TO_NEXT)))
    }

    // ------------------------------------------------------------------ verifying

    @Test
    fun pauseOnAppleMusicSendsTheKeyAndSucceedsWhenItStops() = runTest {
        val apple = FakePort("com.apple.android.music", "Apple Music", snapshot(PlaybackState.STATE_PLAYING, appleActions)) { call ->
            if (call == "key:${KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE}") current = snapshot(PlaybackState.STATE_PAUSED, appleActions)
        }

        val result = commander(apple).execute(MediaCommand.PAUSE)

        assertEquals(ToolResult.Success, result)
        assertEquals(listOf("key:${KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE}"), apple.calls)
    }

    @Test
    fun aTransportPauseTheAppIgnoresIsFollowedByTheNonTogglingPauseKey() = runTest {
        // The app advertises PAUSE but drops the call from a third-party controller; the media key gets through.
        val actions = PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY
        val app = FakePort("com.apple.android.music", "Apple Music", snapshot(PlaybackState.STATE_PLAYING, actions)) { call ->
            if (call == "key:${KeyEvent.KEYCODE_MEDIA_PAUSE}") current = snapshot(PlaybackState.STATE_PAUSED, actions)
        }

        val result = commander(app).execute(MediaCommand.PAUSE)

        assertEquals(ToolResult.Success, result)
        assertEquals(listOf("transport:PAUSE", "key:${KeyEvent.KEYCODE_MEDIA_PAUSE}"), app.calls)
    }

    @Test
    fun ifTheKeyIsIgnoredTooItGivesUpAfterTwoAttempts() = runTest {
        val app = FakePort("a.b", "Apple Music", snapshot(PlaybackState.STATE_PLAYING, PlaybackState.ACTION_PAUSE))

        val result = commander(app).execute(MediaCommand.PAUSE)

        assertEquals(ToolResult.Failure(FailureReason.FAILED, "Apple Music didn't respond."), result)
        assertEquals(listOf("transport:PAUSE", "key:${KeyEvent.KEYCODE_MEDIA_PAUSE}", "system:${KeyEvent.KEYCODE_MEDIA_PAUSE}"), app.calls)
        assertTrue("three windows of about 1.5 s: $currentTime", currentTime in 4_400L..4_800L)
    }

    @Test
    fun theSystemKeyIsTheLastResortWhenTheSessionTakesNeitherCallNorKey() = runTest {
        val app = FakePort("a.b", "Apple Music", snapshot(PlaybackState.STATE_PLAYING, PlaybackState.ACTION_PAUSE)) { call ->
            if (call.startsWith("system:")) current = snapshot(PlaybackState.STATE_PAUSED, PlaybackState.ACTION_PAUSE)
        }
        assertEquals(ToolResult.Success, commander(app).execute(MediaCommand.PAUSE))
        assertEquals(listOf("transport:PAUSE", "key:${KeyEvent.KEYCODE_MEDIA_PAUSE}", "system:${KeyEvent.KEYCODE_MEDIA_PAUSE}"), app.calls)
    }

    @Test
    fun anAppThatNeededTheKeyGetsItFirstNextTime() = runTest {
        val actions = PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY
        val app = FakePort("com.apple.android.music", "Apple Music", snapshot(PlaybackState.STATE_PLAYING, actions)) { call ->
            if (call.startsWith("key:")) current = snapshot(if (call == "key:${KeyEvent.KEYCODE_MEDIA_PAUSE}") PlaybackState.STATE_PAUSED else PlaybackState.STATE_PLAYING, actions)
        }
        val commander = commander(app)
        assertEquals(ToolResult.Success, commander.execute(MediaCommand.PAUSE))
        assertEquals(listOf("transport:PAUSE", "key:${KeyEvent.KEYCODE_MEDIA_PAUSE}"), app.calls)

        app.calls.clear()
        val before = currentTime
        assertEquals(ToolResult.Success, commander.execute(MediaCommand.PLAY))

        assertEquals("the transport call is skipped now", listOf("key:${KeyEvent.KEYCODE_MEDIA_PLAY}"), app.calls)
        assertTrue("and it did not wait for it first", currentTime - before < 1_000)
    }

    @Test
    fun anAppReachedOnlyBySystemKeyIsGoneToDirectlyNextTime() = runTest {
        val actions = PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY
        val app = FakePort("a.b", "Apple Music", snapshot(PlaybackState.STATE_PLAYING, actions)) { call ->
            if (call.startsWith("system:")) {
                current = snapshot(if (call == "system:${KeyEvent.KEYCODE_MEDIA_PAUSE}") PlaybackState.STATE_PAUSED else PlaybackState.STATE_PLAYING, actions)
            }
        }
        val commander = commander(app)
        assertEquals(ToolResult.Success, commander.execute(MediaCommand.PAUSE))
        assertEquals(3, app.calls.size)

        app.calls.clear()
        val before = currentTime
        assertEquals(ToolResult.Success, commander.execute(MediaCommand.PLAY))

        assertEquals(listOf("system:${KeyEvent.KEYCODE_MEDIA_PLAY}"), app.calls)
        assertTrue(currentTime - before < 1_000)
    }

    @Test
    fun aSkipIsNotRepeatedWhenNoTrackCanShowItWorked() = runTest {
        val app = FakePort("a.b", "Radio", snapshot(PlaybackState.STATE_PLAYING, PlaybackState.ACTION_SKIP_TO_NEXT, track = null))

        val result = commander(app).execute(MediaCommand.NEXT)

        assertEquals(ToolResult.Failure(FailureReason.FAILED, "Radio didn't respond."), result)
        assertEquals("one skip only: a second could not be told from the first arriving late", listOf("transport:NEXT"), app.calls)
    }

    @Test
    fun aToggleIsNeverFollowedByASystemKey() {
        assertEquals(null, MediaActions.escalation(MediaCommand.PAUSE, Plan.Key(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)))
        assertEquals(Plan.SystemKey(KeyEvent.KEYCODE_MEDIA_PAUSE), MediaActions.escalation(MediaCommand.PAUSE, Plan.Key(KeyEvent.KEYCODE_MEDIA_PAUSE)))
        assertEquals(null, MediaActions.escalation(MediaCommand.PAUSE, Plan.SystemKey(KeyEvent.KEYCODE_MEDIA_PAUSE)))
    }

    @Test
    fun aPauseThatWorksFirstTimeNeedsNoSecondCall() = runTest {
        val app = FakePort("a.b", "Spotify", snapshot(PlaybackState.STATE_PLAYING, PlaybackState.ACTION_PAUSE)) {
            current = snapshot(PlaybackState.STATE_PAUSED, PlaybackState.ACTION_PAUSE)
        }
        assertEquals(ToolResult.Success, commander(app).execute(MediaCommand.PAUSE))
        assertEquals("one call is enough when it worked", 1, app.calls.size)
    }

    @Test
    fun escalationIsOnlyAfterATransportCall() {
        val toggle = Plan.Key(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
        assertEquals(null, MediaActions.escalation(MediaCommand.PAUSE, toggle))
        assertEquals(null, MediaActions.escalation(MediaCommand.PAUSE, Plan.AlreadyDone))
        assertEquals(Plan.Key(KeyEvent.KEYCODE_MEDIA_PAUSE), MediaActions.escalation(MediaCommand.PAUSE, Plan.Transport(TransportCall.PAUSE)))
        assertEquals(Plan.Key(KeyEvent.KEYCODE_MEDIA_PAUSE), MediaActions.escalation(MediaCommand.PAUSE, Plan.Transport(TransportCall.STOP)))
        assertEquals(Plan.Key(KeyEvent.KEYCODE_MEDIA_PLAY), MediaActions.escalation(MediaCommand.PLAY, Plan.Transport(TransportCall.PLAY)))
        assertEquals(Plan.Key(KeyEvent.KEYCODE_MEDIA_NEXT), MediaActions.escalation(MediaCommand.NEXT, Plan.Transport(TransportCall.NEXT)))
        assertEquals(Plan.Key(KeyEvent.KEYCODE_MEDIA_PREVIOUS), MediaActions.escalation(MediaCommand.PREVIOUS, Plan.Transport(TransportCall.PREVIOUS)))
    }

    @Test
    fun aPauseTheAppIgnoresIsReportedAsNotRespondingAfterAboutOneAndAHalfSeconds() = runTest {
        val apple = FakePort("com.apple.android.music", "Apple Music", snapshot(PlaybackState.STATE_PLAYING, appleActions))

        val result = commander(apple).execute(MediaCommand.PAUSE)

        assertEquals(ToolResult.Failure(FailureReason.FAILED, "Apple Music didn't respond."), result)
        assertTrue("waited about 1.5 s, not forever and not zero: ${currentTime}", currentTime in 1_400L..1_700L)
        assertEquals("a toggle is never retried", 1, apple.calls.size)
    }

    @Test
    fun aSlowAppIsGivenTimeToChangeState() = runTest {
        val app = FakePort("a.b", "Spotify", snapshot(PlaybackState.STATE_PLAYING, PlaybackState.ACTION_PAUSE))
        val commander = commander(app)
        val job = async { commander.execute(MediaCommand.PAUSE) }
        // The app changes state 1.2 s after the call.
        delay(1_200)
        app.current = snapshot(PlaybackState.STATE_PAUSED, PlaybackState.ACTION_PAUSE)

        assertEquals(ToolResult.Success, job.await())
    }

    @Test
    fun playIsConfirmedByThePlayingStateOrConnecting() = runTest {
        val app = FakePort("a.b", "Spotify", snapshot(PlaybackState.STATE_PAUSED, PlaybackState.ACTION_PLAY)) { current = snapshot(PlaybackState.STATE_CONNECTING, PlaybackState.ACTION_PLAY) }
        assertEquals(ToolResult.Success, commander(app).execute(MediaCommand.PLAY))
    }

    @Test
    fun playWhileAlreadyPlayingSendsNothing() = runTest {
        val app = FakePort("a.b", "Spotify", snapshot(PlaybackState.STATE_PLAYING, PlaybackState.ACTION_PLAY))
        assertEquals(ToolResult.Success, commander(app).execute(MediaCommand.PLAY))
        assertTrue(app.calls.isEmpty())
    }

    @Test
    fun pauseWithNothingPlayingSaysSoAndSendsNothing() = runTest {
        val app = FakePort("a.b", "Spotify", snapshot(PlaybackState.STATE_PAUSED, appleActions))

        val result = commander(app).execute(MediaCommand.PAUSE)

        assertEquals(ToolResult.Failure(FailureReason.NOT_FOUND, "Nothing is playing."), result)
        assertTrue("no toggle may reach a paused app", app.calls.isEmpty())
    }

    @Test
    fun theSessionThatIsActuallyPlayingIsTheOneControlled() = runTest {
        val idle = FakePort("com.netflix.mediaclient", "Netflix", null)
        val paused = FakePort("com.google.android.videos", "Videos", snapshot(PlaybackState.STATE_PAUSED, PlaybackState.ACTION_PAUSE))
        val playing = FakePort("com.apple.android.music", "Apple Music", snapshot(PlaybackState.STATE_PLAYING, PlaybackState.ACTION_PAUSE)) {
            current = snapshot(PlaybackState.STATE_PAUSED, PlaybackState.ACTION_PAUSE)
        }

        val result = commander(idle, paused, playing).execute(MediaCommand.PAUSE)

        assertEquals(ToolResult.Success, result)
        assertEquals(listOf("transport:PAUSE"), playing.calls)
        assertTrue(idle.calls.isEmpty() && paused.calls.isEmpty())
    }

    @Test
    fun playPrefersASessionWithAPlaybackStateOverAnInactiveOne() = runTest {
        val idle = FakePort("com.netflix.mediaclient", "Netflix", null)
        val music = FakePort("com.apple.android.music", "Apple Music", snapshot(PlaybackState.STATE_PAUSED, PlaybackState.ACTION_PLAY)) {
            current = snapshot(PlaybackState.STATE_PLAYING, PlaybackState.ACTION_PLAY)
        }

        assertEquals(ToolResult.Success, commander(idle, music).execute(MediaCommand.PLAY))
        assertTrue(idle.calls.isEmpty())
    }

    @Test
    fun pitcrewsOwnHeadsetSessionIsNeverControlled() = runTest {
        val own = FakePort(own, "Pitcrew", snapshot(PlaybackState.STATE_PAUSED, PlaybackState.ACTION_PLAY))
        assertEquals(ToolResult.Failure(FailureReason.NOT_FOUND, "Nothing is playing."), commander(own).execute(MediaCommand.PAUSE))
        assertTrue(own.calls.isEmpty())
    }

    @Test
    fun noSessionAtAllIsNothingPlaying() = runTest {
        assertEquals(ToolResult.Failure(FailureReason.NOT_FOUND, "Nothing is playing."), commander().execute(MediaCommand.PAUSE))
        assertEquals(ToolResult.Failure(FailureReason.NOT_FOUND, "There is nothing to play."), commander().execute(MediaCommand.PLAY))
    }

    @Test
    fun aSessionThatThrowsIsNotRespondingToo() = runTest {
        val dead = FakePort("a.b", "Spotify", snapshot(PlaybackState.STATE_PLAYING, PlaybackState.ACTION_PAUSE)).also { it.throwOnCall = true }
        assertEquals(ToolResult.Failure(FailureReason.FAILED, "Spotify didn't respond."), commander(dead).execute(MediaCommand.PAUSE))
    }

    @Test
    fun aSessionThatRefusesTheKeyIsNotRespondingToo() = runTest {
        val app = FakePort("a.b", "Apple Music", snapshot(PlaybackState.STATE_PLAYING, appleActions)).also { it.keyAccepted = false }
        assertEquals(ToolResult.Failure(FailureReason.FAILED, "Apple Music didn't respond."), commander(app).execute(MediaCommand.PAUSE))
    }

    @Test
    fun anAppThatCannotPauseSaysSo() = runTest {
        val app = FakePort("a.b", "Radio", snapshot(PlaybackState.STATE_PLAYING, PlaybackState.ACTION_SKIP_TO_NEXT))
        assertEquals(ToolResult.Failure(FailureReason.NOT_SUPPORTED, "Radio can't pause."), commander(app).execute(MediaCommand.PAUSE))
        assertTrue(app.calls.isEmpty())
    }

    @Test
    fun nextIsConfirmedByANewTrackWhilePlaybackContinues() = runTest {
        val actions = PlaybackState.ACTION_SKIP_TO_NEXT
        val app = FakePort("a.b", "Spotify", snapshot(PlaybackState.STATE_PLAYING, actions, track = "song-1")) {
            current = snapshot(PlaybackState.STATE_PLAYING, actions, position = 0, track = "song-2")
        }
        assertEquals(ToolResult.Success, commander(app).execute(MediaCommand.NEXT))
    }

    @Test
    fun nextThatChangesNothingIsNotRespondingEvenThoughItKeepsPlaying() = runTest {
        val app = FakePort("a.b", "Spotify", snapshot(PlaybackState.STATE_PLAYING, PlaybackState.ACTION_SKIP_TO_NEXT, track = "song-1"))
        assertEquals(ToolResult.Failure(FailureReason.FAILED, "Spotify didn't respond."), commander(app).execute(MediaCommand.NEXT))
        assertEquals(listOf("transport:NEXT", "key:${KeyEvent.KEYCODE_MEDIA_NEXT}", "system:${KeyEvent.KEYCODE_MEDIA_NEXT}"), app.calls)
    }

    @Test
    fun previousIsConfirmedByThePositionStartingOver() = runTest {
        val actions = PlaybackState.ACTION_SKIP_TO_PREVIOUS
        val app = FakePort("a.b", "Spotify", snapshot(PlaybackState.STATE_PLAYING, actions, position = 90_000, track = null)) {
            current = snapshot(PlaybackState.STATE_PLAYING, actions, position = 500, track = null)
        }
        assertEquals(ToolResult.Success, commander(app).execute(MediaCommand.PREVIOUS))
    }
}
