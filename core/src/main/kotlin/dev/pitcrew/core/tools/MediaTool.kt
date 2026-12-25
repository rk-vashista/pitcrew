package dev.pitcrew.core.tools

/**
 * Controls whichever app is playing media, through its media session. Needs
 * [Requirement.NOTIFICATION_ACCESS] to see other apps' sessions.
 */
public interface MediaTool : Tool {
    /** Starts or resumes playback in the most relevant session. */
    public suspend fun play(): ToolResult

    /** Pauses playback. */
    public suspend fun pause(): ToolResult

    /** Skips to the next track. */
    public suspend fun next(): ToolResult

    /** Goes back to the previous track. */
    public suspend fun previous(): ToolResult

    /** Asks the active session to play [query], for example "some jazz". */
    public suspend fun playFromSearch(query: String): ToolResult

    /** The current track, or null if no app has a media session. */
    public suspend fun nowPlaying(): NowPlaying?

    /** True if a session is currently playing. */
    public suspend fun isPlaying(): Boolean

    /**
     * Changes the phone's music volume by one step, or mutes or unmutes it, and returns once the change is really in effect.
     * Fails with [FailureReason.FAILED] and a sentence for the user when nothing could change ("The volume is already
     * at maximum."). Added after the first version, so the default says it cannot.
     */
    public suspend fun changeVolume(change: dev.pitcrew.core.intent.VolumeChange): ToolResult =
        ToolResult.Failure(FailureReason.NOT_SUPPORTED, "Changing the volume is not supported")
}

/**
 * The current media.
 *
 * @property app package name of the playing app.
 * @property appLabel the app's name as the user knows it, for example "Spotify".
 * @property title track title, or null if unknown.
 * @property artist artist, or null if unknown.
 */
public data class NowPlaying(
    val app: String,
    val appLabel: String,
    val title: String?,
    val artist: String?,
)
