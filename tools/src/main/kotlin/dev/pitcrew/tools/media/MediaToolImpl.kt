package dev.pitcrew.tools.media

import android.content.Context
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Bundle
import android.view.KeyEvent
import dev.pitcrew.core.intent.VolumeChange
import dev.pitcrew.core.log.PitcrewLog
import dev.pitcrew.core.tools.FailureReason
import dev.pitcrew.core.tools.MediaKeyGate
import dev.pitcrew.core.tools.MediaTool
import dev.pitcrew.core.tools.NowPlaying
import dev.pitcrew.core.tools.Requirement
import dev.pitcrew.core.tools.ToolResult
import dev.pitcrew.tools.notifications.NotificationParser
import dev.pitcrew.tools.notifications.PitcrewNotificationListener
import kotlinx.coroutines.delay

/**
 * [MediaTool] over the other apps' media sessions. Listing them needs an enabled notification
 * listener (`getActiveSessions(listenerComponent)`), so [Requirement.NOTIFICATION_ACCESS] covers it.
 */
internal class MediaToolImpl(private val context: Context, private val hasAccess: () -> Boolean) : MediaTool {
    private val app = context.applicationContext
    private val manager = app.getSystemService(MediaSessionManager::class.java)
    private val audio = app.getSystemService(AudioManager::class.java)
    private val listener = PitcrewNotificationListener.componentName(app)

    override val requires: Set<Requirement> = setOf(Requirement.NOTIFICATION_ACCESS)

    private sealed interface Lookup {
        data class Found(val controller: MediaController) : Lookup
        data object NoSession : Lookup
        data object Denied : Lookup
    }

    /** The active sessions, most important first, or null without notification access. */
    private fun controllers(): List<MediaController>? {
        if (!hasAccess()) return null
        return try {
            manager.getActiveSessions(listener)
        } catch (_: SecurityException) {
            null
        }
    }

    private fun lookup(): Lookup {
        val controllers = controllers() ?: return Lookup.Denied
        val info = controllers.map { SessionInfo(it.packageName, it.playbackState?.state.isPlaying(), hasState = it.playbackState != null) }
        val index = MediaSelection.pick(info, app.packageName) ?: return Lookup.NoSession
        return Lookup.Found(controllers[index])
    }

    private fun Int?.isPlaying() = MediaActions.isPlaying(this)

    private val commander = MediaCommander(
        sessions = { controllers().orEmpty().map { ControllerPort(it, NotificationParser.labelOf(app, it.packageName), audio) } },
        ownPackage = app.packageName,
    )

    private suspend fun run(command: MediaCommand): ToolResult {
        if (!hasAccess()) return ToolResult.Failure(FailureReason.PERMISSION_MISSING, "Notification access is off")
        return commander.execute(command)
    }

    private fun notFound() = ToolResult.Failure(FailureReason.NOT_FOUND, "Nothing is playing")

    override suspend fun play(): ToolResult {
        val result = run(MediaCommand.PLAY)
        // With no session at all a media key wakes whichever app played last. Best effort, and checked like the rest.
        if (result is ToolResult.Failure && result.reason == FailureReason.NOT_FOUND && hasAccess() && controllers().orEmpty().none { it.packageName != app.packageName }) {
            return wakeLastPlayer()
        }
        return result
    }

    override suspend fun pause(): ToolResult = run(MediaCommand.PAUSE)

    override suspend fun next(): ToolResult = run(MediaCommand.NEXT)

    override suspend fun previous(): ToolResult = run(MediaCommand.PREVIOUS)

    override suspend fun playFromSearch(query: String): ToolResult {
        val found = lookup()
        if (found is Lookup.Denied) return ToolResult.Failure(FailureReason.PERMISSION_MISSING, "Notification access is off")
        if (found !is Lookup.Found) return notFound()
        val actions = found.controller.playbackState?.actions ?: 0L
        // Apps that cannot search say so in their supported actions; do not pretend.
        if (actions != 0L && actions and PlaybackState.ACTION_PLAY_FROM_SEARCH == 0L) {
            return ToolResult.Failure(FailureReason.NOT_SUPPORTED, "${NotificationParser.labelOf(app, found.controller.packageName)} can't search.")
        }
        return try {
            found.controller.transportControls.playFromSearch(query, Bundle.EMPTY)
            ToolResult.Success
        } catch (e: RuntimeException) {
            ToolResult.Failure(FailureReason.FAILED, "${NotificationParser.labelOf(app, found.controller.packageName)} didn't respond.")
        }
    }

