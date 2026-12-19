package dev.pitcrew.app.ui.theme

import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext

/** True when the user turned animations off in system settings. Position moves then snap. */
internal val LocalReduceMotion = compositionLocalOf { false }

/**
 * Motion tokens from DESIGN.md: a 150 ms fade for labels, a 300 ms spring for cards and a 400 ms
 * spring for the orb. With reduce-motion on, position and size changes snap and only colour
 * fades keep their 150 ms.
 */
class PitcrewMotion internal constructor(private val reduceMotion: Boolean) {
    /** Fades of labels and colours. Kept under reduce-motion. */
    fun <T> micro(): FiniteAnimationSpec<T> = tween(durationMillis = MICRO_MILLIS, easing = FastOutSlowInEasing)

    /** Cards entering and leaving, and other moves. */
    fun <T> standard(): FiniteAnimationSpec<T> =
        if (reduceMotion) snap() else spring(dampingRatio = 0.8f, stiffness = Spring.StiffnessMedium)

    /** The orb moving between states. */
    fun <T> orb(): FiniteAnimationSpec<T> =
        if (reduceMotion) snap() else spring(dampingRatio = 0.7f, stiffness = Spring.StiffnessMediumLow)

    private companion object {
        const val MICRO_MILLIS = 150
    }
}

/**
 * Whether system animations are off. Both the animator and transition scales count, because either
 * one set to zero is how "remove animations" is stored.
 */
@Composable
internal fun rememberReduceMotion(): Boolean {
    val context = LocalContext.current
    var reduce by remember { mutableStateOf(readReduceMotion(context.contentResolver)) }
    DisposableEffect(context) {
        val resolver = context.contentResolver
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                reduce = readReduceMotion(resolver)
            }
        }
        listOf(Settings.Global.ANIMATOR_DURATION_SCALE, Settings.Global.TRANSITION_ANIMATION_SCALE).forEach {
            resolver.registerContentObserver(Settings.Global.getUriFor(it), false, observer)
        }
        reduce = readReduceMotion(resolver)
        onDispose { resolver.unregisterContentObserver(observer) }
    }
    return reduce
}

private fun readReduceMotion(resolver: android.content.ContentResolver): Boolean =
    Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f ||
        Settings.Global.getFloat(resolver, Settings.Global.TRANSITION_ANIMATION_SCALE, 1f) == 0f
