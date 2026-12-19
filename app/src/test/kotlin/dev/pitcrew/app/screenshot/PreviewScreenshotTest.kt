package dev.pitcrew.app.screenshot

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.ParameterizedRobolectricTestRunner.Parameters
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import sergio.sastre.composable.preview.scanner.android.AndroidComposablePreviewScanner
import sergio.sastre.composable.preview.scanner.android.AndroidPreviewInfo
import sergio.sastre.composable.preview.scanner.core.preview.ComposablePreview

/**
 * Renders every `@Preview` in the app to a PNG on the JVM, so screens can be checked without a phone.
 * It does nothing unless the `PITCREW_SHOTS` environment variable names an output directory:
 *
 *     PITCREW_SHOTS=/some/dir ./gradlew :app:testDebugUnitTest --tests '*PreviewScreenshotTest'
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
// A plain Application: the real one wires WorkManager, the driving service and the tools, which previews do not need.
@Config(sdk = [35], application = android.app.Application::class)
class PreviewScreenshotTest(
    private val preview: ComposablePreview<AndroidPreviewInfo>,
    private val dark: Boolean,
) {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun render() {
        val directory = System.getenv("PITCREW_SHOTS").orEmpty()
        assumeTrue("PITCREW_SHOTS is not set", directory.isNotEmpty())
        val info = preview.previewInfo
        val width = if (info.widthDp > 0) info.widthDp else DEFAULT_WIDTH_DP
        val height = if (info.heightDp > 0) info.heightDp else DEFAULT_HEIGHT_DP
        RuntimeEnvironment.setQualifiers("+w${width}dp-h${height}dp-${if (dark) "night" else "notnight"}-xxhdpi")
        // The orb animates forever, so the test clock must not wait for the UI to go idle.
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            Box(Modifier.background(if (dark) Color(0xFF0B0F12) else Color(0xFFF5F8F7))) { preview() }
        }
        composeRule.mainClock.advanceTimeBy(SETTLE_MILLIS)
        val name = "${if (dark) "dark" else "light"}-${preview.declaringClass.substringAfterLast('.').removeSuffix("Kt")}-${preview.methodName}"
        composeRule.onRoot().captureRoboImage("$directory/$name.png")
    }

    companion object {
        private const val SETTLE_MILLIS = 700L
        private const val DEFAULT_WIDTH_DP = 411
        private const val DEFAULT_HEIGHT_DP = 860

        @JvmStatic
        @Parameters(name = "{0} dark={1}")
        fun previews(): List<Array<Any>> =
            AndroidComposablePreviewScanner().scanPackageTrees("dev.pitcrew.app").includePrivatePreviews().getPreviews()
                .flatMap { preview -> listOf(arrayOf<Any>(preview, false), arrayOf<Any>(preview, true)) }
    }
}
