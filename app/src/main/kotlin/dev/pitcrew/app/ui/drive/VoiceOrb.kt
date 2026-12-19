package dev.pitcrew.app.ui.drive

import androidx.annotation.DrawableRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import dev.pitcrew.app.R
import dev.pitcrew.app.ui.theme.LocalReduceMotion
import dev.pitcrew.app.ui.theme.PitcrewTheme
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

private const val FRAME_NANOS = 33_000_000L // 30 fps, DESIGN.md "throttle to 30 fps"
private const val ATTACK_SECONDS = 0.06f
private const val RELEASE_SECONDS = 0.2f
private const val THINKING_CYCLE_SECONDS = 1.4f
private const val SPEAKING_CYCLE_SECONDS = 1.0f
private const val BREATH_CYCLE_SECONDS = 4.0f

/**
 * The voice-state orb. It is drawn with Canvas only, so no experimental API is needed.
 *
 * - Listening: the core swells with the microphone level, smoothed with a 60 ms attack and a 200 ms release.
 * - Working (loading, transcribing, thinking): an arc turns around the core once every 1.4 s.
 * - Speaking: the core and two rings pulse on a fixed 1 s sine, because the voice reports no output level.
 * - Ready and off: a slow breath, or none at all.
 * - Reduce motion (system animations off): a still core and ring, with the glyph and caption saying the rest.
 *
 * The animation clock and the level are read only while drawing, so a state change does not recompose anything.
 *
 * @param level microphone level in 0..1. Called every frame from the draw phase, so it must be cheap and
 *   must read a `State`, not a composable value.
 * @param description what a screen reader says, for example "Listening".
 */
@Composable
fun VoiceOrb(
    phase: OrbPhase,
    level: () -> Float,
    description: String,
    modifier: Modifier = Modifier,
) {
    val colors = PitcrewTheme.colors
    val reduceMotion = LocalReduceMotion.current
    val target = when (phase) {
        OrbPhase.Off -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
        OrbPhase.Ready -> colors.listening.copy(alpha = 0.55f)
        OrbPhase.Listening -> colors.listening
        OrbPhase.Working -> colors.thinking
        OrbPhase.Speaking -> colors.speaking
        OrbPhase.Confirming -> colors.listening
        OrbPhase.Error -> colors.error
    }
    val color by animateColorAsState(target, PitcrewTheme.motion.micro(), label = "orb-colour")
    val scale by animateFloatAsState(phase.baseScale(), PitcrewTheme.motion.orb(), label = "orb-scale")

    val clock = rememberOrbClock(animated = !reduceMotion && phase != OrbPhase.Off, level = level)
    val glyphTint = MaterialTheme.colorScheme.background

    BoxWithConstraints(
        modifier = modifier.semantics {
            contentDescription = description
            liveRegion = LiveRegionMode.Polite
        },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(minOf(maxWidth, maxHeight))) {
            drawOrb(phase, color, scale, clock.time, clock.level, reduceMotion)
        }
        Icon(
            painter = painterResource(phase.glyph()),
            contentDescription = null,
            modifier = Modifier.size(minOf(maxWidth, maxHeight) * 0.2f),
            tint = glyphTint,
        )
    }
}

/** Time in seconds and the smoothed microphone level, both written once per frame and read when drawing. */
private class OrbClock {
    private val timeState = mutableFloatStateOf(0f)
    private val levelState = mutableFloatStateOf(0f)
    val time: Float get() = timeState.floatValue
    val level: Float get() = levelState.floatValue

    fun update(seconds: Float, smoothedLevel: Float) {
        timeState.floatValue = seconds
        levelState.floatValue = smoothedLevel
    }
}

@Composable
private fun rememberOrbClock(animated: Boolean, level: () -> Float): OrbClock {
    val clock = remember { OrbClock() }
    val currentLevel by rememberUpdatedState(level)
    LaunchedEffect(animated) {
        if (!animated) {
            clock.update(0f, 0f)
            return@LaunchedEffect
        }
        var start = 0L
        var last = 0L
        var smoothed = 0f
        while (true) {
            withFrameNanos { now ->
                if (start == 0L) {
                    start = now
                    last = now
                }
                if (now - last >= FRAME_NANOS) {
                    val dt = (now - last) / 1_000_000_000f
                    last = now
                    val goal = currentLevel().coerceIn(0f, 1f)
                    val tau = if (goal > smoothed) ATTACK_SECONDS else RELEASE_SECONDS
                    smoothed += (goal - smoothed) * (1f - exp(-dt / tau))
                    clock.update((now - start) / 1_000_000_000f, smoothed)
                }
            }
        }
    }
    return clock
}

