package dev.pitcrew.core.intent

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CompositeIntentRouterTest {
    private class Recording(val result: RouteResult) : IntentRouter {
        var calls = 0
        override suspend fun route(utterance: String, context: RouterContext): RouteResult {
            calls++
            return result
        }
    }

    private fun rules(intent: Intent, confidence: Float) = Recording(RouteResult(intent, confidence, RouteSource.RULES))
    private fun model(intent: Intent, confidence: Float = 0.9f) = Recording(RouteResult(intent, confidence, RouteSource.MODEL))

    @Test
    fun aConfidentRuleSkipsTheModel() = runBlocking {
        val rules = rules(Intent.MediaPause, 0.95f)
        val model = model(Intent.MediaNext)
        val result = CompositeIntentRouter(rules, model).route("pause", RouterContext())
        assertEquals(Intent.MediaPause, result.intent)
        assertEquals(0, model.calls)
    }

    @Test
    fun aWeakRuleGoesToTheModel() = runBlocking {
        val rules = rules(Intent.AnswerCall, 0.5f)
        val model = model(Intent.RejectCall)
        val result = CompositeIntentRouter(rules, model).route("get rid of it", RouterContext())
        assertEquals(Intent.RejectCall, result.intent)
        assertEquals(RouteSource.MODEL, result.source)
        assertEquals(1, model.calls)
    }

    @Test
    fun noRuleGoesToTheModel() = runBlocking {
        val rules = rules(Intent.FreeForm("x"), 0f)
        val model = model(Intent.WhatTime)
        assertEquals(Intent.WhatTime, CompositeIntentRouter(rules, model).route("x", RouterContext()).intent)
    }

    @Test
    fun aModelThatGivesUpKeepsTheBetterRulesHunch() = runBlocking {
        val rules = rules(Intent.AnswerCall, 0.5f)
        val model = model(Intent.FreeForm("answer"), 0.2f)
        val result = CompositeIntentRouter(rules, model).route("answer", RouterContext())
        assertEquals(Intent.AnswerCall, result.intent)
    }

    @Test
    fun aModelFreeFormStaysFreeFormWhenRulesKnewNothing() = runBlocking {
        val rules = rules(Intent.FreeForm("hello"), 0f)
        val model = model(Intent.FreeForm("hello"), 0.3f)
        val result = CompositeIntentRouter(rules, model).route("hello", RouterContext())
        assertTrue(result.intent is Intent.FreeForm)
    }

    @Test
    fun theRealRulesFeedTheComposite() = runBlocking {
        val model = model(Intent.Help)
        val composite = CompositeIntentRouter(RulesIntentRouter(), model)
        assertEquals(Intent.MediaNext, composite.route("skip", RouterContext()).intent)
        assertEquals(0, model.calls)
        assertEquals(Intent.Help, composite.route("how do I even start", RouterContext()).intent)
        assertEquals(1, model.calls)
    }
}
