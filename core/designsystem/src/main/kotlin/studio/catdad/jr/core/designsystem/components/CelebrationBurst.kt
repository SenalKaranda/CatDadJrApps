package studio.catdad.jr.core.designsystem.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.flow.first
import studio.catdad.jr.core.designsystem.motion.LocalKidMotion
import studio.catdad.jr.core.designsystem.motion.MotionLevel
import studio.catdad.jr.core.designsystem.size.LocalUiSize
import studio.catdad.jr.core.features.CommonFeatures
import studio.catdad.jr.core.features.featureTag
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/** Starts the bursts of a [CelebrationBurst]. */
@Stable
class CelebrationBurstState {
    internal var bursts by mutableIntStateOf(0)
        private set

    /** Celebrate once ("Saved!"). A burst that is still running starts again. Play `KidSound.SAVE_CHIME` yourself. */
    fun celebrate() {
        bursts++
    }
}

@Composable
fun rememberCelebrationBurstState(): CelebrationBurstState = remember { CelebrationBurstState() }

/**
 * A short, light celebration, e.g. for "Saved!" (00-shared-platform §7.4, §7.5). Lay it over the area it should
 * cover (`Modifier.matchParentSize()`); it never takes touches and says nothing to screen readers: pair it with a
 * sound and a visible, described result.
 *
 * - **Full motion:** about thirty particles fly out from the centre and fade, for [CELEBRATION_BURST_MILLIS]. They are
 *   computed and drawn in the draw phase from one frame-time value: a burst composes once when it starts and once
 *   when it ends, and never in between. It **pauses in `onStop`** (it waits for the lifecycle to be started again
 *   and continues where it was).
 * - **Calm motion** (`common.calm_motion`): no particles at all; one star fades in and out.
 * - **"Remove animations":** nothing is shown.
 *
 * While no burst runs it composes nothing, so an idle screen does no work.
 */
@Composable
fun CelebrationBurst(state: CelebrationBurstState, modifier: Modifier = Modifier) {
    val burst = state.bursts
    if (burst == 0) return
    val level = LocalKidMotion.current.level
    if (level == MotionLevel.NONE) return
    key(burst) {
        var running by remember { mutableStateOf(true) }
        if (running) {
            if (level == MotionLevel.FULL) {
                Particles(seed = burst, modifier = modifier, onDone = { running = false })
            } else {
                CalmCelebration(modifier = modifier, onDone = { running = false })
            }
        }
    }
}

@Composable
private fun Particles(seed: Int, modifier: Modifier, onDone: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val palette = remember(colors) { listOf(colors.primary, colors.tertiary, colors.secondary, colors.error, colors.inversePrimary) }
    val particles = remember(seed) { Particle.burst(seed) }
    // Written once per frame, read only in drawBehind: no recomposition, no relayout while the burst runs.
    val progress = remember { mutableFloatStateOf(0f) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle) {
        var elapsed = 0L
        var last = -1L
        while (elapsed < DURATION_NANOS) {
            if (!lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                // Paused in onStop: no frames are asked for until the app is visible again.
                lifecycle.currentStateFlow.first { it.isAtLeast(Lifecycle.State.STARTED) }
                last = -1L
            }
            val now = withFrameNanos { it }
            if (last >= 0L) elapsed += (now - last).coerceIn(0L, MAX_FRAME_NANOS)
            last = now
            progress.floatValue = (elapsed.toFloat() / DURATION_NANOS).coerceAtMost(1f)
        }
        onDone()
    }
    Spacer(
        modifier
            .fillMaxSize()
            .testTag(KidTestTags.CELEBRATION_PARTICLES)
            .drawBehind {
                val t = progress.floatValue
                val reach = size.minDimension * 0.48f
                val unit = 4.dp.toPx()
                val travel = 1f - (1f - t) * (1f - t) // fast out, slowing down
                val fade = (1f - t * t).coerceIn(0f, 1f)
                for (particle in particles) {
                    val distance = reach * particle.speed * travel
                    val x = center.x + cos(particle.angle) * distance
                    val y = center.y + sin(particle.angle) * distance + reach * 0.35f * t * t // a little gravity
                    drawParticle(particle, palette[particle.color % palette.size].copy(alpha = fade), Offset(x, y), unit * particle.size)
                }
            },
    )
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawParticle(particle: Particle, color: Color, at: Offset, radius: Float) {
    when (particle.shape) {
        0 -> drawCircle(color, radius, at)
        1 -> drawRect(color, Offset(at.x - radius, at.y - radius), androidx.compose.ui.geometry.Size(radius * 2f, radius * 2f))
        else -> drawLine(color, Offset(at.x - radius, at.y - radius), Offset(at.x + radius, at.y + radius), strokeWidth = radius * 0.8f)
    }
}

/** One particle: fixed for the whole burst, so a frame only needs the time. */
private class Particle(val angle: Float, val speed: Float, val size: Float, val color: Int, val shape: Int) {
    companion object {
        const val COUNT = 30

        fun burst(seed: Int): List<Particle> {
            val random = Random(seed)
            return List(COUNT) { index ->
                Particle(
                    angle = (2.0 * PI * (index + random.nextFloat() * 0.8f) / COUNT).toFloat(),
                    speed = 0.45f + random.nextFloat() * 0.55f,
                    size = 0.8f + random.nextFloat() * 1.2f,
                    color = random.nextInt(0, 1024),
                    shape = index % 3,
                )
            }
        }
    }
}

@Composable
private fun CalmCelebration(modifier: Modifier, onDone: () -> Unit) {
    val alpha = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        alpha.animateTo(1f, tween(CALM_FADE_MILLIS))
        alpha.animateTo(0f, tween(CALM_FADE_MILLIS, delayMillis = CALM_HOLD_MILLIS))
        onDone()
    }
    // Calm motion's own element: tagged with the feature, so the flag matrix sees that it exists only with the flag on.
    Box(modifier.fillMaxSize().featureTag(CommonFeatures.CalmMotion), contentAlignment = Alignment.Center) {
        Icon(
            imageVector = KidIcons.Star,
            contentDescription = null,
            modifier = Modifier.size(LocalUiSize.current.primary).testTag(KidTestTags.CELEBRATION_CALM).graphicsLayer { this.alpha = alpha.value },
            tint = MaterialTheme.colorScheme.tertiary,
        )
    }
}

/** How long a burst of particles lasts. */
const val CELEBRATION_BURST_MILLIS: Long = 900

private const val DURATION_NANOS: Long = CELEBRATION_BURST_MILLIS * 1_000_000
private const val MAX_FRAME_NANOS: Long = 100_000_000
private const val CALM_FADE_MILLIS = 150
private const val CALM_HOLD_MILLIS = 500