    /** Sends play to the system and checks that some session started playing within the verification time. */
    private suspend fun wakeLastPlayer(): ToolResult {
        try {
            MediaKeyGate.withoutOwner {
                audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PLAY))
                audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PLAY))
            }
        } catch (e: RuntimeException) {
            return notFound()
        }
        var waited = 0L
        while (waited < MediaCommander.VERIFY_MILLIS) {
            delay(MediaCommander.POLL_MILLIS)
            waited += MediaCommander.POLL_MILLIS
            if (controllers().orEmpty().any { it.packageName != app.packageName && it.playbackState?.state.isPlaying() }) return ToolResult.Success
        }
        return ToolResult.Failure(FailureReason.FAILED, "Nothing started playing.")
    }

    private val volume = VolumeControl(AndroidVolumePort(audio), log = { PitcrewLog.i(PitcrewLog.MEDIA, it) })

    override suspend fun changeVolume(change: VolumeChange): ToolResult = volume.change(change)

    override suspend fun nowPlaying(): NowPlaying? {
        val controller = (lookup() as? Lookup.Found)?.controller ?: return null
        val meta = controller.metadata
        val title = meta?.getString(MediaMetadata.METADATA_KEY_TITLE)
        val artist = meta?.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: meta?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
        return NowPlaying(
            app = controller.packageName,
            appLabel = NotificationParser.labelOf(app, controller.packageName),
            title = title,
            artist = artist,
        )
    }

    override suspend fun isPlaying(): Boolean {
        val found = lookup() as? Lookup.Found ?: return false
        return found.controller.playbackState?.state.isPlaying()
    }
}

/** [MediaSessionPort] over a real `MediaController`. */
internal class ControllerPort(private val controller: MediaController, override val label: String, private val audio: AudioManager) : MediaSessionPort {
    override val packageName: String get() = controller.packageName

    override fun snapshot(): PlaybackSnapshot? {
        val state = controller.playbackState ?: return null
        val meta = controller.metadata
        val track = meta?.let {
            listOf(
                it.getString(MediaMetadata.METADATA_KEY_MEDIA_ID),
                it.getString(MediaMetadata.METADATA_KEY_TITLE),
                it.getString(MediaMetadata.METADATA_KEY_ARTIST),
                it.getLong(MediaMetadata.METADATA_KEY_DURATION).toString(),
                state.activeQueueItemId.toString(),
            ).joinToString("|")
        }
        return PlaybackSnapshot(state.state, state.actions, state.position, track)
    }

    override fun send(call: TransportCall) {
        val controls = controller.transportControls
        when (call) {
            TransportCall.PLAY -> controls.play()
            TransportCall.PAUSE -> controls.pause()
            TransportCall.STOP -> controls.stop()
            TransportCall.NEXT -> controls.skipToNext()
            TransportCall.PREVIOUS -> controls.skipToPrevious()
        }
    }

    override fun sendKey(keyCode: Int): Boolean {
        val down = controller.dispatchMediaButtonEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
        controller.dispatchMediaButtonEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
        return down
    }

    override fun sendSystemKey(keyCode: Int): Boolean = MediaKeyGate.withoutOwner {
        // Pitcrew's own session is stood down for the length of the call, or it would be the receiver and eat the key.
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
        true
    }
}

/** [VolumePort] over the music stream of the phone's [AudioManager]. */
internal class AndroidVolumePort(private val audio: AudioManager) : VolumePort {
    override fun level(): Int = audio.getStreamVolume(AudioManager.STREAM_MUSIC)

    override fun max(): Int = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)

    override fun isMuted(): Boolean = audio.isStreamMute(AudioManager.STREAM_MUSIC)

    override fun isFixed(): Boolean = audio.isVolumeFixed

    override fun adjust(change: VolumeChange) {
        val direction = when (change) {
            VolumeChange.UP -> AudioManager.ADJUST_RAISE
            VolumeChange.DOWN -> AudioManager.ADJUST_LOWER
            VolumeChange.MUTE -> AudioManager.ADJUST_MUTE
            VolumeChange.UNMUTE -> AudioManager.ADJUST_UNMUTE
        }
        // The system volume panel shows the new level, which is the feedback a driver glancing at the phone expects.
        audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, AudioManager.FLAG_SHOW_UI)
    }
}
