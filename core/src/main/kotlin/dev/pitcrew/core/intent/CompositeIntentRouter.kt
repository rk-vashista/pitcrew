package dev.pitcrew.core.intent

/**
 * Tries [rules] first and calls [model] only when the rules are not confident enough, which keeps
 * the common commands fast and the language model off the hot path.
 *
 * @param threshold a rules result with at least this confidence is returned as it is.
 */
public class CompositeIntentRouter(
    private val rules: IntentRouter,
    private val model: IntentRouter,
    private val threshold: Float = DEFAULT_THRESHOLD,
) : IntentRouter {
    init {
        require(threshold in 0f..1f) { "threshold must be in 0..1, was $threshold" }
    }

    override suspend fun route(utterance: String, context: RouterContext): RouteResult {
        val fast = rules.route(utterance, context)
        if (fast.confidence >= threshold && fast.intent !is Intent.FreeForm) return fast
        val slow = model.route(utterance, context)
        // A model that is no wiser than the rules keeps the rules' hunch only if that hunch was a real command.
        return if (slow.intent is Intent.FreeForm && fast.intent !is Intent.FreeForm && fast.confidence > slow.confidence) fast else slow
    }

    public companion object {
        /** Confidence at which a rules match is trusted without asking the model. */
        public const val DEFAULT_THRESHOLD: Float = 0.7f
    }
}