private fun DrawScope.drawOrb(phase: OrbPhase, color: Color, scale: Float, time: Float, level: Float, reduceMotion: Boolean) {
    val half = size.minDimension / 2f
    val animated = !reduceMotion
    val pulse = when (phase) {
        OrbPhase.Speaking -> if (animated) sine(time, SPEAKING_CYCLE_SECONDS) else 0f
        OrbPhase.Ready, OrbPhase.Confirming -> if (animated) sine(time, BREATH_CYCLE_SECONDS) else 0f
        else -> 0f
    }
    val swell = if (phase == OrbPhase.Listening && animated) level else 0f
    val coreRadius = half * 0.5f * scale * (1f + 0.34f * swell + 0.05f * pulse)

    // Halo behind the core, stronger the louder it is.
    val haloRadius = coreRadius * 1.9f
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(color.copy(alpha = color.alpha * (0.22f + 0.3f * swell)), Color.Transparent),
            center = center,
            radius = haloRadius,
        ),
        radius = haloRadius,
        center = center,
    )
    // Rings. Speaking and listening push them outwards; the still version keeps one.
    val ringStroke = Stroke(width = half * 0.015f)
    val ringCount = if (reduceMotion) 1 else 2
    for (i in 0 until ringCount) {
        val spread = 1.22f + 0.2f * i + (if (phase == OrbPhase.Speaking) 0.1f * pulse else 0f) + 0.25f * swell
        drawCircle(
            color = color.copy(alpha = color.alpha * (0.5f - 0.2f * i)),
            radius = coreRadius * spread,
            center = center,
            style = ringStroke,
        )
    }
    // Core.
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(lerp(color, Color.White, 0.28f), color),
            center = Offset(center.x - coreRadius * 0.3f, center.y - coreRadius * 0.35f),
            radius = coreRadius * 1.5f,
        ),
        radius = coreRadius,
        center = center,
    )
    if (phase == OrbPhase.Working) drawThinkingArc(color, coreRadius, half, time, animated)
}

private fun DrawScope.drawThinkingArc(color: Color, coreRadius: Float, half: Float, time: Float, animated: Boolean) {
    val radius = coreRadius * 1.42f
    val angle = if (animated) (time / THINKING_CYCLE_SECONDS) * 360f else 300f
    drawArc(
        color = color,
        startAngle = angle,
        sweepAngle = 110f,
        useCenter = false,
        topLeft = Offset(center.x - radius, center.y - radius),
        size = Size(radius * 2, radius * 2),
        style = Stroke(width = half * 0.045f, cap = StrokeCap.Round),
    )
}

private fun sine(time: Float, cycleSeconds: Float): Float = sin(2.0 * PI * time / cycleSeconds).toFloat()

private fun OrbPhase.baseScale(): Float = when (this) {
    OrbPhase.Off -> 0.78f
    OrbPhase.Ready -> 0.9f
    OrbPhase.Listening -> 1f
    OrbPhase.Working -> 0.92f
    OrbPhase.Speaking -> 1f
    OrbPhase.Confirming -> 0.86f
    OrbPhase.Error -> 0.9f
}

@DrawableRes
private fun OrbPhase.glyph(): Int = when (this) {
    OrbPhase.Off -> R.drawable.ic_directions_car
    OrbPhase.Ready, OrbPhase.Listening -> R.drawable.ic_mic
    OrbPhase.Working -> R.drawable.ic_psychology
    OrbPhase.Speaking -> R.drawable.ic_volume_up
    OrbPhase.Confirming -> R.drawable.ic_chat
    OrbPhase.Error -> R.drawable.ic_error
}

@Preview(showBackground = true, backgroundColor = 0xFF0B0F12, widthDp = 360, heightDp = 360)
@Composable
private fun OrbListeningPreview() {
    PitcrewTheme { VoiceOrb(OrbPhase.Listening, level = { 0.6f }, description = "Listening", modifier = Modifier.fillMaxSize()) }
}

@Preview(showBackground = true, backgroundColor = 0xFF0B0F12, widthDp = 360, heightDp = 360)
@Composable
private fun OrbWorkingPreview() {
    PitcrewTheme { VoiceOrb(OrbPhase.Working, level = { 0f }, description = "Thinking", modifier = Modifier.fillMaxSize()) }
}

@Preview(showBackground = true, backgroundColor = 0xFF0B0F12, widthDp = 360, heightDp = 360)
@Composable
private fun OrbErrorPreview() {
    PitcrewTheme { VoiceOrb(OrbPhase.Error, level = { 0f }, description = "Error", modifier = Modifier.fillMaxSize()) }
}
