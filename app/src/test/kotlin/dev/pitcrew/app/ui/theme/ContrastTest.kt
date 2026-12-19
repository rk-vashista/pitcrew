package dev.pitcrew.app.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import kotlin.math.max
import kotlin.math.min
import org.junit.Assert.assertTrue
import org.junit.Test

/** DESIGN.md: every text pair must reach 4.5:1. These check the token pairs that carry text or icons. */
class ContrastTest {
    private fun ratio(a: Color, b: Color): Double {
        val l1 = a.luminance().toDouble()
        val l2 = b.luminance().toDouble()
        return (max(l1, l2) + 0.05) / (min(l1, l2) + 0.05)
    }

    private fun assertContrast(name: String, fg: Color, bg: Color, minimum: Double = 4.5) {
        val actual = ratio(fg, bg)
        assertTrue("$name is %.2f:1, needs $minimum:1".format(actual), actual >= minimum)
    }

    @Test
    fun darkThemeTextAndStateColoursReadOnEverySurface() {
        val c = pitcrewDarkScheme()
        val state = listOf(DarkListening, DarkThinking, DarkSpeaking, DarkError, DarkWarning)
        for (bg in listOf(c.background, c.surface, c.surfaceVariant)) {
            assertContrast("onSurface on $bg", DarkOnSurface, bg)
            assertContrast("onSurfaceVariant on $bg", c.onSurfaceVariant.compositeOver(bg), bg)
            state.forEach { assertContrast("state $it on $bg", it, bg) }
        }
        assertContrast("onPrimary", c.onPrimary, c.primary)
        assertContrast("onPrimaryContainer", c.onPrimaryContainer, c.primaryContainer)
        assertContrast("onError", c.onError, c.error)
    }

    @Test
    fun lightThemeTextAndStateColoursReadOnEverySurface() {
        val c = pitcrewLightScheme()
        val state = listOf(LightListening, LightThinking, LightSpeaking, LightError, LightWarning)
        for (bg in listOf(c.background, c.surface, c.surfaceVariant)) {
            assertContrast("onSurface on $bg", LightOnSurface, bg)
            assertContrast("onSurfaceVariant on $bg", c.onSurfaceVariant.compositeOver(bg), bg)
            state.forEach { assertContrast("state $it on $bg", it, bg) }
        }
        assertContrast("onPrimary", c.onPrimary, c.primary)
        assertContrast("onPrimaryContainer", c.onPrimaryContainer, c.primaryContainer)
        assertContrast("onError", c.onError, c.error)
    }

    @Test
    fun faintTextIsOnlyForHints() {
        // 56 % text is documented as a hint colour (partial transcript). Record its actual ratio so a
        // palette change that makes it unreadable shows up here.
        assertContrast("dark faint", DarkOnSurface.copy(alpha = TextAlphaFaint).compositeOver(DarkSurface), DarkSurface, 3.0)
        assertContrast("light faint", LightOnSurface.copy(alpha = TextAlphaFaint).compositeOver(LightSurface), LightSurface, 3.0)
    }
}
