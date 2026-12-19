package dev.pitcrew.tools

import dev.pitcrew.tools.media.MediaSelection
import dev.pitcrew.tools.media.SessionInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MediaSelectionTest {
    private val own = "dev.pitcrew.app"

    @Test
    fun theSessionThatIsPlayingWins() {
        val sessions = listOf(SessionInfo("a", false), SessionInfo("b", true), SessionInfo("c", true))
        assertEquals(1, MediaSelection.pick(sessions, own))
    }

    @Test
    fun withNothingPlayingTheMostImportantSessionWins() {
        val sessions = listOf(SessionInfo("a", false), SessionInfo("b", false))
        assertEquals(0, MediaSelection.pick(sessions, own))
    }

    @Test
    fun anInactiveSessionIsPassedOverForOneWithAPlaybackState() {
        val sessions = listOf(SessionInfo("netflix", playing = false, hasState = false), SessionInfo("music", playing = false, hasState = true))
        assertEquals(1, MediaSelection.pick(sessions, own))
        assertEquals("with nothing better it still picks the first", 0, MediaSelection.pick(listOf(SessionInfo("a", false, false), SessionInfo("b", false, false)), own))
    }

    @Test
    fun pitcrewsOwnSessionIsNeverControlled() {
        val sessions = listOf(SessionInfo(own, true), SessionInfo("a", false))
        assertEquals(1, MediaSelection.pick(sessions, own))
        assertNull(MediaSelection.pick(listOf(SessionInfo(own, true)), own))
    }

    @Test
    fun noSessionsMeansNoChoice() {
        assertNull(MediaSelection.pick(emptyList(), own))
    }
}
