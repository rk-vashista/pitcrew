package dev.pitcrew.core.intent

/**
 * What the user wants, as decided by an [IntentRouter]. Every case except [FreeForm] maps to a tool
 * call or a canned answer; [FreeForm] goes to the language model.
 *
 * Android code that also uses `android.content.Intent` should import this type with an alias.
 */
public sealed interface Intent {
    /**
     * Read unread messages aloud.
     *
     * @property from only messages from this sender or conversation, or null for all of them.
     */
    public data class ReadMessages(val from: String? = null) : Intent

    /**
     * Reply to a message.
     *
     * @property text the reply to send, or empty if the user only said "reply" and the text still
     *   has to be asked for.
     * @property to who to reply to, or null for the message that was read last.
     */
    public data class Reply(val text: String, val to: String? = null) : Intent

    /**
     * Send a new message.
     *
     * @property contact who to send it to, as the user said it.
     * @property text the message.
     */
    public data class SendMessage(val contact: String, val text: String) : Intent

    /** Resume or start playback. */
    public data object MediaPlay : Intent

    /** Pause playback. */
    public data object MediaPause : Intent

    /** Skip to the next track. */
    public data object MediaNext : Intent

    /** Go back to the previous track. */
    public data object MediaPrevious : Intent

    /**
     * Play something specific.
     *
     * @property query what to play, as the user said it, for example "some jazz".
     */
    public data class MediaPlayQuery(val query: String) : Intent

    /**
     * Change the music volume: louder, quieter, mute or unmute. The phone's own volume, whichever app plays.
     *
     * @property change what to do.
     */
    public data class Volume(val change: VolumeChange) : Intent

    /** Answer the ringing call. */
    public data object AnswerCall : Intent

    /** Reject the ringing call. */
    public data object RejectCall : Intent

    /** Say the current time. */
    public data object WhatTime : Intent

    /** Stop speaking and drop whatever is in progress. */
    public data object Stop : Intent

    /** Say the last thing again. */
    public data object Repeat : Intent

    /** Say what the assistant can do. */
    public data object Help : Intent

    /**
     * Anything the router could not map to one of the cases above.
     *
     * @property text the utterance, unchanged.
     */
    public data class FreeForm(val text: String) : Intent
}

/** What a [Intent.Volume] request asks for. */
public enum class VolumeChange {
    /** One step louder. */
    UP,

    /** One step quieter. */
    DOWN,

    /** Silence the music stream without pausing it. */
    MUTE,

    /** Undo [MUTE]. */
    UNMUTE,
}
