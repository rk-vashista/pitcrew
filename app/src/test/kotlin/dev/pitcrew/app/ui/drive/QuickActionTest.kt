package dev.pitcrew.app.ui.drive

import dev.pitcrew.core.intent.CompositeIntentRouter
import dev.pitcrew.core.intent.Intent
import dev.pitcrew.core.intent.RouteSource
import dev.pitcrew.core.intent.RouterContext
import dev.pitcrew.core.intent.RulesIntentRouter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The quick-action phrases must reach the right tool through the rules alone, with no model. */
class QuickActionTest {
    private val router = RulesIntentRouter()

    private fun routed(action: QuickAction, playing: Boolean, context: RouterContext = RouterContext(mediaPlaying = playing)) =
        router.match(action.utterance(playing), context)

    private fun assertRules(action: QuickAction, playing: Boolean, expected: Intent) {
        val result = routed(action, playing)
        assertEquals(action.utterance(playing), expected, result.intent)
        assertEquals(RouteSource.RULES, result.source)
        assertTrue("'${action.utterance(playing)}' is below the model threshold", result.confidence >= CompositeIntentRouter.DEFAULT_THRESHOLD)
    }

    @Test
    fun `music pauses while playing and plays otherwise`() {
        assertEquals("pause music", QuickAction.Music.utterance(mediaPlaying = true))
        assertEquals("play music", QuickAction.Music.utterance(mediaPlaying = false))
        assertRules(QuickAction.Music, playing = true, expected = Intent.MediaPause)
        assertRules(QuickAction.Music, playing = false, expected = Intent.MediaPlay)
    }

    @Test
    fun `read my messages and next song route with full confidence`() {
        assertRules(QuickAction.ReadMessages, playing = false, expected = Intent.ReadMessages())
        assertRules(QuickAction.Next, playing = true, expected = Intent.MediaNext)
        assertRules(QuickAction.Next, playing = false, expected = Intent.MediaNext)
    }

    @Test
    fun `the old ambiguous phrase searched for a track called pause`() {
        // Why Music no longer says "play pause": the rules read it as a request to play something named "pause".
        assertEquals(Intent.MediaPlayQuery("pause"), router.match("play pause").intent)
    }
}
