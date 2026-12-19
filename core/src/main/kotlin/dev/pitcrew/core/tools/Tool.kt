package dev.pitcrew.core.tools

import kotlinx.coroutines.flow.StateFlow

/**
 * A capability the assistant can use on the phone. The `tools` module implements the three
 * interfaces below on top of Android APIs, and the session calls them. They hide everything
 * Android-specific, so the session and router can be tested with fakes on the JVM.
 *
 * Calls never throw for expected problems. They return a [ToolResult] or an empty value, and a
 * missing permission is visible through [ToolAvailability].
 */
public interface Tool {
    /** What this tool needs from the user before it can work. */
    public val requires: Set<Requirement>
}

/** Something the user must grant before a tool works. */
public enum class Requirement {
    /** Notification listener access: reading and replying to messages, controlling other apps' media. */
    NOTIFICATION_ACCESS,

    /** `READ_PHONE_STATE`: knowing that a call is ringing. */
    READ_PHONE_STATE,

    /** `ANSWER_PHONE_CALLS`: answering and rejecting calls. */
    ANSWER_PHONE_CALLS,

    /** `READ_CONTACTS`: naming the caller. */
    READ_CONTACTS,
}

/** Which [Requirement]s are not met right now. Drives the permission checklist and "ask the user" prompts. */
public interface ToolAvailability {
    /** The requirements that are currently missing. Empty means every tool can work. */
    public val missing: StateFlow<Set<Requirement>>
}

/** The tools the session uses, together with their availability. */
public data class Toolbox(
    val messages: MessagesTool,
    val media: MediaTool,
    val calls: CallTool,
    val availability: ToolAvailability,
)

/** How a tool call ended. */
public sealed interface ToolResult {
    /** The action was carried out. */
    public data object Success : ToolResult

    /**
     * The action was not carried out.
     *
     * @property reason the category, for choosing what to tell the user.
     * @property message short explanation, safe to log. Not meant to be spoken as is, except for a [MediaTool]
     *   failure of reason [FailureReason.FAILED] or [FailureReason.NOT_SUPPORTED], which names the app and is
     *   written as a sentence for the user ("Apple Music didn't respond.").
     */
    public data class Failure(val reason: FailureReason, val message: String) : ToolResult
}

/** Why a [ToolResult.Failure] happened. */
public enum class FailureReason {
    /** A [Requirement] is missing. */
    PERMISSION_MISSING,

    /** The target no longer exists, for example the notification was dismissed. */
    NOT_FOUND,

    /** The target cannot do this, for example a message that cannot be replied to. */
    NOT_SUPPORTED,

    /** Anything else. */
    FAILED,
}
