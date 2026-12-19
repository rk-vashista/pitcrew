package dev.pitcrew.core.intent

import dev.pitcrew.core.tools.IncomingCall
import dev.pitcrew.core.tools.IncomingMessage
import dev.pitcrew.core.tools.NowPlaying

/**
 * Turns an utterance into an [Intent]. The normal implementation tries fast rules first and falls
 * back to the small function-calling model only when no rule matches with enough confidence.
 */
public interface IntentRouter {
    /**
     * Routes [utterance], the transcribed or typed text. Never fails: an utterance that cannot be
     * understood comes back as [Intent.FreeForm]. [context] resolves references such as "reply" or
     * "answer it" and is read, not modified.
     */
    public suspend fun route(utterance: String, context: RouterContext): RouteResult
}

/**
 * The router's answer.
 *
 * @property intent what the user wants.
 * @property confidence 0 to 1. A [RouteSource.RULES] match is normally 1. The session may ask the
 *   user to confirm below an implementation-defined threshold.
 * @property source what produced [intent].
 */
public data class RouteResult(
    val intent: Intent,
    val confidence: Float,
    val source: RouteSource,
)

/** What decided a [RouteResult]. */
public enum class RouteSource {
    /** Pattern matching, no model involved. */
    RULES,

    /** The function-calling language model. */
    MODEL,
}

/**
 * What the phone is doing right now, so the router can resolve short commands. Built by the session
 * from the tools before each call. Every field has a neutral default.
 *
 * @property incomingCall the call that is ringing, or null. "Answer" and "reject" only make sense
 *   when this is set.
 * @property lastMessageRead the message the assistant read most recently, the target of "reply".
 * @property unreadCount how many unread messages the tools can see.
 * @property mediaPlaying whether any media is playing, so "play" and "pause" can be disambiguated.
 * @property nowPlaying the current track, or null if there is no media session.
 */
public data class RouterContext(
    val incomingCall: IncomingCall? = null,
    val lastMessageRead: IncomingMessage? = null,
    val unreadCount: Int = 0,
    val mediaPlaying: Boolean = false,
    val nowPlaying: NowPlaying? = null,
)
