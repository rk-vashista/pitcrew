package dev.pitcrew.tools.media

import android.media.session.PlaybackState
import android.view.KeyEvent
import dev.pitcrew.core.log.PitcrewLog
import dev.pitcrew.core.tools.FailureReason
import dev.pitcrew.core.tools.ToolResult
import kotlinx.coroutines.delay

/** What the user asked a media session to do. */
internal enum class MediaCommand(val verb: String) {
    PLAY("play"),
    PAUSE("pause"),
    NEXT("skip"),
    PREVIOUS("go back"),
}

/** A call on a session's transport controls. */
internal enum class TransportCall { PLAY, PAUSE, STOP, NEXT, PREVIOUS }

/**
 * What a session reports right now.
 *
 * @property state a `PlaybackState.STATE_*` value.
 * @property actions the `PlaybackState.ACTION_*` bits the app says it handles. Read at command time: an app
 *   changes them as it plays, pauses or stops.
 * @property positionMillis the position the app last reported.
 * @property track something that changes when the track does, or null when the app gives nothing.
 */
internal data class PlaybackSnapshot(val state: Int, val actions: Long, val positionMillis: Long = 0, val track: String? = null)

/** One media session, as far as the commander needs it. The Android version wraps a `MediaController`. */
internal interface MediaSessionPort {
    val packageName: String

    /** The app's name as the user knows it. */
    val label: String

    /** A fresh read of the session, or null when it has no playback state. */
    fun snapshot(): PlaybackSnapshot?

    fun send(call: TransportCall)

    /** Sends a media key to this session only. False when the session did not take it. */
    fun sendKey(keyCode: Int): Boolean

    /**
     * Sends a media key to the system, which hands it to whichever session last played. For an app whose
     * session ignores both transport calls and keys sent to it. False when the system refused.
     */
    fun sendSystemKey(keyCode: Int): Boolean
}

/** How one command will be carried out, chosen from what the session says it can do. */
internal sealed interface Plan {
    data class Transport(val call: TransportCall) : Plan

    /** A media key sent to the session, for apps that advertise play/pause but no separate pause. */
    data class Key(val keyCode: Int) : Plan

    /** A media key sent through the system, the way a headset button would. The last resort. */
    data class SystemKey(val keyCode: Int) : Plan

    /** There is nothing to do: pausing what is not playing, or playing what already is. */
    data object AlreadyDone : Plan

    data object Unsupported : Plan
}

/** The choice of command and the check that it worked. Pure, so it is tested without Android. */
internal object MediaActions {
    fun isPlaying(state: Int?): Boolean = state == PlaybackState.STATE_PLAYING || state == PlaybackState.STATE_BUFFERING

