package dev.pitcrew.tools.media

/**
 * What [MediaSelection] needs to know about a session, so the choice is testable without Android.
 *
 * @property hasState the session has a playback state at all. An inactive session, such as a streaming
 *   app that was opened once, has none and cannot be played, paused or skipped.
 */
internal data class SessionInfo(val packageName: String, val playing: Boolean, val hasState: Boolean = true)

internal object MediaSelection {
    /**
     * Picks the session to control: the one that is playing, otherwise the most important one that has a
     * playback state, otherwise the most important one (the platform lists sessions most important first).
     * Pitcrew's own session is never chosen, since it exists only to receive the headset button.
     */
    fun pick(sessions: List<SessionInfo>, ownPackage: String): Int? {
        val candidates = sessions.withIndex().filter { it.value.packageName != ownPackage }
        return (candidates.firstOrNull { it.value.playing } ?: candidates.firstOrNull { it.value.hasState } ?: candidates.firstOrNull())?.index
    }
}
