package dev.pitcrew.tools.media

import android.content.Context
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Bundle
import android.view.KeyEvent
import dev.pitcrew.core.tools.FailureReason
import dev.pitcrew.core.tools.MediaTool
import dev.pitcrew.core.tools.NowPlaying
import dev.pitcrew.core.tools.Requirement
import dev.pitcrew.core.tools.ToolResult
import dev.pitcrew.tools.notifications.NotificationParser
import dev.pitcrew.tools.notifications.PitcrewNotificationListener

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

    private fun lookup(): Lookup {
        if (!hasAccess()) return Lookup.Denied
        val controllers = try {
            manager.getActiveSessions(listener)
        } catch (_: SecurityException) {
            return Lookup.Denied
        }
        val info = controllers.map { SessionInfo(it.packageName, it.playbackState?.state.isPlaying()) }
        val index = MediaSelection.pick(info, app.packageName) ?: return Lookup.NoSession
        return Lookup.Found(controllers[index])
    }

    private fun Int?.isPlaying() = this == PlaybackState.STATE_PLAYING || this == PlaybackState.STATE_BUFFERING

    private inline fun control(noSession: () -> ToolResult = { notFound() }, block: (MediaController) -> Unit): ToolResult =
        when (val found = lookup()) {
            Lookup.Denied -> ToolResult.Failure(FailureReason.PERMISSION_MISSING, "Notification access is off")
            Lookup.NoSession -> noSession()
            is Lookup.Found -> try {
                block(found.controller)
                ToolResult.Success
            } catch (e: RuntimeException) {
                ToolResult.Failure(FailureReason.FAILED, "The media app did not respond")
            }
        }

    private fun notFound() = ToolResult.Failure(FailureReason.NOT_FOUND, "Nothing is playing")

    override suspend fun play(): ToolResult = control(noSession = { dispatchKey(KeyEvent.KEYCODE_MEDIA_PLAY) }) { it.transportControls.play() }

    override suspend fun pause(): ToolResult = control { it.transportControls.pause() }

    override suspend fun next(): ToolResult = control { it.transportControls.skipToNext() }

    override suspend fun previous(): ToolResult = control { it.transportControls.skipToPrevious() }

    override suspend fun playFromSearch(query: String): ToolResult {
        val found = lookup()
        if (found is Lookup.Denied) return ToolResult.Failure(FailureReason.PERMISSION_MISSING, "Notification access is off")
        if (found !is Lookup.Found) return notFound()
        val actions = found.controller.playbackState?.actions ?: 0L
        // Apps that cannot search say so in their supported actions; do not pretend.
        if (actions != 0L && actions and PlaybackState.ACTION_PLAY_FROM_SEARCH == 0L) {
            return ToolResult.Failure(FailureReason.NOT_SUPPORTED, "That app cannot search")
        }
        return try {
            found.controller.transportControls.playFromSearch(query, Bundle.EMPTY)
            ToolResult.Success
        } catch (e: RuntimeException) {
            ToolResult.Failure(FailureReason.FAILED, "The media app did not respond")
        }
    }

    /** With no active session, a media key wakes whichever app played last. Best effort. */
    private fun dispatchKey(code: Int): ToolResult = try {
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
        ToolResult.Success
    } catch (e: RuntimeException) {
        notFound()
    }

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