    /**
     * Picks the call for [command] from the actions the session advertises: the dedicated action if there is
     * one, otherwise play/pause as a media key on that session, otherwise stop (for pause only).
     *
     * Play/pause is a toggle, so it is used only when the session's state says it will do the right thing: to
     * pause something that is playing, to play something that is not. A session that advertises nothing at
     * all is given the plain call, since some apps never fill the field in.
     */
    fun plan(command: MediaCommand, session: PlaybackSnapshot): Plan {
        val has = { action: Long -> session.actions and action != 0L }
        val advertisesNothing = session.actions == 0L
        val playing = isPlaying(session.state)
        return when (command) {
            MediaCommand.PAUSE -> when {
                !playing -> Plan.AlreadyDone
                has(PlaybackState.ACTION_PAUSE) -> Plan.Transport(TransportCall.PAUSE)
                has(PlaybackState.ACTION_PLAY_PAUSE) -> Plan.Key(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
                has(PlaybackState.ACTION_STOP) -> Plan.Transport(TransportCall.STOP)
                advertisesNothing -> Plan.Transport(TransportCall.PAUSE)
                else -> Plan.Unsupported
            }
            MediaCommand.PLAY -> when {
                playing -> Plan.AlreadyDone
                has(PlaybackState.ACTION_PLAY) -> Plan.Transport(TransportCall.PLAY)
                has(PlaybackState.ACTION_PLAY_PAUSE) -> Plan.Key(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
                advertisesNothing -> Plan.Transport(TransportCall.PLAY)
                else -> Plan.Unsupported
            }
            MediaCommand.NEXT -> when {
                has(PlaybackState.ACTION_SKIP_TO_NEXT) || advertisesNothing -> Plan.Transport(TransportCall.NEXT)
                else -> Plan.Key(KeyEvent.KEYCODE_MEDIA_NEXT)
            }
            MediaCommand.PREVIOUS -> when {
                has(PlaybackState.ACTION_SKIP_TO_PREVIOUS) || advertisesNothing -> Plan.Transport(TransportCall.PREVIOUS)
                else -> Plan.Key(KeyEvent.KEYCODE_MEDIA_PREVIOUS)
            }
        }
    }

    /**
     * What to try if [tried] had no effect, or null when there is nothing safe left to try.
     *
     * Some apps ignore the transport controls of a third-party controller, even for an action they advertise
     * (Apple Music did, on the device this was tuned on), yet accept the media key a headset would send. The key
     * is the one that says the same thing: KEYCODE_MEDIA_PAUSE and KEYCODE_MEDIA_PLAY never toggle, so a late
     * success of the first call cannot be undone by the second. A skip is repeated only when the session
     * names its track, so that a change can be seen. A plan that was already a key is never followed
     * by another, and play/pause is never sent twice.
     */
    fun escalation(command: MediaCommand, tried: Plan, before: PlaybackSnapshot? = null): Plan? {
        // A skip is not idempotent. With no track to compare, a second one could not be told from the first
        // arriving late, and one request might skip three songs.
        if ((command == MediaCommand.NEXT || command == MediaCommand.PREVIOUS) && before != null && before.track == null) return null
        val code = when (command) {
            MediaCommand.PAUSE -> KeyEvent.KEYCODE_MEDIA_PAUSE
            MediaCommand.PLAY -> KeyEvent.KEYCODE_MEDIA_PLAY
            MediaCommand.NEXT -> KeyEvent.KEYCODE_MEDIA_NEXT
            MediaCommand.PREVIOUS -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
        }
        return when {
            tried is Plan.Transport -> Plan.Key(code)
            // Keys sent to the session came to nothing; the system route reaches the session another way.
            // A play/pause toggle is excluded: sending it again by another route could undo a late success.
            tried is Plan.Key && tried.keyCode != KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> Plan.SystemKey(code)
            else -> null
        }
    }

    /** Whether [after] shows that [command] took effect, given what the session said [before]. */
    fun worked(command: MediaCommand, before: PlaybackSnapshot, after: PlaybackSnapshot): Boolean = when (command) {
        MediaCommand.PAUSE -> !isPlaying(after.state)
        MediaCommand.PLAY -> isPlaying(after.state) || after.state == PlaybackState.STATE_CONNECTING
        // Playback carries on after a skip, so look for the track changing, the app saying it is skipping, or the position starting over.
        MediaCommand.NEXT -> trackChanged(before, after) || after.state == PlaybackState.STATE_SKIPPING_TO_NEXT ||
            after.positionMillis + RESTART_MILLIS < before.positionMillis
        MediaCommand.PREVIOUS -> trackChanged(before, after) || after.state == PlaybackState.STATE_SKIPPING_TO_PREVIOUS ||
            after.positionMillis + RESTART_MILLIS < before.positionMillis
    }

    private fun trackChanged(before: PlaybackSnapshot, after: PlaybackSnapshot) = before.track != null && after.track != null && before.track != after.track

    private const val RESTART_MILLIS = 1_000L
}

/**
 * Sends a command to the right session, then checks that it happened. A session that takes the call and does
 * nothing is reported as not responding, so the assistant never says "Paused." over music that is still playing.
 *
 * @param sessions the sessions to choose from, most important first. Read again for every command.
 * @param ownPackage Pitcrew's own session, which exists only to receive the headset button and is never controlled.
 * @param verifyMillis how long to wait for the change, polling every [pollMillis].
 */
internal class MediaCommander(
    private val sessions: () -> List<MediaSessionPort>,
    private val ownPackage: String,
    private val verifyMillis: Long = VERIFY_MILLIS,
    private val pollMillis: Long = POLL_MILLIS,
) {
    /** The route that worked for an app the first call did not reach, so the next command goes straight to it. */
    private val learned = java.util.concurrent.ConcurrentHashMap<String, Int>()

    suspend fun execute(command: MediaCommand): ToolResult {
        val all = sessions()
        val snapshots = all.map { it.snapshot() }
        val infos = all.mapIndexed { i, s -> SessionInfo(s.packageName, MediaActions.isPlaying(snapshots[i]?.state), hasState = snapshots[i] != null) }
        val index = MediaSelection.pick(infos, ownPackage) ?: return noSession(command)
        val session = all[index]
        val before = snapshots[index] ?: PlaybackSnapshot(PlaybackState.STATE_NONE, 0)
        val plan = MediaActions.plan(command, before)
        PitcrewLog.i(PitcrewLog.MEDIA, "${command.name} on ${session.packageName}: state ${before.state}, actions ${before.actions}, plan ${plan::class.simpleName}")

        when (plan) {
            Plan.AlreadyDone -> return if (command == MediaCommand.PLAY) ToolResult.Success else ToolResult.Failure(FailureReason.NOT_FOUND, NOTHING_PLAYING)
            Plan.Unsupported -> return ToolResult.Failure(FailureReason.NOT_SUPPORTED, "${session.label} can't ${command.verb}.")
            else -> Unit
        }

        var attempt: Plan? = plan
        // Start where this app was last reached: steps are transport (0), key (1), system key (2).
        val skip = if (plan is Plan.Transport) learned[session.packageName] ?: 0 else 0
        repeat(skip) { attempt = attempt?.let { MediaActions.escalation(command, it, before) } }
        if (skip > 0) PitcrewLog.i(PitcrewLog.MEDIA, "${session.packageName} ignored the earlier routes, starting at step $skip")
        var step = skip
        while (attempt != null) {
            if (!send(session, attempt)) return didNotRespond(session)
            if (confirmed(session, command, before)) {
                PitcrewLog.i(PitcrewLog.MEDIA, "${command.name} confirmed (${attempt::class.simpleName})")
                if (plan is Plan.Transport && step > 0) learned[session.packageName] = step
                return ToolResult.Success
            }
            PitcrewLog.w(PitcrewLog.MEDIA, "${command.name} on ${session.packageName} had no effect within $verifyMillis ms (${attempt::class.simpleName})")
            attempt = MediaActions.escalation(command, attempt, before)
            step++
        }
        return didNotRespond(session)
    }

    /** Sends [plan] to [session]. False if the app refused or died. */
    private fun send(session: MediaSessionPort, plan: Plan): Boolean = when (plan) {
        is Plan.Transport -> attempt { session.send(plan.call) }
        is Plan.Key -> attempt { check(session.sendKey(plan.keyCode)) { "the session did not take the key" } }
        is Plan.SystemKey -> attempt { check(session.sendSystemKey(plan.keyCode)) { "the system did not take the key" } }
        else -> false
    }

    /** Polls the session until [command] shows its effect, up to [verifyMillis]. */
    private suspend fun confirmed(session: MediaSessionPort, command: MediaCommand, before: PlaybackSnapshot): Boolean {
        var waited = 0L
        while (waited < verifyMillis) {
            delay(pollMillis)
            waited += pollMillis
            val after = try {
                session.snapshot()
            } catch (_: RuntimeException) {
                null
            } ?: continue
            if (MediaActions.worked(command, before, after)) return true
        }
        return false
    }

    private fun noSession(command: MediaCommand): ToolResult = ToolResult.Failure(FailureReason.NOT_FOUND, if (command == MediaCommand.PLAY) "There is nothing to play." else NOTHING_PLAYING)

    private fun didNotRespond(session: MediaSessionPort) = ToolResult.Failure(FailureReason.FAILED, "${session.label} didn't respond.")

    private inline fun attempt(block: () -> Unit): Boolean = try {
        block()
        true
    } catch (e: RuntimeException) {
        PitcrewLog.w(PitcrewLog.MEDIA, "the media app refused the call", e)
        false
    }

    companion object {
        const val VERIFY_MILLIS = 1_500L
        const val POLL_MILLIS = 100L
        const val NOTHING_PLAYING = "Nothing is playing."
    }
}
